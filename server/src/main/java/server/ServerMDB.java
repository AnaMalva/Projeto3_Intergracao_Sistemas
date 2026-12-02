package server;

import java.util.List;

import data.Publication;
import jakarta.annotation.Resource;
import jakarta.ejb.ActivationConfigProperty;
import jakarta.ejb.MessageDriven;
import jakarta.inject.Inject;
import jakarta.jms.Destination;
import jakarta.jms.InvalidDestinationRuntimeException;
import jakarta.jms.JMSContext;
import jakarta.jms.JMSException;
import jakarta.jms.MapMessage;
import jakarta.jms.Message;
import jakarta.jms.MessageListener;
import jakarta.jms.TextMessage;
import jakarta.jms.Topic;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * Server node: receives every request from the client and admin nodes on the
 * server queue, accesses the database with JPA, replies to JMSReplyTo and
 * publishes notifications to researchers.
 */
@MessageDriven(activationConfig = {
    @ActivationConfigProperty(propertyName = "destinationLookup",
            propertyValue = "java:jboss/exported/jms/queue/serverQueue"),
    @ActivationConfigProperty(propertyName = "destinationType",
            propertyValue = "jakarta.jms.Queue")
})
public class ServerMDB implements MessageListener {

    @PersistenceContext(unitName = "project3PU")
    private EntityManager em;

    @Inject
    private JMSContext context;

    @Resource(lookup = "java:jboss/exported/jms/topic/notificationTopic")
    private Topic notificationTopic;

    /** What goes back to the sender: a status and a text body. */
    private record Result(String status, String text) {
        static Result ok(String text) {
            return new Result(Protocol.STATUS_OK, text);
        }

        static Result error(String text) {
            return new Result(Protocol.STATUS_ERROR, text);
        }
    }

    @Override
    public void onMessage(Message request) {
        try {
            String operation = request.getStringProperty(Protocol.PROP_OPERATION);
            String sender = request.getStringProperty(Protocol.PROP_RESEARCHER);
            System.out.println("[REQUEST RECEIVED] operation=" + operation
                    + " from=" + sender + " id=" + request.getJMSMessageID());

            Result result;
            if (!(request instanceof MapMessage body)) {
                result = Result.error("Requests must be MapMessages.");
            } else {
                result = switch (operation == null ? "" : operation) {
                    case Protocol.OP_LIST_TITLES -> listTitles();
                    case Protocol.OP_ADD_PUBLICATION -> addPublication(body, sender);
                    case Protocol.OP_LIST_PENDING -> listPending();
                    case Protocol.OP_APPROVE_PUBLICATION -> approve(body);
                    case Protocol.OP_REJECT_PUBLICATION -> reject(body);
                    case Protocol.OP_REMOVE_PUBLICATION -> remove(body);
                    default -> Result.error("Unknown or not yet supported operation: " + operation);
                };
            }
            reply(request, result);
        } catch (JMSException e) {
            System.out.println("[ERROR] could not process request: " + e.getMessage());
        }
    }

    // ------------------------------------------------------- client operations

    private Result listTitles() {
        List<String> titles = em.createQuery(
                "SELECT p.title FROM Publication p ORDER BY p.title", String.class)
                .getResultList();
        return Result.ok(titles.isEmpty() ? "(no publications)" : String.join("\n", titles));
    }

    private Result addPublication(MapMessage body, String sender) throws JMSException {
        String title = trim(body.getString(Protocol.FIELD_TITLE));
        String authors = trim(body.getString(Protocol.FIELD_AUTHORS));
        String researcher = trim(sender);
        int year;
        try {
            year = body.getInt(Protocol.FIELD_YEAR);
        } catch (NumberFormatException e) {
            return Result.error("Invalid or missing year.");
        }
        if (title.isEmpty()) {
            return Result.error("Title cannot be empty.");
        }
        if (researcher.isEmpty()) {
            return Result.error("Missing researcher name.");
        }
        if (findPublication(title) != null) {
            return Result.error("A publication with the title '" + title + "' already exists.");
        }
        if (findPending(title) != null) {
            return Result.error("'" + title + "' is already waiting for approval.");
        }

        PendingPublication pending = new PendingPublication(title, authors, year, researcher);
        em.persist(pending);
        return Result.ok("'" + title + "' submitted for approval (pending #" + pending.getId() + ").");
    }

    // -------------------------------------------------------- admin operations

    private Result listPending() {
        List<PendingPublication> pending = em.createQuery(
                "SELECT p FROM PendingPublication p ORDER BY p.id", PendingPublication.class)
                .getResultList();
        if (pending.isEmpty()) {
            return Result.ok("(no pending publications)");
        }
        StringBuilder sb = new StringBuilder();
        for (PendingPublication p : pending) {
            sb.append('#').append(p.getId())
              .append(" | ").append(p.getTitle())
              .append(" | ").append(p.getYear())
              .append(" | ").append(p.getAuthors())
              .append(" | submitted by ").append(p.getSubmittedBy())
              .append('\n');
        }
        return Result.ok(sb.toString().trim());
    }

    private Result approve(MapMessage body) throws JMSException {
        PendingPublication pending = findPendingById(body);
        if (pending == null) {
            return Result.error("No pending publication with that id.");
        }
        if (findPublication(pending.getTitle()) != null) {
            return Result.error("A publication with the title '" + pending.getTitle()
                    + "' already exists; reject this submission instead.");
        }

        Publication publication = new Publication();
        publication.setTitle(pending.getTitle());
        publication.setYear(pending.getYear());
        publication.setCitations(0);
        for (String author : pending.getAuthors().split(",")) {
            if (!author.isBlank()) {
                publication.getAuthors().add(author.trim());
            }
        }
        em.persist(publication);
        em.remove(pending);

        publishNotification(Protocol.TARGET_ALL, Protocol.NOTIF_APPROVED,
                "New publication: '" + pending.getTitle() + "' (" + pending.getYear()
                + "), submitted by " + pending.getSubmittedBy() + ".");
        return Result.ok("Approved #" + pending.getId() + ": '" + pending.getTitle() + "'.");
    }

    private Result reject(MapMessage body) throws JMSException {
        PendingPublication pending = findPendingById(body);
        if (pending == null) {
            return Result.error("No pending publication with that id.");
        }
        em.remove(pending);

        publishNotification(pending.getSubmittedBy(), Protocol.NOTIF_REJECTED,
                "Your submission '" + pending.getTitle() + "' was rejected by the administrator.");
        return Result.ok("Rejected #" + pending.getId() + ": '" + pending.getTitle()
                + "'. " + pending.getSubmittedBy() + " was notified.");
    }

    private Result remove(MapMessage body) throws JMSException {
        String title = trim(body.getString(Protocol.FIELD_TITLE));
        Publication publication = findPublication(title);
        if (publication == null) {
            return Result.error("No publication with the title '" + title + "'.");
        }
        em.remove(publication);
        return Result.ok("Removed '" + publication.getTitle() + "'.");
    }

    // ----------------------------------------------------------------- helpers

    /** Case-insensitive search by title; null if there is none. */
    private Publication findPublication(String title) {
        List<Publication> found = em.createQuery(
                "SELECT p FROM Publication p WHERE LOWER(p.title) = LOWER(:title)", Publication.class)
                .setParameter("title", title)
                .setMaxResults(1)
                .getResultList();
        return found.isEmpty() ? null : found.get(0);
    }

    private PendingPublication findPending(String title) {
        List<PendingPublication> found = em.createQuery(
                "SELECT p FROM PendingPublication p WHERE LOWER(p.title) = LOWER(:title)",
                PendingPublication.class)
                .setParameter("title", title)
                .setMaxResults(1)
                .getResultList();
        return found.isEmpty() ? null : found.get(0);
    }

    private PendingPublication findPendingById(MapMessage body) throws JMSException {
        try {
            long id = body.getLong(Protocol.FIELD_PENDING_ID);
            return em.find(PendingPublication.class, id);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    // ---------------------------------------------------------------- messaging

    /** Publishes a notification on the topic; it is only delivered if the transaction commits. */
    private void publishNotification(String target, String type, String text) {
        context.createProducer()
               .setProperty(Protocol.PROP_TARGET, target)
               .setProperty(Protocol.PROP_NOTIFICATION_TYPE, type)
               .send(notificationTopic, text);
        System.out.println("[NOTIFICATION SENT] type=" + type + " target=" + target);
    }

    /** Sends the result to the request's JMSReplyTo, correlated with the request id. */
    private void reply(Message request, Result result) throws JMSException {
        Destination replyTo = request.getJMSReplyTo();
        if (replyTo == null) {
            System.out.println("[NO REPLY] request has no JMSReplyTo");
            return;
        }
        TextMessage reply = context.createTextMessage(result.text());
        reply.setJMSCorrelationID(request.getJMSMessageID());
        reply.setStringProperty(Protocol.PROP_STATUS, result.status());
        try {
            context.createProducer().send(replyTo, reply);
            System.out.println("[REPLY SENT] status=" + result.status()
                    + " correlationId=" + request.getJMSMessageID());
        } catch (InvalidDestinationRuntimeException e) {
            // The client closed (and its temporary queue was deleted) before the reply was sent.
            System.out.println("[NO REPLY] reply queue no longer exists (client disconnected): "
                    + request.getJMSMessageID());
        }
    }
}
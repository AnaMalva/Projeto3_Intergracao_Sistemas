package server;

import java.util.List;

import data.PendingPublication;
import jakarta.annotation.Resource;
import jakarta.ejb.ActivationConfigProperty;
import jakarta.ejb.EJB;
import jakarta.ejb.EJBException;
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

/**
 * Server node: receives every request from the client and admin nodes on the
 * server queue, uses PublicationService for the database, replies to JMSReplyTo
 * and publishes notifications on the notification topic.
 */
@MessageDriven(activationConfig = {
    @ActivationConfigProperty(propertyName = "destinationLookup",
            propertyValue = "java:jboss/exported/jms/queue/serverQueue"),
    @ActivationConfigProperty(propertyName = "destinationType",
            propertyValue = "jakarta.jms.Queue")
})
public class ServerMDB implements MessageListener {

    @EJB
    private PublicationService service;

    @Inject
    private JMSContext context;

    @Resource(lookup = "java:jboss/exported/jms/topic/notificationTopic")
    private Topic notificationTopic;

    @Override
    public void onMessage(Message request) {
        try {
            String operation = request.getStringProperty(Protocol.PROP_OPERATION);
            String researcher = request.getStringProperty(Protocol.PROP_RESEARCHER);
            System.out.println("[REQUEST RECEIVED] operation=" + operation
                    + " from=" + researcher + " id=" + request.getJMSMessageID());

            try {
                String answer;
                switch (operation == null ? "" : operation) {
                    // ---- client (researcher) and admin
                    case Protocol.OP_LIST_TITLES:
                        answer = listTitles();
                        break;
                    // ---- client (researcher)
                    case Protocol.OP_ADD_PUBLICATION:
                        answer = addPublication(request, researcher);
                        break;
                    case Protocol.OP_MARK_FAVORITE:
                        answer = markFavorite(request, researcher);
                        break;
                    // ---- admin
                    case Protocol.OP_LIST_PENDING:
                        answer = listPending();
                        break;
                    case Protocol.OP_APPROVE_PUBLICATION:
                        answer = approve(request);
                        break;
                    case Protocol.OP_REJECT_PUBLICATION:
                        answer = reject(request);
                        break;
                    case Protocol.OP_REMOVE_PUBLICATION:
                        answer = remove(request);
                        break;
                    case Protocol.OP_TOP_FAVORITES:
                        answer = topFavorites(request);
                        break;
                    default:
                        throw new ServiceException("Unknown operation: " + operation);
                }
                reply(request, Protocol.STATUS_OK, answer);

            } catch (ServiceException e) {
                // Problem with the request (title does not exist, missing field, ...)
                System.out.println("[REQUEST REFUSED] " + e.getMessage());
                reply(request, Protocol.STATUS_ERROR, e.getMessage());
            } catch (EJBException e) {
                // Unexpected database problem
                String message = "Database error: " + rootCause(e).getMessage();
                System.out.println("[ERROR] " + message);
                reply(request, Protocol.STATUS_ERROR, message);
            }
        } catch (JMSException e) {
            System.out.println("[ERROR] could not process request: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------- operations

    private String listTitles() {
        List<String> titles = service.listTitles();
        if (titles.isEmpty()) {
            return "(no publications)";
        }
        return String.join("\n", titles);
    }

    private String addPublication(Message request, String researcher) throws JMSException, ServiceException {
        String title = getField(request, Protocol.FIELD_TITLE);
        String authors = getField(request, Protocol.FIELD_AUTHORS);
        int year = getIntField(request, Protocol.FIELD_YEAR);
        int pendingId = service.submit(researcher, title, authors, year);
        return "Publication \"" + title.trim() + "\" submitted (pending id " + pendingId
                + "). You will be notified when the administrator decides.";
    }

    private String markFavorite(Message request, String researcher) throws JMSException, ServiceException {
        String title = getField(request, Protocol.FIELD_TITLE);
        boolean added = service.markFavorite(researcher, title);
        if (added) {
            return "\"" + title + "\" is now one of your favorites.";
        }
        return "\"" + title + "\" was already one of your favorites.";
    }

    private String listPending() {
        List<PendingPublication> pendingList = service.listPending();
        if (pendingList.isEmpty()) {
            return "(no pending publications)";
        }
        StringBuilder text = new StringBuilder();
        for (PendingPublication pending : pendingList) {
            if (text.length() > 0) {
                text.append("\n");
            }
            text.append("#").append(pending.getId()).append(" | ")
                .append(pending.getTitle())
                .append(" | ").append(pending.getYear())
                .append(" | ").append(pending.getAuthors())
                .append(" | proposed by ").append(pending.getResearcher());
        }
        return text.toString();
    }

    private String approve(Message request) throws JMSException, ServiceException {
        int pendingId = getIntField(request, Protocol.FIELD_PENDING_ID);
        PendingPublication approved = service.approve(pendingId);
        // Approved: every researcher is notified
        notifyResearchers(Protocol.TARGET_ALL, Protocol.NOTIF_APPROVED,
                "New publication approved: \"" + approved.getTitle() + "\" (proposed by "
                + approved.getResearcher() + ").");
        return "Publication \"" + approved.getTitle() + "\" approved and added.";
    }

    private String reject(Message request) throws JMSException, ServiceException {
        int pendingId = getIntField(request, Protocol.FIELD_PENDING_ID);
        PendingPublication rejected = service.reject(pendingId);
        // Rejected: only the researcher who proposed it is notified
        notifyResearchers(rejected.getResearcher(), Protocol.NOTIF_REJECTED,
                "Your proposal \"" + rejected.getTitle() + "\" was rejected by the administrator.");
        return "Publication \"" + rejected.getTitle() + "\" rejected. "
                + rejected.getResearcher() + " was notified.";
    }

    private String remove(Message request) throws JMSException, ServiceException {
        String title = getField(request, Protocol.FIELD_TITLE);
        String removedTitle = service.remove(title);
        return "Publication \"" + removedTitle + "\" removed.";
    }

    private String topFavorites(Message request) throws JMSException, ServiceException {
        int n = getIntField(request, Protocol.FIELD_N);
        List<String> lines = service.topFavorites(n);
        if (lines.isEmpty()) {
            return "(no favorites yet)";
        }
        return String.join("\n", lines);
    }

    // ---------------------------------------------------------------- sending

    /** Sends the result to the request's JMSReplyTo, correlated with the request id. */
    private void reply(Message request, String status, String text) throws JMSException {
        Destination replyTo = request.getJMSReplyTo();
        if (replyTo == null) {
            System.out.println("[NO REPLY] request has no JMSReplyTo");
            return;
        }
        TextMessage reply = context.createTextMessage(text);
        reply.setJMSCorrelationID(request.getJMSMessageID());
        reply.setStringProperty(Protocol.PROP_STATUS, status);
        try {
            context.createProducer().send(replyTo, reply);
            System.out.println("[REPLY SENT] status=" + status
                    + " correlationId=" + request.getJMSMessageID());
        } catch (InvalidDestinationRuntimeException e) {
            // The client/admin closed before the reply was sent, so its temporary queue no longer exists.
            // We only print it; otherwise the request would be processed again and again.
            System.out.println("[NO REPLY] reply queue no longer exists (sender disconnected): "
                    + request.getJMSMessageID());
        }
    }

    /**
     * Publishes a notification on the topic. target is "ALL" or a researcher's name;
     * the researchers' durable subscriptions filter by it, and keep it while they are offline.
     */
    private void notifyResearchers(String target, String type, String text) throws JMSException {
        TextMessage notification = context.createTextMessage(text);
        notification.setStringProperty(Protocol.PROP_TARGET, target);
        notification.setStringProperty(Protocol.PROP_NOTIFICATION_TYPE, type);
        context.createProducer().send(notificationTopic, notification);
        System.out.println("[NOTIFICATION SENT] type=" + type + " target=" + target);
    }

    // ---------------------------------------------------------------- reading

    /** Reads a field from the MapMessage body (or, if missing, from a message property). */
    private String getField(Message request, String name) throws JMSException, ServiceException {
        Object value = null;
        if (request instanceof MapMessage) {
            value = ((MapMessage) request).getObject(name);
        }
        if (value == null && request.propertyExists(name)) {
            value = request.getObjectProperty(name);
        }
        if (value == null || value.toString().isBlank()) {
            throw new ServiceException("Missing field '" + name + "'.");
        }
        return value.toString();
    }

    private int getIntField(Message request, String name) throws JMSException, ServiceException {
        String value = getField(request, name);
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new ServiceException("Field '" + name + "' must be a whole number, not '" + value + "'.");
        }
    }

    private static Throwable rootCause(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        return cause;
    }
}

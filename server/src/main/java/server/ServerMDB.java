package server;

import java.util.List;

import jakarta.ejb.ActivationConfigProperty;
import jakarta.ejb.MessageDriven;
import jakarta.inject.Inject;
import jakarta.jms.Destination;
import jakarta.jms.JMSContext;
import jakarta.jms.JMSException;
import jakarta.jms.Message;
import jakarta.jms.MessageListener;
import jakarta.jms.TextMessage;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * Server node: receives every request from the client and admin nodes on the
 * server queue, accesses the database with JPA and replies to JMSReplyTo.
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

    @Override
    public void onMessage(Message request) {
        try {
            String operation = request.getStringProperty(Protocol.PROP_OPERATION);
            String researcher = request.getStringProperty(Protocol.PROP_RESEARCHER);
            System.out.println("[REQUEST RECEIVED] operation=" + operation
                    + " from=" + researcher + " id=" + request.getJMSMessageID());

            switch (operation == null ? "" : operation) {
                case Protocol.OP_LIST_TITLES -> reply(request, Protocol.STATUS_OK, listTitles());
                default -> reply(request, Protocol.STATUS_ERROR,
                        "Unknown or not yet supported operation: " + operation);
            }
        } catch (JMSException e) {
            System.out.println("[ERROR] could not process request: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------- operations

    private String listTitles() {
        List<String> titles = em.createQuery(
                "SELECT p.title FROM Publication p ORDER BY p.title", String.class)
                .getResultList();
        return titles.isEmpty() ? "(no publications)" : String.join("\n", titles);
    }

    // ------------------------------------------------------------------ reply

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
        context.createProducer().send(replyTo, reply);
        System.out.println("[REPLY SENT] status=" + status
                + " correlationId=" + request.getJMSMessageID());
    }
}
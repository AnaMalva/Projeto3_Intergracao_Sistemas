package server;

import jakarta.annotation.Resource;
import jakarta.ejb.EJB;
import jakarta.ejb.EJBException;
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
import protocol.Protocol;
import jakarta.jms.JMSRuntimeException;

/**
 * Code shared by the two message-driven beans of the server node:
 *  - ResearcherMDB reads the serverQueue (requests from researchers);
 *  - AdminMDB reads the adminQueue (requests from the administrator).
 *
 * Only users in the "admin" group can send to the adminQueue (security-setting
 * in standalone-full.xml), so the broker, not this code, decides who is the admin.
 */
public abstract class BaseMDB implements MessageListener {

    @EJB
    protected PublicationService service;

    @Inject
    protected JMSContext context;

    @Resource(lookup = "java:jboss/exported/jms/topic/notificationTopic")
    protected Topic notificationTopic;

    /** Name shown in the on-screen prints ("researcher" or "admin"). */
    protected abstract String queueName();

    /**
     * Carries out one operation and returns the text of the OK reply.
     * Throws ServiceException when the request is not valid (ERROR reply).
     */
    protected abstract String handle(String operation, String sender, Message request)
            throws JMSException, ServiceException;

    @Override
    public void onMessage(Message request) {
        try {
            String operation = request.getStringProperty(Protocol.PROP_OPERATION);
            String sender = request.getStringProperty(Protocol.PROP_RESEARCHER);
            System.out.println("[REQUEST RECEIVED] queue=" + queueName() + " operation=" + operation
                    + " from=" + sender + " id=" + request.getJMSMessageID());

            try {
                String answer = handle(operation == null ? "" : operation, sender, request);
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

    /** Used by the subclasses for an operation that does not belong to their queue. */
    protected ServiceException notAllowed(String operation) {
        return new ServiceException("Operation '" + operation + "' is not accepted on the "
                + queueName() + " queue.");
    }

    // ---------------------------------------------------------------- sending

    /** Sends the result to the request's JMSReplyTo, correlated with the request id. */
    protected void reply(Message request, String status, String text) throws JMSException {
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
     * Publishes a notification on the topic. target is "ALL", "ADMIN" or a researcher's name;
     * the durable subscriptions of the researchers and of the admin filter by it,
     * and keep the notification while they are offline.
     *
     * The database change was already committed by PublicationService (REQUIRES_NEW).
     * If a sending error left onMessage, the request would be delivered again and fail
     * every time ("no pending publication with id N"), so the error is only printed
     * and the OK reply still goes out.
     */
    protected void publishNotification(String target, String type, String text) throws JMSException {
        TextMessage notification = context.createTextMessage(text);
        notification.setStringProperty(Protocol.PROP_TARGET, target);
        notification.setStringProperty(Protocol.PROP_NOTIFICATION_TYPE, type);
        try {
            context.createProducer().send(notificationTopic, notification);
            System.out.println("[NOTIFICATION SENT] type=" + type + " target=" + target);
        } catch (JMSRuntimeException e) {
            System.out.println("[NOTIFICATION FAILED] type=" + type + " target=" + target
                    + ": " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- reading

    /** Reads a field from the MapMessage body (or, if missing, from a message property). */
    protected String getField(Message request, String name) throws JMSException, ServiceException {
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

    protected int getIntField(Message request, String name) throws JMSException, ServiceException {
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

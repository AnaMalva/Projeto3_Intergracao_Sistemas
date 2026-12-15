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

public abstract class BaseMDB implements MessageListener {

    @EJB
    protected PublicationService service;

    @Inject
    protected JMSContext context;

    @Resource(lookup = "java:jboss/exported/jms/topic/notificationTopic")
    protected Topic notificationTopic;

    protected abstract String queueName();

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

                System.out.println("[REQUEST REFUSED] " + e.getMessage());
                reply(request, Protocol.STATUS_ERROR, e.getMessage());
            } catch (EJBException e) {

                String message = "Database error: " + rootCause(e).getMessage();
                System.out.println("[ERROR] " + message);
                reply(request, Protocol.STATUS_ERROR, message);
            }
        } catch (JMSException e) {
            System.out.println("[ERROR] could not process request: " + e.getMessage());
        }
    }

    protected ServiceException notAllowed(String operation) {
        return new ServiceException("Operation '" + operation + "' is not accepted on the "
                + queueName() + " queue.");
    }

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
            System.out.println("[NO REPLY] reply queue no longer exists (sender disconnected): "
                    + request.getJMSMessageID());
        }
    }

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

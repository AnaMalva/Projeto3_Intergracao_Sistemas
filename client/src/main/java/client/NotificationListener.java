package client;

import jakarta.jms.JMSException;
import jakarta.jms.Message;
import jakarta.jms.MessageListener;
import jakarta.jms.TextMessage;
import protocol.Protocol;

/**
 * Receives notifications from the notification topic asynchronously
 * and prints them immediately.
 */
public class NotificationListener implements MessageListener {

    @Override
    public void onMessage(Message message) {
        try {
            String type = message.getStringProperty(Protocol.PROP_NOTIFICATION_TYPE);
            String target = message.getStringProperty(Protocol.PROP_TARGET);
            String body = (message instanceof TextMessage)
                    ? ((TextMessage) message).getText()
                    : message.toString();

            System.out.println();
            System.out.println("[NOTIFICATION RECEIVED] type=" + type + " target=" + target);
            System.out.println("  " + body);
            System.out.print("> ");
            System.out.flush();
        } catch (JMSException e) {
            System.out.println("[NOTIFICATION RECEIVED] could not read message: " + e.getMessage());
        }
    }
}
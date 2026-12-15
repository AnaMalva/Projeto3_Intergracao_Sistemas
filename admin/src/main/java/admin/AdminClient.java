package admin;

import java.nio.charset.Charset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Scanner;

import javax.naming.InitialContext;
import javax.naming.NamingException;

import jakarta.jms.ConnectionFactory;
import jakarta.jms.Destination;
import jakarta.jms.InvalidClientIDRuntimeException;
import jakarta.jms.JMSConsumer;
import jakarta.jms.JMSContext;
import jakarta.jms.JMSException;
import jakarta.jms.JMSProducer;
import jakarta.jms.JMSRuntimeException;
import jakarta.jms.JMSSecurityRuntimeException;
import jakarta.jms.MapMessage;
import jakarta.jms.Message;
import jakarta.jms.MessageListener;
import jakarta.jms.TemporaryQueue;
import jakarta.jms.TextMessage;
import jakarta.jms.Topic;
import protocol.Protocol;

public class AdminClient {

    private final String adminName = "admin";
    private final Scanner in;

    private final ConnectionFactory connectionFactory;
    private final Destination serverQueue;
    private final Topic notificationTopic;

    private JMSContext requestContext;
    private JMSProducer producer;
    private TemporaryQueue replyQueue;

    private JMSContext replyContext;

    private final Object replyLock = new Object();
    private String expectedReplyId;
    private boolean expectedReplyArrived;

    private JMSContext notificationContext;

    public AdminClient(Scanner in) throws NamingException {
        this.in = in;
        this.connectionFactory = InitialContext.doLookup(Protocol.CONNECTION_FACTORY);
        this.serverQueue = InitialContext.doLookup(Protocol.ADMIN_QUEUE);
        this.notificationTopic = InitialContext.doLookup(Protocol.NOTIFICATION_TOPIC);
    }

    private void connect(String user, String password) {
        notificationContext = connectionFactory.createContext(user, password);
        notificationContext.setClientID(adminName);
        String selector = Protocol.PROP_TARGET + " = '" + Protocol.TARGET_ADMIN + "'";
        JMSConsumer notificationConsumer = notificationContext.createDurableConsumer(
                notificationTopic, "admin-notifications", selector, false);
        notificationConsumer.setMessageListener(new MessageListener() {
            @Override
            public void onMessage(Message message) {
                printNotification(message);
            }
        });

        requestContext = connectionFactory.createContext(user, password);
        producer = requestContext.createProducer();
        replyQueue = requestContext.createTemporaryQueue();
        replyContext = requestContext.createContext(JMSContext.AUTO_ACKNOWLEDGE);
        JMSConsumer replyConsumer = replyContext.createConsumer(replyQueue);
        replyConsumer.setMessageListener(new MessageListener() {
            @Override
            public void onMessage(Message reply) {
                handleReply(reply);
            }
        });
    }

    private void close() {
        if (replyContext != null) {
            replyContext.close();
        }
        if (requestContext != null) {
            requestContext.close();
        }
        if (notificationContext != null) {
            notificationContext.close();
        }
    }

    private void printNotification(Message message) {
        try {
            String type = message.getStringProperty(Protocol.PROP_NOTIFICATION_TYPE);
            String body = (message instanceof TextMessage)
                    ? ((TextMessage) message).getText()
                    : message.toString();
            System.out.println();
            System.out.println("[NOTIFICATION RECEIVED] type=" + type);
            System.out.println("  " + body);
            System.out.print("> ");
            System.out.flush();
        } catch (JMSException e) {
            System.out.println("[NOTIFICATION RECEIVED] could not read message: " + e.getMessage());
        }
    }

    private void listTitles() {
        sendRequest(Protocol.OP_LIST_TITLES, new LinkedHashMap<>());
    }

    private void listPending() {
        sendRequest(Protocol.OP_LIST_PENDING, new LinkedHashMap<>());
    }

    private void approve() {
        Long id = askId();
        if (id == null) {
            return;
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put(Protocol.FIELD_PENDING_ID, id);
        sendRequest(Protocol.OP_APPROVE_PUBLICATION, fields);
    }

    private void reject() {
        Long id = askId();
        if (id == null) {
            return;
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put(Protocol.FIELD_PENDING_ID, id);
        sendRequest(Protocol.OP_REJECT_PUBLICATION, fields);
    }

    private void removePublication() {
        String title = ask("Title of the publication to remove: ");
        if (title.isEmpty()) {
            System.out.println("Title cannot be empty.");
            return;
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put(Protocol.FIELD_TITLE, title);
        sendRequest(Protocol.OP_REMOVE_PUBLICATION, fields);
    }

    private void topFavorites() {
        String text = ask("How many titles (N): ");
        int n;
        try {
            n = Integer.parseInt(text);
        } catch (NumberFormatException e) {
            System.out.println("Invalid number.");
            return;
        }
        if (n <= 0) {
            System.out.println("N must be greater than 0.");
            return;
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put(Protocol.FIELD_N, n);
        sendRequest(Protocol.OP_TOP_FAVORITES, fields);
    }

    private Long askId() {
        String text = ask("Pending id: ").replace("#", "");
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            System.out.println("Invalid id.");
            return null;
        }
    }

    private void sendRequest(String operation, Map<String, Object> fields) {
        long replyTimeoutMs = 10_000;
        try {
            MapMessage request = requestContext.createMapMessage();
            request.setStringProperty(Protocol.PROP_OPERATION, operation);
            request.setStringProperty(Protocol.PROP_RESEARCHER, adminName);
            for (Map.Entry<String, Object> field : fields.entrySet()) {
                request.setObject(field.getKey(), field.getValue());
            }
            request.setJMSReplyTo(replyQueue);

            synchronized (replyLock) {
                producer.send(serverQueue, request);
                String requestId = request.getJMSMessageID();
                System.out.println("[SENT] " + operation + " (id=" + requestId + ")");
                expectedReplyId = requestId;
                expectedReplyArrived = false;

                long deadline = System.currentTimeMillis() + replyTimeoutMs;
                long remaining = replyTimeoutMs;
                while (!expectedReplyArrived && remaining > 0) {
                    replyLock.wait(remaining);
                    remaining = deadline - System.currentTimeMillis();
                }
                expectedReplyId = null;
                if (!expectedReplyArrived) {
                    System.out.println("No reply from the server after " + replyTimeoutMs / 1000
                            + "s. Is the server node deployed? (if it arrives later, it is printed then)");
                }
            }
        } catch (JMSSecurityRuntimeException e) {
            System.out.println("Permission denied: this WildFly user is not in the 'admin' group.");
        } catch (JMSException | JMSRuntimeException e) {
            System.out.println("Error while talking to the server: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void handleReply(Message reply) {
        try {
            printReply(reply);
            String correlationId = reply.getJMSCorrelationID();
            synchronized (replyLock) {
                if (expectedReplyId != null && expectedReplyId.equals(correlationId)) {
                    expectedReplyArrived = true;
                    replyLock.notifyAll();
                } else {
                    System.out.println("  (late reply to an earlier request)");
                    System.out.print("> ");
                    System.out.flush();
                }
            }
        } catch (JMSException e) {
            System.out.println("[REPLY RECEIVED] could not read message: " + e.getMessage());
        }
    }

    private void printReply(Message reply) throws JMSException {
        String status = reply.getStringProperty(Protocol.PROP_STATUS);
        String body = (reply instanceof TextMessage) ? ((TextMessage) reply).getText() : reply.toString();
        System.out.println("[REPLY RECEIVED] status=" + status
                + " correlationId=" + reply.getJMSCorrelationID());
        if (body != null && !body.isEmpty()) {
            for (String line : body.split("\n")) {
                System.out.println("  " + line);
            }
        } else {
            System.out.println("  (empty)");
        }
    }

    private void run() {
        while (true) {
            System.out.println();
            System.out.println("=== Administrator ===");
            System.out.println("1 - List all publication titles");
            System.out.println("2 - List pending publications");
            System.out.println("3 - Approve a pending publication");
            System.out.println("4 - Reject a pending publication");
            System.out.println("5 - Remove a publication");
            System.out.println("6 - Show the N most favorited publications");
            System.out.println("0 - Exit");
            String option = ask("> ");
            switch (option) {
                case "1" -> listTitles();
                case "2" -> listPending();
                case "3" -> approve();
                case "4" -> reject();
                case "5" -> removePublication();
                case "6" -> topFavorites();
                case "0" -> {
                    return;
                }
                default -> System.out.println("Invalid option.");
            }
        }
    }

    private String ask(String prompt) {
        System.out.print(prompt);
        System.out.flush();
        return in.hasNextLine() ? in.nextLine().trim() : "0";
    }

    public static void main(String[] args) throws NamingException {
        Charset charset = (System.console() != null) ? System.console().charset() : Charset.defaultCharset();
        Scanner in = new Scanner(System.in, charset);

        String defaultUser = "admin";
        String defaultPassword = "Admin#2026";
        String user = System.getProperty("jms.user", defaultUser);
        String password = System.getProperty("jms.password", defaultPassword);

        AdminClient admin = new AdminClient(in);
        try {
            admin.connect(user, password);
            System.out.println("Connected as administrator. Pending notifications (if any) will appear now.");
            admin.run();
        } catch (InvalidClientIDRuntimeException e) {
            System.out.println("Another administrator is already connected.");
        } catch (JMSSecurityRuntimeException e) {
            System.out.println("Login refused for the WildFly user '" + user + "'.");
            System.out.println("Create it (in WildFly's bin folder) with:");
            System.out.println("  add-user.sh -a -u " + defaultUser + " -p '" + defaultPassword + "' -g guest,admin");
            System.out.println("or run with -Djms.user=<user> -Djms.password=<password>.");
        } catch (JMSRuntimeException e) {
            System.out.println("Could not connect to the messaging server: " + e.getMessage());
        } finally {
            admin.close();
            System.out.println("Bye.");
        }
    }
}
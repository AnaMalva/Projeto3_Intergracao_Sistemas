package client;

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

/**
 * Client node (researcher application).
 * Usage: java -jar target/client.jar [researcherName]
 * By default it logs in to WildFly as the application user "researcher"
 * (see README); another user can be given with -Djms.user=... -Djms.password=...
 */
public class ResearcherClient {

    private static final long REPLY_TIMEOUT_MS = 10_000;

    // WildFly application user used by default (create it with add-user.bat, see README)
    private static final String DEFAULT_USER = "researcher";
    private static final String DEFAULT_PASSWORD = "Researcher#2026";

    private final String researcher;
    private final String displayName; // the name as typed, only for the screen
    private final Scanner in;

    private final ConnectionFactory connectionFactory;
    private final Destination serverQueue;
    private final Topic notificationTopic;

    // Context used for synchronous request/reply
    private JMSContext requestContext;
    private JMSProducer producer;
    private TemporaryQueue replyQueue;
    private JMSConsumer replyConsumer;

    // Context (on the same connection as requestContext) where replies are received
    // asynchronously, so that every reply is printed the moment it arrives, even a late one
    private JMSContext replyContext;

    // Used by sendRequest to wait for the reply of the current request
    private final Object replyLock = new Object();
    private String expectedReplyId;          // JMSMessageID of the request we are waiting for
    private boolean expectedReplyArrived;

    // Separate context for the asynchronous notification listener
    // (a context with a MessageListener cannot also do synchronous receives)
    private JMSContext notificationContext;

    public ResearcherClient(String researcher, String displayName, Scanner in) throws NamingException {
        this.researcher = researcher;
        this.displayName = displayName;
        this.in = in;
        this.connectionFactory = InitialContext.doLookup(Protocol.CONNECTION_FACTORY);
        this.serverQueue = InitialContext.doLookup(Protocol.SERVER_QUEUE);
        this.notificationTopic = InitialContext.doLookup(Protocol.NOTIFICATION_TOPIC);
    }

    // ------------------------------------------------------------------ setup

    private void connect(String user, String password) {
        // 1) Durable subscription for notifications (kept by the broker while offline)
        notificationContext = connectionFactory.createContext(user, password);
        notificationContext.setClientID("researcher-" + safeId(researcher));
        String selector = Protocol.PROP_TARGET + " = '" + Protocol.TARGET_ALL + "' OR "
                + Protocol.PROP_TARGET + " = '" + researcher.replace("'", "''") + "'";
        JMSConsumer notificationConsumer = notificationContext.createDurableConsumer(
                notificationTopic, "notifications-" + safeId(researcher), selector, false);
        notificationConsumer.setMessageListener(new NotificationListener());

        // 2) Request/reply: one temporary queue for all replies of this session
        requestContext = connectionFactory.createContext(user, password);
        producer = requestContext.createProducer();
        replyQueue = requestContext.createTemporaryQueue();
        // The temporary queue belongs to the connection, so a second context created
        // from requestContext (same connection) can consume from it with a listener
        replyContext = requestContext.createContext(JMSContext.AUTO_ACKNOWLEDGE);
        replyConsumer = replyContext.createConsumer(replyQueue);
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
            notificationContext.close(); // the durable subscription stays on the broker
        }
    }

    // ------------------------------------------------------------- operations

    private void listTitles() {
        sendRequest(Protocol.OP_LIST_TITLES, new LinkedHashMap<>());
    }

    private void addPublication() {
        String title = ask("Title: ");
        if (title.isEmpty()) {
            System.out.println("Title cannot be empty.");
            return;
        }
        String authors = ask("Authors (comma separated): ");
        int year;
        try {
            year = Integer.parseInt(ask("Year: "));
        } catch (NumberFormatException e) {
            System.out.println("Invalid year.");
            return;
        }

        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put(Protocol.FIELD_TITLE, title);
        fields.put(Protocol.FIELD_AUTHORS, authors);
        fields.put(Protocol.FIELD_YEAR, year);
        sendRequest(Protocol.OP_ADD_PUBLICATION, fields);
    }

    private void markFavorite() {
        String title = ask("Title of the publication to mark as favorite: ");
        if (title.isEmpty()) {
            System.out.println("Title cannot be empty.");
            return;
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put(Protocol.FIELD_TITLE, title);
        sendRequest(Protocol.OP_MARK_FAVORITE, fields);
    }

    /**
     * Sends a request to the server queue and waits for the matching reply
     * (same JMSCorrelationID) on the temporary queue.
     */
    private void sendRequest(String operation, Map<String, Object> fields) {
        try {
            MapMessage request = requestContext.createMapMessage();
            request.setStringProperty(Protocol.PROP_OPERATION, operation);
            request.setStringProperty(Protocol.PROP_RESEARCHER, researcher);
            for (Map.Entry<String, Object> field : fields.entrySet()) {
                request.setObject(field.getKey(), field.getValue());
            }
            request.setJMSReplyTo(replyQueue);

            synchronized (replyLock) {
                // The lock is held while sending, so the listener cannot handle the reply
                // before we know which id we are waiting for (wait() releases the lock).
                producer.send(serverQueue, request);
                String requestId = request.getJMSMessageID();
                System.out.println("[SENT] " + operation + " (id=" + requestId + ")");
                expectedReplyId = requestId;
                expectedReplyArrived = false;

                long deadline = System.currentTimeMillis() + REPLY_TIMEOUT_MS;
                long remaining = REPLY_TIMEOUT_MS;
                while (!expectedReplyArrived && remaining > 0) {
                    replyLock.wait(remaining);
                    remaining = deadline - System.currentTimeMillis();
                }
                expectedReplyId = null;
                if (!expectedReplyArrived) {
                    System.out.println("No reply from the server after " + REPLY_TIMEOUT_MS / 1000
                            + "s. Is the server node deployed? (if it arrives later, it is printed then)");
                }
            }
        } catch (JMSException | JMSRuntimeException e) {
            System.out.println("Error while talking to the server: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Called by the listener thread for every reply: prints it immediately and,
     * if it is the reply sendRequest is waiting for, wakes sendRequest up.
     */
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

    // ------------------------------------------------------------------- menu

    private void run() {
        while (true) {
            System.out.println();
            System.out.println("=== Researcher: " + displayName + " ===");
            System.out.println("1 - List all publication titles");
            System.out.println("2 - Add a new publication (requires admin approval)");
            System.out.println("3 - Mark a publication as favorite");
            System.out.println("0 - Exit");
            String option = ask("> ");
            switch (option) {
                case "1" -> listTitles();
                case "2" -> addPublication();
                case "3" -> markFavorite();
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

    /** Client IDs and subscription names should not contain spaces or odd characters. */
    private static String safeId(String name) {
        return name.trim().toLowerCase().replaceAll("[^a-z0-9_-]", "_");
    }

    // ------------------------------------------------------------------- main

    /**
     * Charset of the terminal where the program is running, so that accents typed by
     * the user (for example "Educação") are read correctly on Windows.
     */
    private static Charset inputCharset() {
        if (System.console() != null) {
            return System.console().charset();
        }
        return Charset.defaultCharset();
    }

    public static void main(String[] args) throws NamingException {
        Scanner in = new Scanner(System.in, inputCharset());

        String name;
        if (args.length > 0 && !args[0].isBlank()) {
            name = String.join(" ", args).trim();
        } else {
            System.out.print("Researcher name: ");
            name = in.hasNextLine() ? in.nextLine().trim() : "";
        }
        if (name.isEmpty()) {
            System.out.println("A researcher name is required.");
            return;
        }

        // One form of the name everywhere (selector, client ID, server, database)
        String researcherId = Protocol.normalizeName(name);
        if (Protocol.isReservedName(researcherId)) {
            System.out.println("'" + name + "' is a reserved name. Please choose another one.");
            return;
        }

        String user = System.getProperty("jms.user", DEFAULT_USER);
        String password = System.getProperty("jms.password", DEFAULT_PASSWORD);

        ResearcherClient client = new ResearcherClient(researcherId, name, in);
        try {
            client.connect(user, password);
            System.out.println("Connected as " + name + ". Pending notifications (if any) will appear now.");
            client.run();
        } catch (InvalidClientIDRuntimeException e) {
            System.out.println("Researcher '" + name + "' is already connected in another window.");
        } catch (JMSSecurityRuntimeException e) {
            System.out.println("Login refused for the WildFly user '" + user + "'.");
            System.out.println("Create it (in WildFly's bin folder) with:");
            System.out.println("  add-user.bat -a -u " + DEFAULT_USER + " -p " + DEFAULT_PASSWORD + " -g guest");
            System.out.println("or run with -Djms.user=<user> -Djms.password=<password>.");
        } catch (JMSRuntimeException e) {
            System.out.println("Could not connect to the messaging server: " + e.getMessage());
        } finally {
            client.close();
            System.out.println("Bye.");
        }
    }
}
package client;

/**
 * Messaging contract shared by the client, admin and server nodes.
 * Copy this class (same constants) into the admin and server projects.
 */
public final class Protocol {

    private Protocol() {
    }

    // JNDI names (as seen by a remote client; server side uses java:jboss/exported/...)
    public static final String CONNECTION_FACTORY = "jms/RemoteConnectionFactory";
    public static final String SERVER_QUEUE = "jms/queue/serverQueue";
    public static final String NOTIFICATION_TOPIC = "jms/topic/notificationTopic";

    // Message properties
    public static final String PROP_OPERATION = "operation";
    public static final String PROP_RESEARCHER = "researcher";
    public static final String PROP_STATUS = "status";
    public static final String PROP_TARGET = "target";
    public static final String PROP_NOTIFICATION_TYPE = "type";

    // Operations sent by the client node
    public static final String OP_LIST_TITLES = "LIST_TITLES";         // no body
    public static final String OP_ADD_PUBLICATION = "ADD_PUBLICATION"; // title, authors, year
    public static final String OP_MARK_FAVORITE = "MARK_FAVORITE";     // title (extra points)

    // Map body fields
    public static final String FIELD_TITLE = "title";
    public static final String FIELD_AUTHORS = "authors";
    public static final String FIELD_YEAR = "year";

    // Reply status values
    public static final String STATUS_OK = "OK";
    public static final String STATUS_ERROR = "ERROR";

    // Notification targets and types
    public static final String TARGET_ALL = "ALL";
    public static final String NOTIF_APPROVED = "APPROVED";
    public static final String NOTIF_REJECTED = "REJECTED";
}
package protocol;

import java.util.Locale;

/**
 * Messaging contract shared by the client, admin and server nodes.
 * It lives only here (protocol module); the other three modules depend on it,
 * so they always use exactly the same names.
 */
public final class Protocol {

    private Protocol() {
    }

    // JNDI names (as seen by a remote client; server side uses java:jboss/exported/...)
    public static final String CONNECTION_FACTORY = "jms/RemoteConnectionFactory";
    public static final String SERVER_QUEUE = "jms/queue/serverQueue";   // researchers (client node)
    public static final String ADMIN_QUEUE = "jms/queue/adminQueue";     // administrator only (protected in WildFly)
    public static final String NOTIFICATION_TOPIC = "jms/topic/notificationTopic";

    // Message properties
    public static final String PROP_OPERATION = "operation";
    public static final String PROP_RESEARCHER = "researcher";
    public static final String PROP_STATUS = "status";
    public static final String PROP_TARGET = "target";
    public static final String PROP_NOTIFICATION_TYPE = "type";

    // Operations sent by the client node
    public static final String OP_LIST_TITLES = "LIST_TITLES";         // no body (also used by the admin)
    public static final String OP_ADD_PUBLICATION = "ADD_PUBLICATION"; // title, authors, year
    public static final String OP_MARK_FAVORITE = "MARK_FAVORITE";     // title (extra points)

    // Operations sent by the admin node (to the ADMIN_QUEUE)
    public static final String OP_LIST_PENDING = "LIST_PENDING";               // no body
    public static final String OP_APPROVE_PUBLICATION = "APPROVE_PUBLICATION"; // pendingId
    public static final String OP_REJECT_PUBLICATION = "REJECT_PUBLICATION";   // pendingId
    public static final String OP_REMOVE_PUBLICATION = "REMOVE_PUBLICATION";   // title
    public static final String OP_TOP_FAVORITES = "TOP_FAVORITES";             // n (extra points)

    // Map body fields
    public static final String FIELD_TITLE = "title";
    public static final String FIELD_AUTHORS = "authors";
    public static final String FIELD_YEAR = "year";
    public static final String FIELD_PENDING_ID = "pendingId";
    public static final String FIELD_N = "n";

    // Reply status values
    public static final String STATUS_OK = "OK";
    public static final String STATUS_ERROR = "ERROR";

    // Notification targets and types
    public static final String TARGET_ALL = "ALL";       // every researcher
    public static final String TARGET_ADMIN = "ADMIN";   // the administrator
    public static final String NOTIF_APPROVED = "APPROVED";
    public static final String NOTIF_REJECTED = "REJECTED";
    public static final String NOTIF_NEW_PENDING = "NEW_PENDING"; // to the admin: a new proposal arrived
    public static final String NOTIF_REMOVED = "REMOVED";         // to all researchers: a publication was removed
    
    /**
     * The form of a researcher's name used everywhere (selector, client ID,
     * "researcher" property, database): "  Ana   Malva " -> "ana malva".
     * So "Ana" and "ana" are the same researcher.
     */
    public static String normalizeName(String name) {
        if (name == null) {
            return "";
        }
        return name.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /** "ALL" and "ADMIN" are notification targets, so they cannot be researcher names. */
    public static boolean isReservedName(String name) {
        String normalized = normalizeName(name);
        return normalized.equalsIgnoreCase(TARGET_ALL) || normalized.equalsIgnoreCase(TARGET_ADMIN);
    }
}

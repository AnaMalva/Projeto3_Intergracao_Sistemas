package protocol;

import java.util.Locale;


public final class Protocol {

    private Protocol() {
    }


    public static final String CONNECTION_FACTORY = "jms/RemoteConnectionFactory";
    public static final String SERVER_QUEUE = "jms/queue/serverQueue";  
    public static final String ADMIN_QUEUE = "jms/queue/adminQueue"; 
    public static final String NOTIFICATION_TOPIC = "jms/topic/notificationTopic";

    public static final String PROP_OPERATION = "operation";
    public static final String PROP_RESEARCHER = "researcher";
    public static final String PROP_STATUS = "status";
    public static final String PROP_TARGET = "target";
    public static final String PROP_NOTIFICATION_TYPE = "type";

    public static final String OP_LIST_TITLES = "LIST_TITLES";  
    public static final String OP_ADD_PUBLICATION = "ADD_PUBLICATION"; 
    public static final String OP_MARK_FAVORITE = "MARK_FAVORITE";  

    public static final String OP_LIST_PENDING = "LIST_PENDING";              
    public static final String OP_APPROVE_PUBLICATION = "APPROVE_PUBLICATION";
    public static final String OP_REJECT_PUBLICATION = "REJECT_PUBLICATION";
    public static final String OP_REMOVE_PUBLICATION = "REMOVE_PUBLICATION"; 
    public static final String OP_TOP_FAVORITES = "TOP_FAVORITES";            

    public static final String FIELD_TITLE = "title";
    public static final String FIELD_AUTHORS = "authors";
    public static final String FIELD_YEAR = "year";
    public static final String FIELD_PENDING_ID = "pendingId";
    public static final String FIELD_N = "n";

    public static final String STATUS_OK = "OK";
    public static final String STATUS_ERROR = "ERROR";

    public static final String TARGET_ALL = "ALL";       
    public static final String TARGET_ADMIN = "ADMIN";  
    public static final String NOTIF_APPROVED = "APPROVED";
    public static final String NOTIF_REJECTED = "REJECTED";
    public static final String NOTIF_NEW_PENDING = "NEW_PENDING"; 
    public static final String NOTIF_REMOVED = "REMOVED";        
    

    public static String normalizeName(String name) {
        if (name == null) {
            return "";
        }
        return name.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    public static boolean isReservedName(String name) {
        String normalized = normalizeName(name);
        return normalized.equalsIgnoreCase(TARGET_ALL) || normalized.equalsIgnoreCase(TARGET_ADMIN);
    }
}

package server;

import java.util.List;

import data.PendingPublication;
import jakarta.ejb.ActivationConfigProperty;
import jakarta.ejb.MessageDriven;
import jakarta.jms.JMSException;
import jakarta.jms.Message;
import protocol.Protocol;

/**
 * Requests from the administrator (admin node), received on the adminQueue.
 * WildFly only lets users in the "admin" group send to this queue, so every
 * message that arrives here really comes from the administrator.
 */
@MessageDriven(activationConfig = {
    @ActivationConfigProperty(propertyName = "destinationLookup",
            propertyValue = "java:jboss/exported/jms/queue/adminQueue"),
    @ActivationConfigProperty(propertyName = "destinationType",
            propertyValue = "jakarta.jms.Queue")
})
public class AdminMDB extends BaseMDB {

    @Override
    protected String queueName() {
        return "admin";
    }

    @Override
    protected String handle(String operation, String sender, Message request)
            throws JMSException, ServiceException {
        switch (operation) {
            case Protocol.OP_LIST_TITLES:
                return listTitles();
            case Protocol.OP_LIST_PENDING:
                return listPending();
            case Protocol.OP_APPROVE_PUBLICATION:
                return approve(request);
            case Protocol.OP_REJECT_PUBLICATION:
                return reject(request);
            case Protocol.OP_REMOVE_PUBLICATION:
                return remove(request);
            case Protocol.OP_TOP_FAVORITES:
                return topFavorites(request);
            default:
                throw notAllowed(operation);
        }
    }

    private String listTitles() {
        List<String> titles = service.listTitles();
        if (titles.isEmpty()) {
            return "(no publications)";
        }
        return String.join("\n", titles);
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
        publishNotification(Protocol.TARGET_ALL, Protocol.NOTIF_APPROVED,
                "New publication approved: \"" + approved.getTitle() + "\" (proposed by "
                + approved.getResearcher() + ").");
        return "Publication \"" + approved.getTitle() + "\" approved and added.";
    }

    private String reject(Message request) throws JMSException, ServiceException {
        int pendingId = getIntField(request, Protocol.FIELD_PENDING_ID);
        PendingPublication rejected = service.reject(pendingId);
        // Rejected: only the researcher who proposed it is notified
        publishNotification(rejected.getResearcher(), Protocol.NOTIF_REJECTED,
                "Your proposal \"" + rejected.getTitle() + "\" was rejected by the administrator.");
        return "Publication \"" + rejected.getTitle() + "\" rejected. "
                + rejected.getResearcher() + " was notified.";
    }

    private String remove(Message request) throws JMSException, ServiceException {
        String title = getField(request, Protocol.FIELD_TITLE);
        String removedTitle = service.remove(title);
        // Removed: every researcher is notified (it may have been one of their favorites)
        publishNotification(Protocol.TARGET_ALL, Protocol.NOTIF_REMOVED,
                "Publication \"" + removedTitle + "\" was removed by the administrator.");
        return "Publication \"" + removedTitle + "\" removed.";
    }

    private String topFavorites(Message request) throws JMSException, ServiceException {
        int n = getIntField(request, Protocol.FIELD_N);
        List<String> lines = service.topFavorites(n);
        if (lines.isEmpty()) {
            return "(no favorites yet)";
        }
        String text = String.join("\n", lines);
        if (lines.size() < n) {
            // Asked for more than exist: say so, and show the ones there are
            text = "Only " + lines.size() + " publication(s) have been marked as favorite"
                    + " (you asked for " + n + "):\n" + text;
        }
        return text;
    }
}

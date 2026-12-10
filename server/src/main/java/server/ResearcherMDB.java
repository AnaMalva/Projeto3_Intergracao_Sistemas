package server;

import java.util.List;

import jakarta.ejb.ActivationConfigProperty;
import jakarta.ejb.MessageDriven;
import jakarta.jms.JMSException;
import jakarta.jms.Message;
import protocol.Protocol;

/**
 * Requests from the researchers (client node), received on the serverQueue.
 * Only the researcher operations are accepted here; the administrator's
 * operations go to the protected adminQueue (AdminMDB).
 */
@MessageDriven(activationConfig = {
    @ActivationConfigProperty(propertyName = "destinationLookup",
            propertyValue = "java:jboss/exported/jms/queue/serverQueue"),
    @ActivationConfigProperty(propertyName = "destinationType",
            propertyValue = "jakarta.jms.Queue")
})
public class ResearcherMDB extends BaseMDB {

    @Override
    protected String queueName() {
        return "researcher";
    }

    @Override
    protected String handle(String operation, String sender, Message request)
            throws JMSException, ServiceException {
        // Same form of the name as the client uses in its selector and client ID
        String researcher = Protocol.normalizeName(sender);
        if (researcher.isEmpty()) {
            throw new ServiceException("The request does not say who the researcher is.");
        }
        if (Protocol.isReservedName(researcher)) {
            throw new ServiceException("'" + sender + "' is a reserved name and cannot be used by a researcher.");
        }
        switch (operation) {
            case Protocol.OP_LIST_TITLES:
                return listTitles();
            case Protocol.OP_ADD_PUBLICATION:
                return addPublication(request, researcher);
            case Protocol.OP_MARK_FAVORITE:
                return markFavorite(request, researcher);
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

    private String addPublication(Message request, String researcher) throws JMSException, ServiceException {
        String title = getField(request, Protocol.FIELD_TITLE);
        String authors = getField(request, Protocol.FIELD_AUTHORS);
        int year = getIntField(request, Protocol.FIELD_YEAR);
        int pendingId = service.submit(researcher, title, authors, year);
        // Tell the administrator that there is a new proposal to decide on
        publishNotification(Protocol.TARGET_ADMIN, Protocol.NOTIF_NEW_PENDING,
                "New pending publication #" + pendingId + ": \"" + title.trim() + "\" (" + year
                + ") proposed by " + researcher + ".");
        return "Publication \"" + title.trim() + "\" submitted (pending id " + pendingId
                + "). You will be notified when the administrator decides.";
    }

    private String markFavorite(Message request, String researcher) throws JMSException, ServiceException {
        String title = getField(request, Protocol.FIELD_TITLE);
        boolean added = service.markFavorite(researcher, title);
        if (added) {
            return "\"" + title + "\" is now one of your favorites.";
        }
        return "\"" + title + "\" was already one of your favorites.";
    }
}

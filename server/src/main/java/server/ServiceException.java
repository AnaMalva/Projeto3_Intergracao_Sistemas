package server;

import jakarta.ejb.ApplicationException;

/**
 * Error caused by the request itself (for example, a title that does not exist).
 * The message is sent back to the client/admin as the text of an ERROR reply.
 * rollback = true: nothing that was already changed in the database is kept.
 */
@ApplicationException(rollback = true)
public class ServiceException extends Exception {
    private static final long serialVersionUID = 1L;

    public ServiceException(String message) {
        super(message);
    }
}

package server;

import jakarta.ejb.ApplicationException;


@ApplicationException(rollback = true)
public class ServiceException extends Exception {
    private static final long serialVersionUID = 1L;

    public ServiceException(String message) {
        super(message);
    }
}

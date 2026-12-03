package server;

import java.time.LocalDateTime;
import java.time.Year;
import java.util.ArrayList;
import java.util.List;

import data.Favorite;
import data.PendingPublication;
import data.Publication;
import jakarta.ejb.Stateless;
import jakarta.ejb.TransactionAttribute;
import jakarta.ejb.TransactionAttributeType;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * All database work of the server node (JPA).
 * The MDB only deals with messages and calls these methods.
 *
 * REQUIRES_NEW: each method runs in its own transaction. If a method fails,
 * only its database changes are undone; the MDB can still send the ERROR reply.
 */
@Stateless
@TransactionAttribute(TransactionAttributeType.REQUIRES_NEW)
public class PublicationService {

    // Limits checked before saving (they match the column sizes of the tables)
    private static final int MAX_TITLE_LENGTH = 500;
    private static final int MAX_AUTHORS_LENGTH = 2000;
    private static final int MIN_YEAR = 1900;

    @PersistenceContext(unitName = "project3PU")
    private EntityManager em;

    // ------------------------------------------------------------ researcher

    /** All publication titles, in alphabetical order. */
    public List<String> listTitles() {
        return em.createQuery("SELECT p.title FROM Publication p ORDER BY p.title", String.class)
                .getResultList();
    }

    /** Saves a new proposal as pending. Returns the id of the pending proposal. */
    public int submit(String researcher, String title, String authors, int year) throws ServiceException {
        if (researcher == null || researcher.isBlank()) {
            throw new ServiceException("The request does not say who the researcher is.");
        }
        if (title == null || title.isBlank()) {
            throw new ServiceException("The title cannot be empty.");
        }
        title = title.trim();
        if (title.length() > MAX_TITLE_LENGTH) {
            throw new ServiceException("The title is too long (maximum " + MAX_TITLE_LENGTH + " characters).");
        }
        authors = (authors == null) ? "" : authors.trim();
        if (splitAuthors(authors).isEmpty()) {
            throw new ServiceException("There must be at least one author.");
        }
        if (authors.length() > MAX_AUTHORS_LENGTH) {
            throw new ServiceException("The list of authors is too long (maximum " + MAX_AUTHORS_LENGTH
                    + " characters).");
        }
        int currentYear = Year.now().getValue();
        if (year < MIN_YEAR || year > currentYear) {
            throw new ServiceException("The year must be between " + MIN_YEAR + " and " + currentYear
                    + ", not " + year + ".");
        }
        if (findPublication(title) != null) {
            throw new ServiceException("A publication with the title \"" + title + "\" already exists.");
        }
        long alreadyPending = em.createQuery(
                "SELECT COUNT(pp) FROM PendingPublication pp WHERE LOWER(pp.title) = LOWER(:title)", Long.class)
                .setParameter("title", title)
                .getSingleResult();
        if (alreadyPending > 0) {
            throw new ServiceException("The publication \"" + title + "\" is already waiting for approval.");
        }

        PendingPublication pending = new PendingPublication();
        pending.setResearcher(researcher);
        pending.setTitle(title);
        pending.setAuthors(authors);
        pending.setYear(year);
        pending.setSubmittedAt(LocalDateTime.now());
        em.persist(pending);
        em.flush(); // makes the database generate the id now
        return pending.getId();
    }

    /** Marks a publication as favorite. Returns false if it was already a favorite. */
    public boolean markFavorite(String researcher, String title) throws ServiceException {
        if (researcher == null || researcher.isBlank()) {
            throw new ServiceException("The request does not say who the researcher is.");
        }
        Publication publication = findPublication(title);
        if (publication == null) {
            throw new ServiceException("There is no publication with the title \"" + title + "\".");
        }
        long count = em.createQuery(
                "SELECT COUNT(f) FROM Favorite f WHERE f.researcher = :researcher AND f.publication = :publication",
                Long.class)
                .setParameter("researcher", researcher)
                .setParameter("publication", publication)
                .getSingleResult();
        if (count > 0) {
            return false;
        }
        Favorite favorite = new Favorite();
        favorite.setResearcher(researcher);
        favorite.setPublication(publication);
        em.persist(favorite);
        return true;
    }

    // ----------------------------------------------------------------- admin

    /** All proposals waiting for a decision, oldest first. */
    public List<PendingPublication> listPending() {
        return em.createQuery("SELECT pp FROM PendingPublication pp ORDER BY pp.submittedAt, pp.id",
                PendingPublication.class).getResultList();
    }

    /** Moves a pending proposal into the publications table. Returns the proposal. */
    public PendingPublication approve(int pendingId) throws ServiceException {
        PendingPublication pending = findPending(pendingId);
        if (findPublication(pending.getTitle()) != null) {
            throw new ServiceException("A publication with the title \"" + pending.getTitle()
                    + "\" already exists. Reject this proposal instead.");
        }

        Publication publication = new Publication();
        publication.setTitle(pending.getTitle());
        publication.setYear(pending.getYear());
        publication.setAuthors(splitAuthors(pending.getAuthors()));
        em.persist(publication);
        em.remove(pending);
        return pending;
    }

    /** Deletes a pending proposal. Returns the proposal (to know who to notify). */
    public PendingPublication reject(int pendingId) throws ServiceException {
        PendingPublication pending = findPending(pendingId);
        em.remove(pending);
        return pending;
    }

    /** Removes a publication (and the favorites that point to it). Returns its exact title. */
    public String remove(String title) throws ServiceException {
        Publication publication = findPublication(title);
        if (publication == null) {
            throw new ServiceException("There is no publication with the title \"" + title + "\".");
        }
        em.createQuery("DELETE FROM Favorite f WHERE f.publication = :publication")
                .setParameter("publication", publication)
                .executeUpdate();
        em.remove(publication);
        em.flush(); // if the database refuses the delete, we find out here
        return publication.getTitle();
    }

    /** The n titles most often marked as favorite, as lines "1. title (3 favorites)". */
    public List<String> topFavorites(int n) throws ServiceException {
        if (n <= 0) {
            throw new ServiceException("N must be greater than 0.");
        }
        List<Object[]> rows = em.createQuery(
                "SELECT f.publication.title, COUNT(f) FROM Favorite f "
                + "GROUP BY f.publication.title ORDER BY COUNT(f) DESC, f.publication.title",
                Object[].class)
                .setMaxResults(n)
                .getResultList();

        List<String> lines = new ArrayList<String>();
        int position = 1;
        for (Object[] row : rows) {
            lines.add(position + ". " + row[0] + " (" + row[1] + " favorites)");
            position++;
        }
        return lines;
    }

    // --------------------------------------------------------------- helpers

    /** Finds a publication by title, ignoring upper/lower case. Returns null if it does not exist. */
    private Publication findPublication(String title) {
        if (title == null || title.isBlank()) {
            return null;
        }
        List<Publication> found = em.createQuery(
                "SELECT p FROM Publication p WHERE LOWER(p.title) = LOWER(:title)", Publication.class)
                .setParameter("title", title.trim())
                .getResultList();
        return found.isEmpty() ? null : found.get(0);
    }

    private PendingPublication findPending(int pendingId) throws ServiceException {
        PendingPublication pending = em.find(PendingPublication.class, pendingId);
        if (pending == null) {
            throw new ServiceException("There is no pending publication with id " + pendingId + ".");
        }
        return pending;
    }

    /** "Ana Silva, Rui Costa" -> ["Ana Silva", "Rui Costa"] */
    private List<String> splitAuthors(String authors) {
        List<String> list = new ArrayList<String>();
        if (authors == null) {
            return list;
        }
        for (String author : authors.split(",")) {
            String name = author.trim();
            if (!name.isEmpty()) {
                list.add(name);
            }
        }
        return list;
    }
}

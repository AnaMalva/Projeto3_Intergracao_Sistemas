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

@Stateless
@TransactionAttribute(TransactionAttributeType.REQUIRES_NEW)
public class PublicationService {

    @PersistenceContext(unitName = "project3PU")
    private EntityManager em;

    public List<String> listTitles() {
        return em.createQuery("SELECT p.title FROM Publication p ORDER BY p.title", String.class)
                .getResultList();
    }

    public int submit(String researcher, String title, String authors, int year) throws ServiceException {
        int maxTitleLength = 500;
        int maxAuthorsLength = 2000;
        int minYear = 1900;

        if (researcher == null || researcher.isBlank()) {
            throw new ServiceException("The request does not say who the researcher is.");
        }
        if (title == null || title.isBlank()) {
            throw new ServiceException("The title cannot be empty.");
        }
        title = title.trim();
        if (title.length() > maxTitleLength) {
            throw new ServiceException("The title is too long (maximum " + maxTitleLength + " characters).");
        }
        authors = (authors == null) ? "" : authors.trim();
        if (splitAuthors(authors).isEmpty()) {
            throw new ServiceException("There must be at least one author.");
        }
        if (authors.length() > maxAuthorsLength) {
            throw new ServiceException("The list of authors is too long (maximum " + maxAuthorsLength
                    + " characters).");
        }
        int currentYear = Year.now().getValue();
        if (year < minYear || year > currentYear) {
            throw new ServiceException("The year must be between " + minYear + " and " + currentYear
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
        em.flush();
        return pending.getId();
    }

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

    public List<PendingPublication> listPending() {
        return em.createQuery("SELECT pp FROM PendingPublication pp ORDER BY pp.submittedAt, pp.id",
                PendingPublication.class).getResultList();
    }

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

    public PendingPublication reject(int pendingId) throws ServiceException {
        PendingPublication pending = findPending(pendingId);
        em.remove(pending);
        return pending;
    }

    public String remove(String title) throws ServiceException {
        Publication publication = findPublication(title);
        if (publication == null) {
            throw new ServiceException("There is no publication with the title \"" + title + "\".");
        }
        em.createQuery("DELETE FROM Favorite f WHERE f.publication = :publication")
                .setParameter("publication", publication)
                .executeUpdate();
        em.remove(publication);
        em.flush(); 
        return publication.getTitle();
    }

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
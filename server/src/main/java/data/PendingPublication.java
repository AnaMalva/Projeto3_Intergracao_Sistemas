package data;

import java.io.Serializable;
import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A publication proposed by a researcher that is waiting for the
 * administrator's decision (approve or reject).
 */
@Entity
@Table(name = "pending_publication", schema = "publications_db")
public class PendingPublication implements Serializable {
    private static final long serialVersionUID = 1L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;

    @Column(nullable = false, length = 500)
    private String title;

    // Authors exactly as the researcher typed them (comma separated)
    @Column(length = 2000)
    private String authors;

    private int year;

    // Name of the researcher who proposed it (used to notify a rejection)
    @Column(nullable = false)
    private String researcher;

    private LocalDateTime submittedAt;

    public PendingPublication() {
    }

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getAuthors() { return authors; }
    public void setAuthors(String authors) { this.authors = authors; }

    public int getYear() { return year; }
    public void setYear(int year) { this.year = year; }

    public String getResearcher() { return researcher; }
    public void setResearcher(String researcher) { this.researcher = researcher; }

    public LocalDateTime getSubmittedAt() { return submittedAt; }
    public void setSubmittedAt(LocalDateTime submittedAt) { this.submittedAt = submittedAt; }
}

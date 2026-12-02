package server;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "pending_publication", schema = "publications_db")
public class PendingPublication {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String title;

    private String authors; // comma separated, as typed by the researcher

    private int year;

    @Column(nullable = false)
    private String submittedBy;

    protected PendingPublication() {
        // required by JPA
    }

    public PendingPublication(String title, String authors, int year, String submittedBy) {
        this.title = title;
        this.authors = authors;
        this.year = year;
        this.submittedBy = submittedBy;
    }

    public Long getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getAuthors() {
        return authors;
    }

    public int getYear() {
        return year;
    }

    public String getSubmittedBy() {
        return submittedBy;
    }
}
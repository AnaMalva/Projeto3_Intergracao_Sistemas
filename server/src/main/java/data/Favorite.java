package data;

import java.io.Serializable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * "Researcher X marked publication Y as favorite" (extra points).
 * The same researcher can only mark the same publication once.
 */
@Entity
@Table(name = "favorite", schema = "publications_db",
       uniqueConstraints = @UniqueConstraint(columnNames = {"researcher", "publication_id"}))
public class Favorite implements Serializable {
    private static final long serialVersionUID = 1L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;

    @Column(nullable = false)
    private String researcher;

    @ManyToOne(optional = false)
    @JoinColumn(name = "publication_id")
    private Publication publication;

    public Favorite() {
    }

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }

    public String getResearcher() { return researcher; }
    public void setResearcher(String researcher) { this.researcher = researcher; }

    public Publication getPublication() { return publication; }
    public void setPublication(Publication publication) { this.publication = publication; }
}

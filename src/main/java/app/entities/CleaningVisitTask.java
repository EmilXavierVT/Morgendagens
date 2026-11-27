package app.entities;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "cleaning_visit_tasks")
public class CleaningVisitTask {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "checklist_id")
    private CleaningVisitChecklist checklist;

    private int sectionOrder;
    private int sortOrder;

    @Column(nullable = false, length = 200)
    private String room;

    @Column(nullable = false, length = 2000)
    private String instruction;

    private boolean completed;
}

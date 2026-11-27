package app.entities;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "cleaning_visit_checklists", uniqueConstraints = @UniqueConstraint(columnNames = {"cleaning_list_id", "appointment_id"}))
public class CleaningVisitChecklist {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "cleaning_list_id")
    private CleaningList cleaningList;

    @ManyToOne(optional = false)
    @JoinColumn(name = "appointment_id")
    private CleaningAppointment appointment;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(columnDefinition = "text")
    private String notes;

    @OneToMany(mappedBy = "checklist", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC, id ASC")
    private List<CleaningVisitTask> tasks = new ArrayList<>();
}

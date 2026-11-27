package app.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Embeddable
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class CleaningListItem {
    @Column(nullable = false)
    private int sectionOrder;

    @Column(nullable = false, length = 200)
    private String room;

    @Column(nullable = false, length = 2000)
    private String instruction;
}

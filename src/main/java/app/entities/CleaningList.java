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
@Table(name = "cleaning_lists")
@org.hibernate.annotations.Check(constraints = "(economic_customer_number IS NOT NULL AND cleaning_client_id IS NULL) OR (economic_customer_number IS NULL AND cleaning_client_id IS NOT NULL)")
public class CleaningList {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne
    @JoinColumn(name = "economic_customer_number", referencedColumnName = "economic_customer_number", unique = true)
    private EconomicCustomer economicCustomer;

    @ManyToOne
    @JoinColumn(name = "cleaning_client_id", unique = true)
    private User cleaningClient;

    @Version
    private Long version;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(columnDefinition = "text")
    private String notes;

    @ElementCollection
    @CollectionTable(name = "cleaning_list_items", joinColumns = @JoinColumn(name = "cleaning_list_id"))
    @OrderColumn(name = "item_order")
    private List<CleaningListItem> items = new ArrayList<>();
}

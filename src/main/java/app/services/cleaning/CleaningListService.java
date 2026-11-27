package app.services.cleaning;

import app.dto.CleaningListDTO;
import app.dto.UserDTO;
import app.entities.*;
import app.exceptions.ApiException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.LockModeType;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.*;

public class CleaningListService {
    private final EntityManagerFactory emf;

    public CleaningListService(EntityManagerFactory emf) {
        this.emf = Objects.requireNonNull(emf);
    }

    public List<CleaningListDTO.Customer> getCustomers(UserDTO actor) {
        try (EntityManager em = emf.createEntityManager()) {
            Set<String> visible = canEdit(actor) ? null : visibleCustomerKeys(em, actor);
            Set<String> saved = new HashSet<>();
            em.createQuery("SELECT list FROM CleaningList list", CleaningList.class)
                    .getResultList().forEach(list -> saved.add(customerKey(list)));
            List<CleaningListDTO.Customer> customers = new ArrayList<>();
            for (EconomicCustomer customer : em.createQuery("SELECT c FROM EconomicCustomer c WHERE c.economicAvailable = true", EconomicCustomer.class).getResultList()) {
                String key = "economic:" + customer.getCustomerNumber();
                if (isCleaningCustomer(customer) && (visible == null || visible.contains(key))) {
                    customers.add(new CleaningListDTO.Customer(key, customer.getName(), customer.getCustomerNumber(), null, saved.contains(key)));
                }
            }
            for (User client : em.createQuery("SELECT DISTINCT u FROM User u JOIN u.roles r WHERE r.roleName = 'CLEANING_CLIENT'", User.class).getResultList()) {
                String key = "client:" + client.getId();
                if (visible == null || visible.contains(key)) {
                    String name = (Objects.toString(client.getFirstName(), "") + " " + Objects.toString(client.getLastName(), "")).trim();
                    customers.add(new CleaningListDTO.Customer(key, name.isEmpty() ? client.getEmail() : name, null, client.getId(), saved.contains(key)));
                }
            }
            customers.sort(Comparator.comparing(customer -> Objects.toString(customer.name(), ""), String.CASE_INSENSITIVE_ORDER));
            return customers;
        }
    }

    public CleaningListDTO get(String type, long id, UserDTO actor) {
        try (EntityManager em = emf.createEntityManager()) {
            requireOwner(em, type, id);
            if (!canEdit(actor) && !visibleCustomerKeys(em, actor).contains(type + ":" + id)) {
                throw new ApiException(403, "You can only view cleaning lists for your own customers");
            }
            CleaningList list = find(em, type, id);
            return list == null ? new CleaningListDTO(null, null, "Cleaning list", "", List.of()) : toDto(list);
        }
    }

    public CleaningListDTO save(String type, long id, CleaningListDTO dto, UserDTO actor) {
        if (!canEdit(actor)) throw new ApiException(403, "Only cleaning managers and admins can edit cleaning lists");
        validate(dto);
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                Object owner = requireOwner(em, type, id);
                // Lock the customer as well so simultaneous first saves cannot create duplicate lists.
                em.lock(owner, LockModeType.PESSIMISTIC_WRITE);
                CleaningList list = find(em, type, id);
                if (!Objects.equals(list == null ? null : list.getVersion(), dto.version())) {
                    throw new ApiException(409, "This cleaning list changed. Refresh it before saving your edits.");
                }
                if (list == null) {
                    list = new CleaningList();
                    if (owner instanceof EconomicCustomer customer) list.setEconomicCustomer(customer);
                    else list.setCleaningClient((User) owner);
                }
                list.setTitle(dto.title().trim());
                list.setNotes(dto.notes() == null ? "" : dto.notes().trim());
                list.getItems().clear();
                for (int index = 0; index < dto.sections().size(); index++) {
                    CleaningListDTO.Section section = dto.sections().get(index);
                    for (String task : section.tasks()) {
                        list.getItems().add(new CleaningListItem(index, section.title().trim(), task.trim()));
                    }
                }
                if (list.getId() == null) em.persist(list);
                em.flush();
                CleaningListDTO result = toDto(list);
                em.getTransaction().commit();
                return result;
            } catch (RuntimeException failure) {
                if (em.getTransaction().isActive()) em.getTransaction().rollback();
                throw failure;
            }
        }
    }

    public List<CleaningListDTO.Template> getTemplates(UserDTO actor) {
        if (!canEdit(actor)) throw new ApiException(403, "Only cleaning managers and admins can access document lists");
        String file = System.getProperty("CLEANING_LIST_TEMPLATES_FILE");
        if (file == null || file.isBlank()) file = System.getenv("CLEANING_LIST_TEMPLATES_FILE");
        if (file == null || file.isBlank()) return List.of();
        try (var stream = Files.newInputStream(Path.of(file.trim()))) {
            return new ObjectMapper().readValue(stream, new TypeReference<>() {});
        } catch (IOException failure) {
            throw new IllegalStateException("Could not read the configured private cleaning document lists", failure);
        }
    }

    public static boolean canEdit(UserDTO actor) {
        return hasRole(actor, "ADMIN") || hasRole(actor, "CLEANING_MANAGER");
    }

    private Set<String> visibleCustomerKeys(EntityManager em, UserDTO actor) {
        if (actor == null || actor.getEmail() == null) throw new ApiException(401, "Not authenticated");
        User user = em.createQuery("SELECT u FROM User u WHERE u.email = :email", User.class)
                .setParameter("email", actor.getEmail()).getResultStream().findFirst()
                .orElseThrow(() -> new ApiException(401, "User not found"));
        Set<String> keys = new HashSet<>();
        if (hasRole(actor, "CLEANING_CLIENT")) keys.add("client:" + user.getId());
        List<CleaningAppointment> appointments = em.createQuery("""
                SELECT a FROM CleaningAppointment a
                LEFT JOIN FETCH a.project p LEFT JOIN FETCH p.economicCustomer
                LEFT JOIN FETCH a.cleaningClient
                WHERE (:staff = true AND a.cleaningStaff.id = :id)
                   OR (:client = true AND a.cleaningClient.id = :id)
                """, CleaningAppointment.class)
                .setParameter("staff", hasRole(actor, "CLEANING_STAFF"))
                .setParameter("client", hasRole(actor, "CLEANING_CLIENT"))
                .setParameter("id", user.getId()).getResultList();
        for (CleaningAppointment appointment : appointments) {
            if (appointment.getCleaningClient() != null) keys.add("client:" + appointment.getCleaningClient().getId());
            if (appointment.getProject() != null && appointment.getProject().getEconomicCustomer() != null) {
                keys.add("economic:" + appointment.getProject().getEconomicCustomer().getCustomerNumber());
            }
        }
        return keys;
    }

    private Object requireOwner(EntityManager em, String type, long id) {
        if (id <= 0) throw new ApiException(400, "Choose a valid cleaning customer");
        if ("economic".equals(type) && id <= Integer.MAX_VALUE) {
            return em.createQuery("SELECT c FROM EconomicCustomer c WHERE c.customerNumber = :number", EconomicCustomer.class)
                    .setParameter("number", (int) id).getResultStream()
                    .filter(CleaningListService::isCleaningCustomer).findFirst()
                    .orElseThrow(() -> new ApiException(404, "Cleaning customer not found"));
        }
        if ("client".equals(type)) {
            User user = em.find(User.class, id);
            if (user != null && user.getRolesAsStrings().contains("CLEANING_CLIENT")) return user;
            throw new ApiException(404, "Cleaning customer not found");
        }
        throw new ApiException(400, "Unknown cleaning customer type");
    }

    private CleaningList find(EntityManager em, String type, long id) {
        String field = "economic".equals(type) ? "economicCustomer.customerNumber" : "cleaningClient.id";
        Object parameter;
        if ("economic".equals(type)) parameter = Integer.valueOf((int) id);
        else parameter = Long.valueOf(id);
        return em.createQuery("SELECT list FROM CleaningList list WHERE list." + field + " = :id", CleaningList.class)
                .setParameter("id", parameter).getResultStream().findFirst().orElse(null);
    }

    private CleaningListDTO toDto(CleaningList list) {
        List<CleaningListDTO.Section> sections = new ArrayList<>();
        int previousSection = -1;
        for (CleaningListItem item : list.getItems()) {
            if (sections.isEmpty() || previousSection != item.getSectionOrder()) {
                sections.add(new CleaningListDTO.Section(item.getRoom(), new ArrayList<>()));
                previousSection = item.getSectionOrder();
            }
            sections.get(sections.size() - 1).tasks().add(item.getInstruction());
        }
        return new CleaningListDTO(list.getId(), list.getVersion(), list.getTitle(), list.getNotes(), sections);
    }

    private void validate(CleaningListDTO dto) {
        if (dto == null || !validText(dto.title(), 200)) throw new ApiException(400, "A list title of up to 200 characters is required");
        if (dto.notes() != null && dto.notes().length() > 10000) throw new ApiException(400, "Care notes must be at most 10000 characters");
        if (dto.sections() == null || dto.sections().isEmpty() || dto.sections().size() > 100) {
            throw new ApiException(400, "Add between 1 and 100 rooms to the cleaning list");
        }
        int taskCount = 0;
        for (CleaningListDTO.Section section : dto.sections()) {
            if (section == null || !validText(section.title(), 200) || section.tasks() == null || section.tasks().isEmpty()) {
                throw new ApiException(400, "Every room needs a name and at least one task");
            }
            for (String task : section.tasks()) {
                if (!validText(task, 2000)) throw new ApiException(400, "Every task needs between 1 and 2000 characters");
                if (++taskCount > 1000) throw new ApiException(400, "A cleaning list can contain up to 1000 tasks");
            }
        }
    }

    private static boolean validText(String value, int max) {
        return value != null && !value.isBlank() && value.length() <= max;
    }

    private static boolean hasRole(UserDTO user, String role) {
        return user != null && user.getRoles() != null && user.getRoles().stream().anyMatch(role::equalsIgnoreCase);
    }

    public static boolean isCleaningCustomer(EconomicCustomer customer) {
        String group = Normalizer.normalize(Objects.toString(customer.getCustomerGroupName(), ""), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        return Objects.equals(customer.getCustomerGroupNumber(), 5) || group.contains("cleaning")
                || group.contains("rengoring") || group.contains("rengoering");
    }

    private String customerKey(CleaningList list) {
        return list.getEconomicCustomer() != null ? "economic:" + list.getEconomicCustomer().getCustomerNumber()
                : "client:" + list.getCleaningClient().getId();
    }
}

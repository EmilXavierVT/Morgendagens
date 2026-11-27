package app.services.cleaning;

import app.dto.CleaningListDTO;
import app.dto.CleaningVisitChecklistDTO;
import app.dto.UserDTO;
import app.entities.*;
import app.exceptions.ApiException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.LockModeType;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

public class CleaningVisitChecklistService {
    private final EntityManagerFactory emf;
    private final CleaningListService lists;

    public CleaningVisitChecklistService(EntityManagerFactory emf) {
        this.emf = emf;
        lists = new CleaningListService(emf);
    }

    public List<CleaningVisitChecklistDTO.Visit> visits(String type, long customerId, UserDTO actor) {
        lists.get(type, customerId, actor);
        try (EntityManager em = emf.createEntityManager()) {
            boolean customerOwner = ownsCustomerAsClient(em, type, customerId, actor);
            String owner = "economic".equals(type) ? "p.economicCustomer.customerNumber" : "a.cleaningClient.id";
            Object ownerId;
            if ("economic".equals(type)) ownerId = Integer.valueOf((int) customerId);
            else ownerId = Long.valueOf(customerId);
            return em.createQuery("SELECT a FROM CleaningAppointment a LEFT JOIN FETCH a.project p LEFT JOIN FETCH a.cleaningStaff WHERE "
                            + owner + " = :owner ORDER BY a.appointmentTime DESC, a.id DESC", CleaningAppointment.class)
                    .setParameter("owner", ownerId).getResultList().stream()
                    .filter(visit -> canRead(visit, actor, customerOwner))
                    .map(visit -> new CleaningVisitChecklistDTO.Visit(visit.getId(), visit.getAppointmentTime(),
                            staffName(visit.getCleaningStaff()), canComplete(visit, actor)))
                    .toList();
        }
    }

    public CleaningVisitChecklistDTO get(String type, long customerId, long visitId, UserDTO actor) {
        CleaningListDTO list = lists.get(type, customerId, actor);
        try (EntityManager em = emf.createEntityManager()) {
            CleaningAppointment visit = requireVisit(em, type, customerId, visitId, actor);
            CleaningVisitChecklist checklist = find(em, list.id(), visitId);
            return checklist == null ? new CleaningVisitChecklistDTO(null, visitId, list.title(), list.notes(), canComplete(visit, actor), List.of())
                    : toDto(checklist, actor);
        }
    }

    public CleaningVisitChecklistDTO start(String type, long customerId, long visitId, UserDTO actor) {
        CleaningListDTO list = lists.get(type, customerId, actor);
        if (list.id() == null) throw new ApiException(400, "Add a customer cleaning list before starting a visit checklist");
        return write(em -> {
            CleaningAppointment visit = requireVisit(em, type, customerId, visitId, actor);
            requireCompletionAccess(visit, actor);
            em.lock(visit, LockModeType.PESSIMISTIC_WRITE);
            CleaningVisitChecklist existing = find(em, list.id(), visitId);
            if (existing != null) return toDto(existing, actor);
            CleaningList source = em.find(CleaningList.class, list.id());
            em.lock(source, LockModeType.PESSIMISTIC_READ);
            CleaningVisitChecklist checklist = new CleaningVisitChecklist();
            checklist.setCleaningList(source);
            checklist.setAppointment(visit);
            checklist.setTitle(source.getTitle());
            checklist.setNotes(source.getNotes());
            for (CleaningListItem item : source.getItems()) {
                CleaningVisitTask task = new CleaningVisitTask();
                task.setChecklist(checklist);
                task.setSectionOrder(item.getSectionOrder());
                task.setSortOrder(checklist.getTasks().size());
                task.setRoom(item.getRoom());
                task.setInstruction(item.getInstruction());
                checklist.getTasks().add(task);
            }
            em.persist(checklist);
            em.flush();
            return toDto(checklist, actor);
        });
    }

    public CleaningVisitChecklistDTO.Task complete(String type, long customerId, long visitId, long taskId,
                                                   CleaningVisitChecklistDTO.Completion completion, UserDTO actor) {
        if (completion == null || completion.completed() == null) throw new ApiException(400, "completed must be true or false");
        CleaningListDTO list = lists.get(type, customerId, actor);
        return write(em -> {
            CleaningAppointment visit = requireVisit(em, type, customerId, visitId, actor);
            requireCompletionAccess(visit, actor);
            CleaningVisitTask task = em.find(CleaningVisitTask.class, taskId);
            if (task == null || !Objects.equals(task.getChecklist().getAppointment().getId(), visitId)
                    || !Objects.equals(task.getChecklist().getCleaningList().getId(), list.id())) {
                throw new ApiException(404, "Task not found for this customer's visit");
            }
            task.setCompleted(completion.completed());
            em.flush();
            return taskDto(task);
        });
    }

    private CleaningAppointment requireVisit(EntityManager em, String type, long customerId, long visitId, UserDTO actor) {
        CleaningAppointment visit = em.find(CleaningAppointment.class, visitId);
        boolean matches = visit != null && ("economic".equals(type)
                ? visit.getProject() != null && visit.getProject().getEconomicCustomer() != null
                    && visit.getProject().getEconomicCustomer().getCustomerNumber().longValue() == customerId
                : visit.getCleaningClient() != null && visit.getCleaningClient().getId() == customerId);
        if (!matches) throw new ApiException(404, "Cleaning visit not found for this customer");
        if (!canRead(visit, actor, ownsCustomerAsClient(em, type, customerId, actor))) throw new ApiException(403, "You can only access your own cleaning visits");
        return visit;
    }

    private boolean canRead(CleaningAppointment visit, UserDTO actor, boolean customerOwner) {
        return CleaningListService.canEdit(actor)
                || (hasRole(actor, "CLEANING_STAFF") && sameUser(visit.getCleaningStaff(), actor))
                || customerOwner;
    }

    private boolean ownsCustomerAsClient(EntityManager em, String type, long customerId, UserDTO actor) {
        if (!hasRole(actor, "CLEANING_CLIENT")) return false;
        if ("client".equals(type)) return sameUser(em.find(User.class, customerId), actor);
        return em.createQuery("SELECT COUNT(a) FROM CleaningAppointment a WHERE a.project.economicCustomer.customerNumber = :customer AND a.cleaningClient.email = :email", Long.class)
                .setParameter("customer", (int) customerId).setParameter("email", actor.getEmail()).getSingleResult() > 0;
    }

    private boolean canComplete(CleaningAppointment visit, UserDTO actor) {
        return visit.getCancellationTime() == null && !visit.isVacation()
                && (CleaningListService.canEdit(actor) || (hasRole(actor, "CLEANING_STAFF") && sameUser(visit.getCleaningStaff(), actor)));
    }

    private void requireCompletionAccess(CleaningAppointment visit, UserDTO actor) {
        if (!canComplete(visit, actor)) throw new ApiException(403, "Only the assigned cleaning staff or a manager can complete tasks for an active visit");
    }

    private boolean sameUser(User user, UserDTO actor) {
        return user != null && actor != null && Objects.equals(user.getEmail(), actor.getEmail());
    }

    private boolean hasRole(UserDTO actor, String role) {
        return actor != null && actor.getRoles() != null && actor.getRoles().stream().anyMatch(role::equalsIgnoreCase);
    }

    private String staffName(User staff) {
        if (staff == null) return "Unassigned";
        String name = (Objects.toString(staff.getFirstName(), "") + " " + Objects.toString(staff.getLastName(), "")).trim();
        return name.isEmpty() ? staff.getEmail() : name;
    }

    private CleaningVisitChecklist find(EntityManager em, Long listId, long visitId) {
        if (listId == null) return null;
        return em.createQuery("SELECT c FROM CleaningVisitChecklist c WHERE c.cleaningList.id = :list AND c.appointment.id = :visit", CleaningVisitChecklist.class)
                .setParameter("list", listId).setParameter("visit", visitId).getResultStream().findFirst().orElse(null);
    }

    private CleaningVisitChecklistDTO toDto(CleaningVisitChecklist checklist, UserDTO actor) {
        List<CleaningVisitChecklistDTO.Section> sections = new ArrayList<>();
        int previous = -1;
        for (CleaningVisitTask task : checklist.getTasks()) {
            if (sections.isEmpty() || previous != task.getSectionOrder()) {
                sections.add(new CleaningVisitChecklistDTO.Section(task.getRoom(), new ArrayList<>()));
                previous = task.getSectionOrder();
            }
            sections.get(sections.size() - 1).tasks().add(taskDto(task));
        }
        return new CleaningVisitChecklistDTO(checklist.getId(), checklist.getAppointment().getId(), checklist.getTitle(),
                checklist.getNotes(), canComplete(checklist.getAppointment(), actor), sections);
    }

    private CleaningVisitChecklistDTO.Task taskDto(CleaningVisitTask task) {
        return new CleaningVisitChecklistDTO.Task(task.getId(), task.getInstruction(), task.isCompleted());
    }

    private <T> T write(Function<EntityManager, T> action) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                T result = action.apply(em);
                em.getTransaction().commit();
                return result;
            } catch (RuntimeException failure) {
                if (em.getTransaction().isActive()) em.getTransaction().rollback();
                throw failure;
            }
        }
    }
}

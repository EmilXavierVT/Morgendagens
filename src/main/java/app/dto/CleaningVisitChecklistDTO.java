package app.dto;

import java.time.LocalDateTime;
import java.util.List;

public record CleaningVisitChecklistDTO(Long id, Long appointmentId, String title, String notes,
                                       boolean canComplete, List<Section> sections) {
    public record Section(String title, List<Task> tasks) {}
    public record Task(Long id, String text, boolean completed) {}
    public record Visit(Long id, LocalDateTime appointmentTime, String staffName, boolean canComplete) {}
    public record Completion(Boolean completed) {}
}

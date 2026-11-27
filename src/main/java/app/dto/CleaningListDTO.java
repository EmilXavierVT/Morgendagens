package app.dto;

import java.util.List;

public record CleaningListDTO(Long id, Long version, String title, String notes, List<Section> sections) {
    public record Section(String title, List<String> tasks) {}
    public record Customer(String key, String name, Integer customerNumber, Long cleaningClientId, boolean hasList) {}
    public record Template(String key, String customerName, String title, String notes, List<Section> sections) {}
}

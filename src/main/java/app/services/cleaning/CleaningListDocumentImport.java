package app.services.cleaning;

import app.dto.CleaningListDTO;
import app.dto.UserDTO;
import app.exceptions.ApiException;
import jakarta.persistence.EntityManagerFactory;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/** Imports each source section only when exactly one cleaning customer has that first name. */
public final class CleaningListDocumentImport {
    private CleaningListDocumentImport() {}

    public static int importMatchingLists(EntityManagerFactory emf) {
        CleaningListService service = new CleaningListService(emf);
        UserDTO migrationActor = new UserDTO("cleaning-document-import", Set.of("ADMIN"));
        List<CleaningListDTO.Customer> customers = service.getCustomers(migrationActor);
        int imported = 0;
        for (CleaningListDTO.Template template : service.getTemplates(migrationActor)) {
            List<CleaningListDTO.Customer> matches = customers.stream()
                    .filter(customer -> firstName(customer.name()).equals(firstName(template.customerName())))
                    .toList();
            if (matches.size() != 1 || matches.get(0).hasList()) continue;
            String[] owner = matches.get(0).key().split(":");
            try {
                service.save(owner[0], Long.parseLong(owner[1]), new CleaningListDTO(null, null,
                        template.title(), template.notes(), template.sections()), migrationActor);
                imported++;
            } catch (ApiException conflict) {
                // Another instance may have imported the same customer after the directory was read.
                if (conflict.getCode() != 409) throw conflict;
            }
        }
        return imported;
    }

    private static String firstName(String name) {
        return Normalizer.normalize(Objects.toString(name, "").trim(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).split("\\s+", 2)[0];
    }
}

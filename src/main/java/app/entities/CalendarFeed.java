package app.entities;

import java.util.Locale;
import java.util.Set;

public enum CalendarFeed {
    CATERING("catering", "Catering", "ADMIN"),
    CLEANING("cleaning", "Cleaning", "ADMIN", "CLEANING_MANAGER"),
    MY_CLEANING("my-cleaning", "My cleaning schedule", "CLEANING_STAFF"),
    ADMIN("admin", "Admin calendar", "ADMIN"),
    SHIFTS("shifts", "My shifts", "EMPLOYEE");

    private final String slug;
    private final String title;
    private final Set<String> roles;

    CalendarFeed(String slug, String title, String... roles) {
        this.slug = slug;
        this.title = "Morgendagens · " + title;
        this.roles = Set.of(roles);
    }

    public static CalendarFeed fromSlug(String slug) {
        for (CalendarFeed feed : values()) {
            if (feed.slug.equals(slug)) return feed;
        }
        return null;
    }

    public String title() {
        return title;
    }

    public boolean isAllowedFor(User owner) {
        return owner.getRolesAsStrings().stream()
                .anyMatch(role -> roles.contains(role.toUpperCase(Locale.ROOT)));
    }
}

package app.services.calendar;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

final class ICalendarWriter {
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'", Locale.ROOT)
            .withZone(ZoneOffset.UTC);

    private final StringBuilder output = new StringBuilder();
    private final String stamp = UTC.format(Instant.now());

    ICalendarWriter(String name) {
        line("BEGIN:VCALENDAR");
        line("VERSION:2.0");
        line("PRODID:-//Morgendagens Maaltid//Calendar Subscriptions//EN");
        line("CALSCALE:GREGORIAN");
        line("X-WR-CALNAME:" + escape(name));
    }

    void timedEvent(String id, String title, Instant start, Instant end, String location, String description, boolean busy) {
        if (start == null) return;

        beginEvent(id, title, location, description, busy);
        line("DTSTART:" + UTC.format(start));
        if (end != null && end.truncatedTo(ChronoUnit.SECONDS).isAfter(start.truncatedTo(ChronoUnit.SECONDS))) {
            line("DTEND:" + UTC.format(end));
        }
        line("END:VEVENT");
    }

    void allDayEvent(String id, String title, LocalDate day, LocalDate end, String location, String description) {
        if (day == null) return;

        beginEvent(id, title, location, description, true);
        line("DTSTART;VALUE=DATE:" + day.format(DateTimeFormatter.BASIC_ISO_DATE));
        if (end != null && end.isAfter(day)) {
            line("DTEND;VALUE=DATE:" + end.format(DateTimeFormatter.BASIC_ISO_DATE));
        }
        line("END:VEVENT");
    }

    String finish() {
        line("END:VCALENDAR");
        return output.toString();
    }

    private void beginEvent(String id, String title, String location, String description, boolean busy) {
        line("BEGIN:VEVENT");
        line("UID:" + id + "@morgendagensmaaltid.dk");
        line("DTSTAMP:" + stamp);
        line("SUMMARY:" + escape(title));
        line("CLASS:PRIVATE");
        if (location != null && !location.isBlank()) line("LOCATION:" + escape(location));
        if (description != null && !description.isBlank()) line("DESCRIPTION:" + escape(description));
        if (!busy) line("TRANSP:TRANSPARENT");
    }

    private void line(String value) {
        int bytesOnLine = 0;
        for (int index = 0; index < value.length();) {
            int character = value.codePointAt(index);
            int byteCount = utf8Width(character);
            if (bytesOnLine + byteCount > 75) {
                output.append("\r\n ");
                bytesOnLine = 1;
            }
            output.appendCodePoint(character);
            bytesOnLine += byteCount;
            index += Character.charCount(character);
        }
        output.append("\r\n");
    }

    private static int utf8Width(int character) {
        if (character <= 0x7f) return 1;
        if (character <= 0x7ff) return 2;
        return Character.isBmpCodePoint(character) ? 3 : 4;
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\")
                .replace("\r\n", "\\n").replace("\r", "\\n").replace("\n", "\\n")
                .replace(";", "\\;").replace(",", "\\,");
    }
}

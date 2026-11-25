package app.services.calendar;

import app.entities.CalendarFeed;
import app.entities.CleaningAppointment;
import app.entities.Request;
import app.entities.WorkLog;
import app.entities.YouthIslandBooking;
import app.services.entityServices.CleaningAppointmentService;
import app.services.entityServices.RequestService;
import app.services.entityServices.WorkLogService;
import app.services.entityServices.YouthIslandBookingService;
import jakarta.persistence.EntityManagerFactory;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Collection;

public class CalendarFeedService {
    private static final ZoneId COPENHAGEN = ZoneId.of("Europe/Copenhagen");

    private static final int CATERING_REQUEST = 1;
    private static final int CLEANING_REQUEST = 2;
    private static final int ACCEPTED = 2;

    private final RequestService requests;
    private final CleaningAppointmentService cleaningAppointments;
    private final YouthIslandBookingService youthIslandBookings;
    private final WorkLogService workLogs;

    public CalendarFeedService(EntityManagerFactory emf) {
        requests = new RequestService(emf);
        cleaningAppointments = new CleaningAppointmentService(emf);
        youthIslandBookings = new YouthIslandBookingService(emf);
        workLogs = new WorkLogService(emf);
    }

    public String render(CalendarFeed feed, Long ownerId) {
        ICalendarWriter calendar = new ICalendarWriter(feed.title());
        switch (feed) {
            case CATERING -> requests.getAll().stream()
                    .filter(request -> request.getType() == CATERING_REQUEST)
                    .forEach(request -> addRequest(calendar, request));
            case ADMIN -> {
                requests.getAll().stream().filter(request -> request.getStatus() == ACCEPTED)
                        .forEach(request -> addRequest(calendar, request));
                youthIslandBookings.getAll().forEach(booking -> addBooking(calendar, booking));
            }
            case CLEANING -> addCleaningAppointments(calendar, cleaningAppointments.getAll());
            case MY_CLEANING -> addCleaningAppointments(calendar, cleaningAppointments.getByCleaningStaffId(ownerId));
            case SHIFTS -> {
                for (WorkLog shift : workLogs.getByUserId(ownerId)) {
                    calendar.timedEvent("shift-" + shift.getId(), "Work shift",
                            instant(shift.getStartTime()), instant(shift.getEndTime()), null, true);
                }
            }
        }
        return calendar.finish();
    }

    private static void addRequest(ICalendarWriter calendar, Request request) {
        String type = switch (request.getType()) {
            case CATERING_REQUEST -> "Catering request";
            case CLEANING_REQUEST -> "Cleaning request";
            default -> "Request";
        };
        String status = switch (request.getStatus()) {
            case 1 -> "Pending";
            case ACCEPTED -> "Accepted";
            case 6 -> "History";
            case 99 -> "Dismissed";
            default -> "Status " + request.getStatus();
        };
        String title = type + " #" + request.getId() + " · " + status;
        calendar.timedEvent("request-" + request.getId(), title,
                instant(request.getStartDate()), instant(request.getEndDate()), request.getLocation(),
                request.getStatus() == ACCEPTED);
    }

    private static void addBooking(ICalendarWriter calendar, YouthIslandBooking booking) {
        String id = "youth-island-" + booking.getId();
        String title = booking.getCustomerName() == null || booking.getCustomerName().isBlank()
                ? "Ungdomsøen booking" : "Ungdomsøen · " + booking.getCustomerName();
        if (booking.getStartDateTime() == null) {
            calendar.allDayEvent(id, title, booking.getEventDate(), booking.getLocation());
        } else {
            calendar.timedEvent(id, title, instant(booking.getStartDateTime()),
                    instant(booking.getEndDateTime()), booking.getLocation(), true);
        }
    }

    private static void addCleaningAppointments(ICalendarWriter calendar, Collection<CleaningAppointment> appointments) {
        for (CleaningAppointment appointment : appointments) {
            if (appointment.getCancellationTime() != null || appointment.getAppointmentTime() == null) continue;

            Instant start = instant(appointment.getAppointmentTime());
            Instant end = start.plus(appointment.getDurationMinutes(), ChronoUnit.MINUTES);
            String title = appointment.isVacation() ? "Cleaning vacation" : "Cleaning visit";
            if (appointment.getProject() != null && appointment.getProject().getName() != null
                    && !appointment.getProject().getName().isBlank()) {
                title += " · " + appointment.getProject().getName();
            }
            calendar.timedEvent("cleaning-" + appointment.getId(), title, start, end, null, !appointment.isVacation());
        }
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.atZone(COPENHAGEN).toInstant();
    }
}

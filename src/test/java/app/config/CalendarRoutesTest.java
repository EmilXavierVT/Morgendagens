package app.config;

import app.entities.CleaningAppointment;
import app.entities.Request;
import app.entities.Role;
import app.entities.Tenant;
import app.entities.User;
import app.entities.WorkLog;
import app.entities.YouthIslandBooking;
import app.services.routeSecurity.routes.Routes;
import io.javalin.Javalin;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mindrot.jbcrypt.BCrypt;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class CalendarRoutesTest {
    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15-alpine");

    private static final LocalDateTime START = LocalDateTime.of(2026, 7, 18, 10, 0);
    private static final String LOCATION = "Bøgesal, øst; etage 1\n" + "æø😀".repeat(20);
    private static EntityManagerFactory emf;
    private static Javalin app;
    private static User worker;
    private static Request pending;
    private static Request accepted;
    private static Request dismissed;
    private static Request cleaningRequest;
    private static CleaningAppointment assigned;
    private static CleaningAppointment unassigned;
    private static CleaningAppointment cancelled;
    private static WorkLog ownShift;
    private static WorkLog otherShift;
    private static YouthIslandBooking booking;
    private static String adminToken;
    private static String workerToken;
    private static String managerToken;

    @BeforeAll
    static void start() {
        System.setProperty("ISSUER", "calendar-test");
        System.setProperty("TOKEN_EXPIRE_TIME", "3600000");
        System.setProperty("SECRET_KEY", "calendar-test-secret-key-at-least-32-bytes");

        Properties properties = HibernateBaseProperties.createBase();
        properties.put("hibernate.connection.url", postgres.getJdbcUrl());
        properties.put("hibernate.connection.username", postgres.getUsername());
        properties.put("hibernate.connection.password", postgres.getPassword());
        properties.put("hibernate.hbm2ddl.auto", "create-drop");
        properties.put("hibernate.show_sql", "false");
        emf = HibernateEmfBuilder.build(properties);
        emf.runInTransaction(CalendarRoutesTest::seed);

        Routes routes = new Routes(emf);
        app = new ApplicationConfig(emf).security().apiExceptions().exceptions()
                .route(routes.getRouteResource("auth")).route(routes.getRoutes()).start(0);
        adminToken = login("admin");
        workerToken = login("worker");
        managerToken = login("manager");
    }

    @AfterAll
    static void stop() {
        if (app != null) app.stop();
        if (emf != null) emf.close();
        for (String key : List.of("ISSUER", "TOKEN_EXPIRE_TIME", "SECRET_KEY")) System.clearProperty(key);
    }

    @Test
    void feedsExposeTheRightEventsAndRefreshWithBookingEdits() {
        String cateringLink = link(adminToken, "catering");
        request().head(cateringLink).then().statusCode(200).contentType("text/calendar; charset=utf-8");
        String catering = calendar(cateringLink);
        assertContains(catering, "request", pending.getId());
        assertContains(catering, "request", accepted.getId());
        assertContains(catering, "request", dismissed.getId());
        assertOmits(catering, "request", cleaningRequest.getId());
        assertTrue(catering.contains("DTSTART:20260718T080000Z\r\n"));
        assertTrue(catering.lines().allMatch(line -> line.getBytes(StandardCharsets.UTF_8).length <= 75));
        assertTrue(catering.replace("\r\n ", "").contains("LOCATION:" + LOCATION
                .replace(",", "\\,").replace(";", "\\;").replace("\n", "\\n")));

        String admin = calendar(link(adminToken, "admin"));
        assertContains(admin, "request", accepted.getId());
        assertContains(admin, "request", cleaningRequest.getId());
        assertOmits(admin, "request", pending.getId());
        assertContains(admin, "youth-island", booking.getId());
        assertTrue(admin.contains("DTSTART;VALUE=DATE:20260718\r\n"));

        String cleaning = calendar(link(managerToken, "cleaning"));
        assertContains(cleaning, "cleaning", assigned.getId());
        assertContains(cleaning, "cleaning", unassigned.getId());
        assertOmits(cleaning, "cleaning", cancelled.getId());
        String personalCleaning = calendar(link(workerToken, "my-cleaning"));
        assertContains(personalCleaning, "cleaning", assigned.getId());
        assertOmits(personalCleaning, "cleaning", unassigned.getId());

        String shifts = calendar(link(workerToken, "shifts"));
        assertContains(shifts, "shift", ownShift.getId());
        assertOmits(shifts, "shift", otherShift.getId());

        emf.runInTransaction(em -> em.find(Request.class, pending.getId()).setStartDate(START.plusDays(1)));
        String refreshed = calendar(cateringLink);
        assertContains(refreshed, "request", pending.getId());
        assertTrue(refreshed.contains("DTSTART:20260719T080000Z\r\n"));
    }

    @Test
    void linksRequireAccessAndCanBeRevokedWithoutAffectingOtherFeeds() {
        request().post("/calendar-subscriptions/admin").then().statusCode(401);
        request().auth().oauth2(workerToken).post("/calendar-subscriptions/admin").then().statusCode(403);
        request().auth().oauth2(workerToken).post("/calendar-subscriptions/cleaning").then().statusCode(403);

        revoke(workerToken, "shifts");
        var first = CompletableFuture.supplyAsync(() -> link(workerToken, "shifts"));
        var second = CompletableFuture.supplyAsync(() -> link(workerToken, "shifts"));
        String original = first.join();
        assertEquals(original, second.join());
        String cleaning = link(workerToken, "my-cleaning");
        request().get(original.replace("/calendar.ics", "a/calendar.ics")).then().statusCode(404);

        revoke(workerToken, "shifts");
        request().get(original).then().statusCode(404);
        String replacement = link(workerToken, "shifts");
        assertNotEquals(original, replacement);
        assertContains(calendar(replacement), "shift", ownShift.getId());
        assertContains(calendar(cleaning), "cleaning", assigned.getId());

        try {
            emf.runInTransaction(em -> em.find(User.class, worker.getId()).getRoles()
                    .removeIf(role -> role.getRoleName().equals("EMPLOYEE")));
            request().get(replacement).then().statusCode(404);
            request().auth().oauth2(workerToken).post("/calendar-subscriptions/shifts").then().statusCode(403);
        } finally {
            emf.runInTransaction(em -> em.find(User.class, worker.getId()).addRole(em.find(Role.class, "EMPLOYEE")));
        }
    }

    private static void seed(EntityManager em) {
        Tenant tenant = Tenant.builder().name("Test caterer").build();
        em.persist(tenant);
        for (String name : List.of("ADMIN", "EMPLOYEE", "CLEANING_STAFF", "CLEANING_MANAGER")) {
            em.persist(new Role(name));
        }
        User admin = user(em, tenant, "admin", "ADMIN");
        worker = user(em, tenant, "worker", "EMPLOYEE", "CLEANING_STAFF");
        User other = user(em, tenant, "other", "EMPLOYEE");
        user(em, tenant, "manager", "CLEANING_MANAGER");
        pending = Request.builder().tenant(tenant).type(1).status(1).location(LOCATION).startDate(START).build();
        accepted = Request.builder().tenant(tenant).type(1).status(2).startDate(START).endDate(START.plusHours(1)).build();
        dismissed = Request.builder().tenant(tenant).type(1).status(99).startDate(START).build();
        cleaningRequest = Request.builder().tenant(tenant).type(2).status(2).startDate(START).build();
        assigned = CleaningAppointment.builder().cleaningStaff(worker).appointmentTime(START).durationMinutes(60).build();
        unassigned = CleaningAppointment.builder().appointmentTime(START).durationMinutes(60).build();
        cancelled = CleaningAppointment.builder().appointmentTime(START).durationMinutes(60).cancellationTime(START).build();
        ownShift = WorkLog.builder().user(worker).startTime(START).endTime(START.plusHours(2)).build();
        otherShift = WorkLog.builder().user(other).startTime(START).endTime(START.plusHours(2)).build();
        booking = YouthIslandBooking.builder().orderedBy(admin).customerName("Calendar customer")
                .eventDate(START.toLocalDate()).orderDate(START.toLocalDate()).spectraReservationNumber("CAL-1").build();
        List.of(pending, accepted, dismissed, cleaningRequest, assigned, unassigned, cancelled, ownShift, otherShift, booking)
                .forEach(em::persist);
    }

    private static User user(EntityManager em, Tenant tenant, String name, String... roles) {
        User user = User.builder().email(name + "@example.test").tenant(tenant)
                .password(BCrypt.hashpw("test-password", BCrypt.gensalt(4))).build();
        for (String role : roles) user.addRole(em.find(Role.class, role));
        em.persist(user);
        return user;
    }

    private static RequestSpecification request() {
        return given().baseUri("http://localhost").port(app.port()).basePath("/api");
    }

    private static String login(String name) {
        return request().contentType(ContentType.JSON)
                .body(Map.of("email", name + "@example.test", "password", "test-password"))
                .post("/auth/login").then().statusCode(200).extract().path("token");
    }

    private static String link(String token, String feed) {
        return request().auth().oauth2(token).post("/calendar-subscriptions/" + feed)
                .then().statusCode(200).extract().path("path");
    }

    private static void revoke(String token, String feed) {
        request().auth().oauth2(token).delete("/calendar-subscriptions/" + feed).then().statusCode(204);
    }

    private static String calendar(String link) {
        return request().get(link).then().statusCode(200).contentType("text/calendar; charset=utf-8")
                .header("Cache-Control", "private, no-store").extract().asString();
    }

    private static void assertContains(String calendar, String type, Long id) {
        assertTrue(calendar.contains("UID:" + type + "-" + id + "@morgendagensmaaltid.dk\r\n"));
    }

    private static void assertOmits(String calendar, String type, Long id) {
        assertFalse(calendar.contains("UID:" + type + "-" + id + "@morgendagensmaaltid.dk\r\n"));
    }
}

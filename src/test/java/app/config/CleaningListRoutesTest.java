package app.config;

import app.dto.CleaningListDTO;
import app.dto.CleaningVisitChecklistDTO;
import app.dto.UserDTO;
import app.entities.*;
import app.services.cleaning.CleaningListDocumentImport;
import app.services.cleaning.CleaningListService;
import app.services.routeSecurity.routes.Routes;
import io.javalin.Javalin;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.*;
import org.mindrot.jbcrypt.BCrypt;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDateTime;
import java.nio.file.Path;
import java.util.*;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class CleaningListRoutesTest {
    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15-alpine");
    private static EntityManagerFactory emf;
    private static Javalin app;
    private static String adminToken;
    private static String managerToken;
    private static String staffToken;
    private static String clientToken;
    private static String otherClientToken;
    private static String ordinaryToken;
    private static Long clientId;
    private static Long otherClientId;
    private static Long seedVisitId;

    @BeforeAll
    static void start() {
        System.setProperty("CLEANING_LIST_TEMPLATES_FILE", Path.of("src/test/resources/cleaning/document-list-fixtures.json").toAbsolutePath().toString());
        System.setProperty("ISSUER", "cleaning-list-test");
        System.setProperty("TOKEN_EXPIRE_TIME", "3600000");
        System.setProperty("SECRET_KEY", "cleaning-list-test-secret-at-least-32-bytes");
        Properties properties = HibernateBaseProperties.createBase();
        properties.put("hibernate.connection.url", postgres.getJdbcUrl());
        properties.put("hibernate.connection.username", postgres.getUsername());
        properties.put("hibernate.connection.password", postgres.getPassword());
        properties.put("hibernate.hbm2ddl.auto", "create-drop");
        properties.put("hibernate.show_sql", "false");
        emf = HibernateEmfBuilder.build(properties);
        emf.runInTransaction(CleaningListRoutesTest::seed);
        Routes routes = new Routes(emf);
        app = new ApplicationConfig(emf).security().apiExceptions().exceptions()
                .route(routes.getRouteResource("auth")).route(routes.getRoutes()).start(0);
        adminToken = login("admin");
        managerToken = login("manager");
        staffToken = login("staff");
        clientToken = login("client");
        otherClientToken = login("other-client");
        ordinaryToken = login("ordinary");
    }

    @BeforeEach
    void clearLists() {
        emf.runInTransaction(em -> {
            em.createQuery("DELETE FROM CleaningVisitTask").executeUpdate();
            em.createQuery("DELETE FROM CleaningVisitChecklist").executeUpdate();
            em.createQuery("DELETE FROM CleaningAssignmentTask t WHERE t.appointment.id <> :id").setParameter("id", seedVisitId).executeUpdate();
            em.createQuery("DELETE FROM CleaningAppointment a WHERE a.id <> :id").setParameter("id", seedVisitId).executeUpdate();
            em.createNativeQuery("DELETE FROM cleaning_list_items").executeUpdate();
            em.createQuery("DELETE FROM CleaningList").executeUpdate();
        });
    }

    @AfterAll
    static void stop() {
        if (app != null) app.stop();
        if (emf != null) emf.close();
        for (String key : List.of("ISSUER", "TOKEN_EXPIRE_TIME", "SECRET_KEY", "CLEANING_LIST_TEMPLATES_FILE")) System.clearProperty(key);
    }

    @Test
    void managerSavesOrderedCustomerListsAndStaleEditsCannotOverwriteThem() {
        CleaningListDTO payload = payload("Alice's list");
        CleaningListDTO saved = put(managerToken, "economic/10", payload).then().statusCode(200)
                .body("sections[0].title", equalTo("Kitchen"))
                .body("sections[0].tasks", contains("Wipe surfaces", "Vacuum"))
                .body("sections[1].title", equalTo("Bathroom"))
                .extract().as(CleaningListDTO.class);
        assertNotNull(saved.id());
        assertNotNull(saved.version());
        request().auth().oauth2(adminToken).get("/cleaning-list/economic/10").then().statusCode(200)
                .body("title", equalTo("Alice's list"));
        request().auth().oauth2(managerToken).get("/cleaning-list/economic/11").then().statusCode(200)
                .body("id", nullValue()).body("sections", empty());
        put(managerToken, "economic/10", payload).then().statusCode(409);
        var edited = new CleaningListDTO(saved.id(), saved.version(), "Updated list", "Soft sponge only", saved.sections());
        CleaningListDTO updated = put(adminToken, "economic/10", edited).then().statusCode(200).extract().as(CleaningListDTO.class);
        assertTrue(updated.version() > saved.version());
        put(managerToken, "economic/10", edited).then().statusCode(409);
        request().auth().oauth2(managerToken).get("/cleaning-list/customers").then().statusCode(200)
                .body("find { it.key == 'economic:10' }.hasList", is(true))
                .body("find { it.key == 'economic:11' }.hasList", is(false));
        put(managerToken, "client/" + clientId, payload("Account list")).then().statusCode(200);
        request().auth().oauth2(clientToken).get("/cleaning-list/client/" + clientId).then().statusCode(200)
                .body("title", equalTo("Account list"));
    }

    @Test
    void staffAndClientsOnlyReadListsForTheirOwnAssignments() {
        put(managerToken, "economic/10", payload("Assigned customer")).then().statusCode(200);
        put(managerToken, "economic/11", payload("Other customer")).then().statusCode(200);
        for (String token : List.of(staffToken, clientToken)) {
            request().auth().oauth2(token).get("/cleaning-list/economic/10").then().statusCode(200)
                    .body("title", equalTo("Assigned customer"));
            request().auth().oauth2(token).get("/cleaning-list/economic/11").then().statusCode(403);
            put(token, "economic/10", payload("Unauthorized edit")).then().statusCode(403);
            request().auth().oauth2(token).get("/cleaning-list/templates").then().statusCode(403);
            request().auth().oauth2(token).get("/cleaning-list/customers").then().statusCode(200)
                    .body("key", containsInAnyOrder("economic:10", "client:" + clientId));
        }
        request().auth().oauth2(otherClientToken).get("/cleaning-list/economic/10").then().statusCode(403);
        request().auth().oauth2(clientToken).get("/cleaning-list/client/" + otherClientId).then().statusCode(403);
        request().auth().oauth2(staffToken).get("/cleaning-list/client/" + otherClientId).then().statusCode(403);
    }

    @Test
    void importsFourSeparateDocumentListsOnceAndPreservesCustomerEdits() {
        assertEquals(4, CleaningListDocumentImport.importMatchingLists(emf));
        assertEquals(0, CleaningListDocumentImport.importMatchingLists(emf));
        CleaningListService service = new CleaningListService(emf);
        UserDTO manager = new UserDTO("manager@example.test", Set.of("CLEANING_MANAGER"));
        var templates = service.getTemplates(manager);
        assertEquals(List.of("Alice", "Ben", "Clara", "David"), templates.stream().map(CleaningListDTO.Template::customerName).toList());
        assertEquals(List.of(3, 3, 3, 3), templates.stream().map(template -> template.sections().stream().mapToInt(section -> section.tasks().size()).sum()).toList());
        for (int index = 0; index < templates.size(); index++) {
            var saved = service.get("economic", 10 + index, manager);
            assertEquals(templates.get(index).sections(), saved.sections());
            assertEquals(templates.get(index).notes(), saved.notes());
        }
        assertEquals("Use a soft cloth.", service.get("economic", 12, manager).notes());
        var alice = service.get("economic", 10, manager);
        service.save("economic", 10, new CleaningListDTO(alice.id(), alice.version(), "Customer's updated list", "Changed care notes", alice.sections()), manager);
        assertEquals(0, CleaningListDocumentImport.importMatchingLists(emf));
        assertEquals("Customer's updated list", service.get("economic", 10, manager).title());
    }

    @Test
    void privateDocumentImportIsOptionalAndAnInvalidConfiguredFileIsReported() {
        String original = System.getProperty("CLEANING_LIST_TEMPLATES_FILE");
        CleaningListService service = new CleaningListService(emf);
        UserDTO manager = new UserDTO("manager@example.test", Set.of("CLEANING_MANAGER"));
        try {
            System.clearProperty("CLEANING_LIST_TEMPLATES_FILE");
            assertTrue(service.getTemplates(manager).isEmpty());
            assertEquals(0, CleaningListDocumentImport.importMatchingLists(emf));
            System.setProperty("CLEANING_LIST_TEMPLATES_FILE", "target/no-such-private-document.json");
            assertThrows(IllegalStateException.class, () -> service.getTemplates(manager));
        } finally {
            System.setProperty("CLEANING_LIST_TEMPLATES_FILE", original);
        }
    }

    @Test
    void importSkipsAmbiguousNamesAndDoesNotGuessFromSubstrings() {
        emf.runInTransaction(em -> {
            em.persist(EconomicCustomer.builder().customerNumber(20).name("Alice Another").customerGroupNumber(5).build());
            em.find(EconomicCustomer.class, economicId(em, 13)).setName("Davidson Example");
        });
        try {
            assertEquals(2, CleaningListDocumentImport.importMatchingLists(emf));
            request().auth().oauth2(managerToken).get("/cleaning-list/economic/10").then().statusCode(200).body("id", nullValue());
            request().auth().oauth2(managerToken).get("/cleaning-list/economic/20").then().statusCode(200).body("id", nullValue());
            request().auth().oauth2(managerToken).get("/cleaning-list/economic/13").then().statusCode(200).body("id", nullValue());
        } finally {
            emf.runInTransaction(em -> {
                em.remove(em.find(EconomicCustomer.class, economicId(em, 20)));
                em.find(EconomicCustomer.class, economicId(em, 13)).setName("David Example");
            });
        }
    }

    @Test
    void rejectsInvalidOwnersAndInvalidContentWithoutCreatingLists() {
        put(managerToken, "economic/99", payload("Not a cleaning customer")).then().statusCode(404);
        put(managerToken, "economic/99999", payload("Missing customer")).then().statusCode(404);
        put(managerToken, "client/99999", payload("Missing account")).then().statusCode(404);
        put(managerToken, "economic/-1", payload("Invalid customer")).then().statusCode(400);
        put(managerToken, "unknown/10", payload("Invalid type")).then().statusCode(400);
        put(managerToken, "economic/10", new CleaningListDTO(null, null, " ", "", List.of())).then().statusCode(400);
        put(managerToken, "economic/10", new CleaningListDTO(null, null, "List", "", List.of(new CleaningListDTO.Section("Room", List.of(" "))))).then().statusCode(400);
        put(managerToken, "economic/10", new CleaningListDTO(null, null, "List", "", List.of(new CleaningListDTO.Section("Room", List.of("x".repeat(2001)))))).then().statusCode(400);
        request().auth().oauth2(managerToken).get("/cleaning-list/economic/10").then().statusCode(200).body("id", nullValue());
        request().auth().oauth2(managerToken).get("/cleaning-list/customers").then().statusCode(200)
                .body("key", not(hasItem("economic:99")));
    }

    @Test
    void unauthenticatedAndOrdinaryUsersCannotAccessCleaningData() {
        for (String path : List.of("customers", "templates", "economic/10")) {
            request().get("/cleaning-list/" + path).then().statusCode(401);
            request().auth().oauth2(ordinaryToken).get("/cleaning-list/" + path).then().statusCode(403);
        }
    }

    @Test
    void staffCreatesTodaysAssignmentAndCompletesItsCustomerListWithSeparateProgressPerVisit() {
        CleaningListDocumentImport.importMatchingLists(emf);
        long firstVisit = createStaffVisit(11);
        String firstPath = "/cleaning-list/economic/11/visits/" + firstVisit;
        request().auth().oauth2(staffToken).get("/cleaning-list/economic/11/visits").then().statusCode(200)
                .body("id", hasItem((int) firstVisit));
        CleaningVisitChecklistDTO first = request().auth().oauth2(staffToken).post(firstPath + "/start")
                .then().statusCode(200).extract().as(CleaningVisitChecklistDTO.class);
        assertEquals(3, first.sections().stream().mapToInt(section -> section.tasks().size()).sum());
        assertTrue(first.canComplete());
        long taskId = first.sections().get(0).tasks().get(0).id();
        complete(staffToken, firstPath, taskId, true).then().statusCode(200).body("completed", is(true));
        request().auth().oauth2(staffToken).get(firstPath).then().statusCode(200)
                .body("sections[0].tasks[0].completed", is(true));
        request().auth().oauth2(managerToken).get(firstPath).then().statusCode(200)
                .body("sections[0].tasks[0].completed", is(true));
        request().auth().oauth2(staffToken).post(firstPath + "/start").then().statusCode(200)
                .body("id", equalTo(first.id().intValue())).body("sections[0].tasks[0].completed", is(true));
        long secondVisit = createStaffVisit(11);
        String secondPath = "/cleaning-list/economic/11/visits/" + secondVisit;
        request().auth().oauth2(staffToken).post(secondPath + "/start").then().statusCode(200)
                .body("sections[0].tasks[0].completed", is(false));
        complete(staffToken, secondPath, taskId, true).then().statusCode(404);
        complete(staffToken, firstPath, taskId, false).then().statusCode(200).body("completed", is(false));
        // Updating separate tasks must not replace or clear one another's checkmarks.
        long anotherTask = first.sections().get(0).tasks().get(1).id();
        var one = java.util.concurrent.CompletableFuture.runAsync(() -> complete(staffToken, firstPath, taskId, true).then().statusCode(200));
        var two = java.util.concurrent.CompletableFuture.runAsync(() -> complete(staffToken, firstPath, anotherTask, true).then().statusCode(200));
        one.join();
        two.join();
        request().auth().oauth2(staffToken).get(firstPath).then().statusCode(200)
                .body("sections[0].tasks[0].completed", is(true)).body("sections[0].tasks[1].completed", is(true));
        request().auth().oauth2(managerToken).delete("/cleaning-appointment/" + secondVisit).then().statusCode(204);
        request().auth().oauth2(managerToken).get(secondPath).then().statusCode(404);
    }

    @Test
    void taskPermissionsAreRestrictedToTheAssignedStaffOrManagersAndInactiveVisitsCannotBeCompleted() {
        CleaningListDocumentImport.importMatchingLists(emf);
        long visitId;
        try (EntityManager em = emf.createEntityManager()) {
            visitId = em.createQuery("SELECT a.id FROM CleaningAppointment a WHERE a.cleaningClient.id = :client ORDER BY a.id", Long.class)
                    .setParameter("client", clientId).getResultList().get(0);
        }
        String path = "/cleaning-list/economic/10/visits/" + visitId;
        CleaningVisitChecklistDTO checklist = request().auth().oauth2(staffToken).post(path + "/start")
                .then().statusCode(200).extract().as(CleaningVisitChecklistDTO.class);
        long taskId = checklist.sections().get(0).tasks().get(0).id();
        request().auth().oauth2(clientToken).get(path).then().statusCode(200).body("canComplete", is(false));
        complete(clientToken, path, taskId, true).then().statusCode(403);
        request().auth().oauth2(clientToken).post(path + "/start").then().statusCode(403);
        long newCustomerVisit = createStaffVisit(10);
        String newCustomerPath = "/cleaning-list/economic/10/visits/" + newCustomerVisit;
        request().auth().oauth2(staffToken).post(newCustomerPath + "/start").then().statusCode(200);
        request().auth().oauth2(clientToken).get(newCustomerPath).then().statusCode(200).body("canComplete", is(false));
        complete(clientToken, newCustomerPath, taskId, true).then().statusCode(403);
        request().auth().oauth2(managerToken).get("/cleaning-list/economic/11/visits/" + visitId).then().statusCode(404);
        request().auth().oauth2(staffToken).contentType(ContentType.JSON).body("{}")
                .patch(path + "/tasks/" + taskId).then().statusCode(400);
        // Reassigning a visit revokes the old cleaner's access even if they have other work for the customer.
        Long originalStaff;
        try (EntityManager em = emf.createEntityManager()) { originalStaff = em.find(CleaningAppointment.class, visitId).getCleaningStaff().getId(); }
        emf.runInTransaction(em -> em.find(CleaningAppointment.class, visitId).setCleaningStaff(null));
        try {
            complete(staffToken, path, taskId, true).then().statusCode(403);
            complete(managerToken, path, taskId, true).then().statusCode(200);
            emf.runInTransaction(em -> em.find(CleaningAppointment.class, visitId).setVacation(true));
            complete(managerToken, path, taskId, false).then().statusCode(403);
        } finally {
            emf.runInTransaction(em -> {
                CleaningAppointment visit = em.find(CleaningAppointment.class, visitId);
                visit.setCleaningStaff(em.find(User.class, originalStaff));
                visit.setVacation(false);
            });
        }
    }

    @Test
    void editingTheCustomerListKeepsStartedVisitTasksAndProgressIntact() {
        CleaningListDocumentImport.importMatchingLists(emf);
        long oldVisit = createStaffVisit(12);
        String oldPath = "/cleaning-list/economic/12/visits/" + oldVisit;
        CleaningVisitChecklistDTO old = request().auth().oauth2(staffToken).post(oldPath + "/start")
                .then().statusCode(200).extract().as(CleaningVisitChecklistDTO.class);
        long taskId = old.sections().get(0).tasks().get(0).id();
        complete(staffToken, oldPath, taskId, true).then().statusCode(200);
        CleaningListDTO template = request().auth().oauth2(managerToken).get("/cleaning-list/economic/12")
                .then().statusCode(200).extract().as(CleaningListDTO.class);
        put(managerToken, "economic/12", new CleaningListDTO(template.id(), template.version(), "New tasks", "New care notes", payload("New tasks").sections()))
                .then().statusCode(200);
        request().auth().oauth2(staffToken).get(oldPath).then().statusCode(200)
                .body("notes", equalTo("Use a soft cloth.")).body("sections[0].tasks[0].completed", is(true))
                .body("sections[0].tasks[0].text", equalTo(old.sections().get(0).tasks().get(0).text()));
        long newVisit = createStaffVisit(12);
        request().auth().oauth2(staffToken).post("/cleaning-list/economic/12/visits/" + newVisit + "/start").then().statusCode(200)
                .body("title", equalTo("New tasks")).body("notes", equalTo("New care notes"))
                .body("sections[0].tasks[0].completed", is(false));
    }

    private long createStaffVisit(int customerNumber) {
        return request().auth().oauth2(staffToken).contentType(ContentType.JSON)
                .body(Map.of("economicCustomerNumber", customerNumber, "appointmentTime", java.time.LocalDate.now() + "T10:00:00", "durationMinutes", 120))
                .post("/cleaning-appointment/").then().statusCode(201).extract().jsonPath().getLong("id");
    }

    private io.restassured.response.Response complete(String token, String visitPath, long taskId, boolean completed) {
        return request().auth().oauth2(token).contentType(ContentType.JSON).body(Map.of("completed", completed))
                .patch(visitPath + "/tasks/" + taskId);
    }

    private static CleaningListDTO payload(String title) {
        return new CleaningListDTO(null, null, title, "Only use universal spray", List.of(
                new CleaningListDTO.Section("Kitchen", List.of("Wipe surfaces", "Vacuum")),
                new CleaningListDTO.Section("Bathroom", List.of("Use a soft sponge"))));
    }

    private static io.restassured.response.Response put(String token, String owner, CleaningListDTO payload) {
        return request().auth().oauth2(token).contentType(ContentType.JSON).body(payload).put("/cleaning-list/" + owner);
    }

    private static RequestSpecification request() {
        return given().baseUri("http://localhost").port(app.port()).basePath("/api");
    }

    private static String login(String name) {
        return request().contentType(ContentType.JSON).body(Map.of("email", name + "@example.test", "password", "test-password"))
                .post("/auth/login").then().statusCode(200).extract().path("token");
    }

    private static Long economicId(EntityManager em, int number) {
        return em.createQuery("SELECT c.id FROM EconomicCustomer c WHERE c.customerNumber = :number", Long.class).setParameter("number", number).getSingleResult();
    }

    private static void seed(EntityManager em) {
        Tenant tenant = Tenant.builder().name("Cleaning list tests").build();
        em.persist(tenant);
        for (String role : List.of("ADMIN", "USER", "CLEANING_MANAGER", "CLEANING_STAFF", "CLEANING_CLIENT")) em.persist(new Role(role));
        user(em, tenant, "admin", "ADMIN");
        user(em, tenant, "manager", "CLEANING_MANAGER");
        User staff = user(em, tenant, "staff", "CLEANING_STAFF");
        user(em, tenant, "ordinary", "USER");
        User client = user(em, tenant, "client", "CLEANING_CLIENT");
        clientId = client.getId();
        otherClientId = user(em, tenant, "other-client", "CLEANING_CLIENT").getId();
        for (int index = 0; index < 4; index++) {
            EconomicCustomer customer = EconomicCustomer.builder().customerNumber(10 + index)
                    .name(List.of("Alice", "Ben", "Clara", "David").get(index) + " Example").customerGroupNumber(5).build();
            em.persist(customer);
            if (index == 0) {
                CleaningProject project = CleaningProject.builder().name("Alice project").economicCustomer(customer).active(true).build();
                em.persist(project);
                CleaningAppointment visit = CleaningAppointment.builder().project(project).cleaningClient(client).cleaningStaff(staff)
                        .appointmentTime(LocalDateTime.of(2026, 12, 2, 10, 0)).durationMinutes(120).build();
                em.persist(visit);
                seedVisitId = visit.getId();
            }
        }
        em.persist(EconomicCustomer.builder().customerNumber(99).name("Catering customer").customerGroupNumber(1).build());
    }

    private static User user(EntityManager em, Tenant tenant, String name, String role) {
        User user = User.builder().email(name + "@example.test").firstName(name).tenant(tenant)
                .password(BCrypt.hashpw("test-password", BCrypt.gensalt(4))).build();
        user.addRole(em.find(Role.class, role));
        em.persist(user);
        return user;
    }
}

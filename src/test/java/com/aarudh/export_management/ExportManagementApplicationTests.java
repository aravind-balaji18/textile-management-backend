package com.aarudh.export_management;

import com.aarudh.export_management.dto.Access.*;
import com.aarudh.export_management.repository.AppUserRepository;
import com.aarudh.export_management.service.AccessService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.ObjectMapper;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static com.aarudh.export_management.dto.Access.Permission.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:access;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.jpa.show-sql=false",
        "STARTUP_ADMIN_USERNAME=owner", "server.address=127.0.0.1"
})
class ExportManagementApplicationTests {
    private static final String PASSWORD = UUID.randomUUID().toString();
    private final ObjectMapper mapper = new ObjectMapper();
    @LocalServerPort private int port;

    @DynamicPropertySource
    static void credentials(DynamicPropertyRegistry registry) {
        registry.add("STARTUP_ADMIN_PASSWORD", () -> PASSWORD);
    }

    @Test
    void bootstrapDoesNotRecreateAccountsOrResetPasswords(@Autowired AccessService service,
            @Autowired AppUserRepository users, @Autowired PasswordEncoder encoder) {
        service.bootstrap(null, null);
        service.bootstrap("another", UUID.randomUUID().toString());
        assertFalse(users.existsById("another"));
        var hash = users.findById("owner").orElseThrow().getPasswordHash();
        assertNotEquals(PASSWORD, hash);
        assertTrue(encoder.matches(PASSWORD, hash));
    }

    @Test
    void authenticationAndLogoutProtectTheEntireApi() throws Exception {
        try (var client = new Client()) {
            client.get("po", 401);
            client.get("workflow/templates", 401);
            client.post("auth/login", "username=owner&password=" + PASSWORD, 403);
            client.csrf = client.get("auth/csrf", 200);
            client.post("auth/login", "username=owner&password=invalid", 401);
            client.login("owner");
            client.get("workflow", 200);
            String token = client.csrf;
            client.csrf = null;
            client.post("admin/roles", new SaveRole("Test", Set.of(), null), 403);
            client.csrf = token;
            client.post("workflow/preview", "{}", 400);
            client.post("auth/logout", "", 204);
            client.get("admin/access", 401);
        }
    }

    @Test
    void passwordResetRevokesSessionsAndStaleChangesAreRejected() throws Exception {
        try (var admin = new Client(); var account = new Client()) {
            admin.login("owner");
            admin.post("admin/roles", new SaveRole("ADMIN", Set.of(), 0L), 400);
            admin.post("admin/users", new SaveAccount("testuser", Set.of("ADMIN"), true, "short", null), 400);
            admin.post("admin/users", new SaveAccount("testuser", Set.of("ADMIN"), true, PASSWORD, null), 204);
            account.login("testuser");
            var reset = new SaveAccount("testuser", Set.of("ADMIN"), true, UUID.randomUUID().toString(), 0L);
            admin.post("admin/users", reset, 204);
            admin.post("admin/users", reset, 409);
            account.get("auth/session", 401);
            account.csrf = account.get("auth/csrf", 200);
            account.post("auth/login", "username=testuser&password=" + PASSWORD, 401);
            admin.post("admin/users", new SaveAccount("testuser", Set.of("STAFF"), true, null, 1L), 204);
        }
    }

    @Test
    void customerGrantsCombineAcrossRolesButNeverGrantAdministration() throws Exception {
        try (var admin = new Client(); var worker = new Client()) {
            admin.login("owner");
            admin.post("admin/roles", new SaveRole("Managers", Set.of(CONFIGURE_WORKFLOW), null), 400);
            admin.post("admin/roles", new SaveRole("Managers", Set.of(MANAGE_USERS), null), 400);
            admin.post("admin/roles", new SaveRole("Add", Set.of(CREATE_CUSTOMER), null), 204);
            admin.post("admin/roles", new SaveRole("Modify", Set.of(EDIT_CUSTOMER), null), 204);
            admin.post("admin/users", new SaveAccount("worker", Set.of("STAFF"), true, PASSWORD, null), 204);
            var customer = "{\"name\":\"Customer\",\"phone\":\"12345\"}";
            worker.login("worker");
            worker.get("customers", 200);
            var templates = mapper.readTree(worker.get("workflow/templates", 200));
            assertEquals(2, templates.get(0).size());
            assertTrue(templates.get(0).has("type") && templates.get(0).has("name"));
            worker.get("workflow/departments", 403);
            worker.get("workflow/active-orders?type=DOMESTIC", 403);
            var departments = mapper.readTree(admin.get("workflow/departments", 200));
            assertTrue(departments.isArray());
            var savedDepartments = admin.put("workflow/departments",
                    mapper.writeValueAsString(List.of("Production", "Quality")), 200);
            assertEquals(List.of("Production", "Quality"), mapper.readValue(savedDepartments, List.class));
            var replacedDepartments = admin.put("workflow/departments",
                    mapper.writeValueAsString(List.of("Merchandising")), 200);
            assertEquals(List.of("Merchandising"), mapper.readValue(replacedDepartments, List.class));
            admin.put("workflow/departments", "[\"Production\",\"production\"]", 400);
            var customerId = mapper.readTree(admin.post("customers", customer, 201)).get("id").asString();
            var order = worker.post("po", """
                    {"poNumber":"PO-staff","customerId":"%s","deliveryDate":"2035-05-12","workflowTemplate":"Standard"}
                    """.formatted(customerId), 201);
            var activeOrders = mapper.readTree(admin.get("workflow/active-orders?type=DOMESTIC", 200));
            assertTrue(java.util.stream.StreamSupport.stream(activeOrders.spliterator(), false)
                    .anyMatch(item -> item.get("poNumber").asString().equals("PO-staff")));
            var exportOrders = mapper.readTree(admin.get("workflow/active-orders?type=EXPORT", 200));
            assertTrue(java.util.stream.StreamSupport.stream(exportOrders.spliterator(), false)
                    .noneMatch(item -> item.get("poNumber").asString().equals("PO-staff")));
            worker.get("workflow/" + mapper.readTree(order).get("id").asString(), 200);
            worker.get("workflow", 403);
            worker.post("workflow", "{}", 403);
            worker.post("workflow/preview", "{}", 403);
            worker.get("admin/access", 403);
            worker.post("admin/users", new SaveAccount("worker", Set.of("ADMIN"), true, null, 0L), 403);
            worker.post("customers", customer, 403);
            var directory = admin.get("admin/access", 200);
            assertFalse(directory.contains("password"));
            assertFalse(directory.contains(PASSWORD));
            admin.post("admin/users", new SaveAccount("owner", Set.of("STAFF"), true, null, 0L), 400);
            admin.post("admin/users", new SaveAccount("worker", Set.of("ADD"), true, null, 0L), 204);
            worker.get("po", 401);
            worker.login("worker");
            var id = mapper.readTree(worker.post("customers", "{\"name\":\"New customer\",\"phone\":\"45678\"}", 201))
                    .get("id").asString();
            worker.send("PUT", "customers/" + id, customer, 403);
            admin.post("admin/users", new SaveAccount("worker", Set.of("ADD", "MODIFY"), true, null, 1L), 204);
            worker.get("po", 401);
            assertEquals(Set.of(CREATE_CUSTOMER, EDIT_CUSTOMER), worker.login("worker").permissions());
            worker.send("PUT", "customers/" + id, customer, 200);
            admin.post("admin/roles", new SaveRole("Add", Set.of(), 0L), 204);
            admin.post("admin/roles", new SaveRole("Add", Set.of(CREATE_CUSTOMER), 0L), 409);
            worker.get("po", 401);
            assertEquals(Set.of(EDIT_CUSTOMER), worker.login("worker").permissions());
            worker.post("customers", customer, 403);
            worker.send("PUT", "customers/" + id, customer, 200);
            admin.post("admin/users", new SaveAccount("worker", Set.of("STAFF"), false, null, 2L), 204);
            worker.get("po", 401);
            worker.csrf = worker.get("auth/csrf", 200);
            worker.post("auth/login", "username=worker&password=" + PASSWORD, 401);
        }
    }

    private class Client implements AutoCloseable {
        private final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        private String csrf;

        Session login(String username) throws Exception {
            csrf = get("auth/csrf", 200);
            post("auth/login", "username=" + username + "&password=" + PASSWORD, 204);
            Session session = mapper.readValue(get("auth/session", 200), Session.class);
            csrf = session.csrfToken();
            return session;
        }

        String get(String path, int expected) throws Exception {
            return send("GET", path, "", expected);
        }

        String post(String path, Object input, int expected) throws Exception {
            return send("POST", path, input instanceof String body ? body : mapper.writeValueAsString(input), expected);
        }

        String put(String path, Object input, int expected) throws Exception {
            return send("PUT", path, input instanceof String body ? body : mapper.writeValueAsString(input), expected);
        }

        String send(String method, String path, String body, int expected) throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/windows/" + path));
            if (!method.equals("GET")) {
                if (csrf != null) request.header("X-CSRF-TOKEN", csrf);
                request.header("Content-Type", path.equals("auth/login") ? "application/x-www-form-urlencoded" : "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(body));
            }
            var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(expected, response.statusCode(), method + " " + path);
            return response.body();
        }

        @Override public void close() {
            http.close();
        }
    }

}

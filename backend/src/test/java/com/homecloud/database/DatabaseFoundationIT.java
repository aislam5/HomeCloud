package com.homecloud.database;

import com.homecloud.HomeCloudApplication;
import com.homecloud.activity.ActivityLog;
import com.homecloud.files.StoredFile;
import com.homecloud.folders.Folder;
import com.homecloud.storage.StorageQuota;
import com.homecloud.users.UserAccount;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DatabaseFoundationIT {
    private static final String TEST_ROLE = "homecloud_test";
    private static ConfigurableApplicationContext application;
    private static DataSource dataSource;
    private static MockMvc mvc;
    private static final String TEST_PASSWORD = "a-disposable-password";

    @BeforeAll
    static void migrateAndRestart() throws SQLException {
        String url = requireEnvironment("HOMECLOUD_TEST_DB_URL");
        String password = requireEnvironment("HOMECLOUD_TEST_DB_PASSWORD");
        if (!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/homecloud_test")) {
            throw new IllegalArgumentException(
                    "HOMECLOUD_TEST_DB_URL must name the disposable homecloud_test database on 127.0.0.1");
        }

        requireFreshDatabase(url, password);
        try (ConfigurableApplicationContext initial = start(url, password, WebApplicationType.NONE, Map.of())) {
            assertMigrations(testPool(initial, url));
        }
        application = start(url, password, WebApplicationType.SERVLET, Map.of());
        dataSource = testPool(application, url);
        assertMigrations(dataSource);
        mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) application).apply(springSecurity()).build();
    }

    @AfterAll
    static void closeApplication() {
        if (application != null) {
            application.close();
        }
    }

    private static String requireEnvironment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Set " + name + " for the disposable PostgreSQL integration database");
        }
        return value;
    }

    private static ConfigurableApplicationContext start(String url, String password, WebApplicationType web,
            Map<String, Object> additionalSettings) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        Map<String, Object> settings = new HashMap<>(Map.of(
                "spring.config.location", "classpath:/application.properties",
                "server.port", "0",
                "HOMECLOUD_DB_URL", url,
                "HOMECLOUD_DB_USER", TEST_ROLE,
                "HOMECLOUD_DB_PASSWORD", password));
        settings.putAll(additionalSettings);
        environment.getPropertySources().addFirst(new MapPropertySource("disposablePostgres", settings));
        return new SpringApplicationBuilder(HomeCloudApplication.class)
                .web(web)
                .environment(environment)
                .run();
    }

    private static void requireFreshDatabase(String url, String password) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, TEST_ROLE, password);
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT current_database(), current_user, EXISTS (
                         SELECT FROM pg_class
                         JOIN pg_namespace ON pg_namespace.oid = pg_class.relnamespace
                         WHERE nspname <> 'information_schema' AND left(nspname, 3) <> 'pg_'
                     )
                     """); ResultSet result = statement.executeQuery()) {
            assertTrue(result.next());
            assertEquals(TEST_ROLE, result.getString(1));
            assertEquals(TEST_ROLE, result.getString(2));
            assertFalse(result.getBoolean(3), "Start with a fresh disposable homecloud_test database");
        }
    }

    private static HikariDataSource testPool(ConfigurableApplicationContext context, String url) {
        HikariDataSource pool = assertInstanceOf(HikariDataSource.class, context.getBean(DataSource.class));
        assertEquals(url, pool.getJdbcUrl());
        assertEquals(TEST_ROLE, pool.getUsername());
        return pool;
    }

    @Test
    void authLifecycleEnforcesCsrfRotatesSessionAndInvalidatesItOnLogout() throws Exception {
        String username = "test-" + UUID.randomUUID();
        String registration = registration(username.toUpperCase(java.util.Locale.ROOT), username + "@example.invalid");
        String login = login(username, TEST_PASSWORD);
        mvc.perform(get("/api/v1/health")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        for (String endpoint : List.of("register", "login", "logout")) {
            mvc.perform(post("/api/v1/auth/" + endpoint).contentType("application/json").content(registration))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"))
                    .andExpect(result -> assertNull(result.getRequest().getSession(false)));
        }

        CsrfRequest initial = csrf(null);
        assertEquals(60, initial.session().getMaxInactiveInterval());
        String oldSessionId = initial.session().getId();
        mvc.perform(authPost("register", initial, registration))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.username").value(username))
                .andExpect(jsonPath("$.role").value("USER")).andExpect(jsonPath("$.passwordHash").doesNotExist());
        mvc.perform(authPost("register", initial, registration)).andExpect(status().isConflict());
        mvc.perform(authPost("register", initial, registration(username, "other-" + username + "@example.invalid")))
                .andExpect(status().isConflict());
        mvc.perform(authPost("register", initial, registration("other-" + username,
                username.toUpperCase(java.util.Locale.ROOT) + "@EXAMPLE.INVALID")))
                .andExpect(status().isConflict());
        mvc.perform(authPost("register", initial, registration.replace("{", "{\"role\":\"ADMIN\",")))
                .andExpect(status().isBadRequest());
        mvc.perform(authPost("register", initial, registration("!invalid", "bad-email")))
                .andExpect(status().isBadRequest());
        mvc.perform(authPost("login", initial, login(username, "invalid-password")))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        mvc.perform(authPost("login", initial, login("unknown-user", TEST_PASSWORD)))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        mvc.perform(authPost("login", initial, login("!", TEST_PASSWORD)))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

        var signedIn = mvc.perform(authPost("login", initial, login)).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("USER")).andReturn();
        MockHttpSession session = (MockHttpSession) signedIn.getRequest().getSession(false);
        assertNotEquals(oldSessionId, session.getId());
        assertEquals(new MockHttpSession().getMaxInactiveInterval(), session.getMaxInactiveInterval());
        mvc.perform(get("/api/v1/auth/me").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(username + "@example.invalid"));
        mvc.perform(authPost("logout", initial, "")).andExpect(status().isForbidden());
        mvc.perform(authPost("logout", csrf(session), "")).andExpect(status().isNoContent());
        assertTrue(session.isInvalid());

        try (Connection connection = dataSource.getConnection();
             PreparedStatement query = connection.prepareStatement("""
                     SELECT u.password_hash, q.limit_bytes FROM users u JOIN storage_quotas q ON q.user_id = u.id
                     WHERE u.username = ?
                     """)) {
            query.setString(1, username);
            try (ResultSet row = query.executeQuery()) {
                assertTrue(row.next());
                assertTrue(row.getString(1).startsWith("{bcrypt}"));
                assertEquals(10_000_000_000L, row.getLong(2));
                assertFalse(row.next());
            }
        }
    }

    @Test
    void limitsNewAnonymousSessionsWithoutBlockingAnExistingSession() throws Exception {
        var bootstrap = get("/api/v1/auth/csrf").with(request -> {
            request.setRemoteAddr("192.0.2.4");
            return request;
        });
        MockHttpSession existing = null;
        for (int attempt = 0; attempt < 30; attempt++) {
            existing = (MockHttpSession) mvc.perform(bootstrap).andExpect(status().isOk())
                    .andReturn().getRequest().getSession(false);
            assertEquals(60, existing.getMaxInactiveInterval());
        }
        mvc.perform(bootstrap).andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(result -> assertNull(result.getRequest().getSession(false)));
        mvc.perform(bootstrap.session(existing)).andExpect(status().isOk());
        assertEquals(60, existing.getMaxInactiveInterval());
    }

    @Test
    void deactivationInvalidatesAnExistingSessionAndBlocksFurtherLogin() throws Exception {
        String username = "test-" + UUID.randomUUID();
        CsrfRequest initial = csrf(null);
        mvc.perform(authPost("register", initial, registration(username, username + "@example.invalid")))
                .andExpect(status().isCreated());
        var result = mvc.perform(authPost("login", initial, login(username, TEST_PASSWORD)))
                .andExpect(status().isOk()).andReturn();
        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
        try (Connection connection = dataSource.getConnection()) {
            execute(connection, "UPDATE users SET is_active = false WHERE username = ?", username);
        }
        mvc.perform(get("/api/v1/auth/me").session(session)).andExpect(status().isUnauthorized());
        assertTrue(session.isInvalid());
        mvc.perform(authPost("login", csrf(null), login(username, TEST_PASSWORD)))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void concurrentRegistrationCreatesOneAccountAndOneQuota() throws Exception {
        String username = "test-" + UUID.randomUUID();
        String body = registration(username, username + "@example.invalid");
        CsrfRequest firstToken = csrf(null);
        CsrfRequest secondToken = csrf(null);
        var workers = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            Future<Integer> first = workers.submit(() -> submitRegistration(start, firstToken, body));
            Future<Integer> second = workers.submit(() -> submitRegistration(start, secondToken, body));
            start.countDown();
            assertEquals(Set.of(201, 409), Set.copyOf(List.of(first.get(10, TimeUnit.SECONDS),
                    second.get(10, TimeUnit.SECONDS))));
        } finally {
            workers.shutdownNow();
        }
        try (Connection connection = dataSource.getConnection();
             PreparedStatement query = connection.prepareStatement("""
                     SELECT count(*) FROM users u JOIN storage_quotas q ON q.user_id = u.id WHERE u.username = ?
                     """)) {
            query.setString(1, username);
            try (ResultSet result = query.executeQuery()) {
                assertTrue(result.next());
                assertEquals(1, result.getInt(1));
            }
        }
    }

    @Test
    void adminBootstrapCreatesOneAdminAndCannotPromoteAnExistingUser() throws Exception {
        String url = requireEnvironment("HOMECLOUD_TEST_DB_URL");
        String password = requireEnvironment("HOMECLOUD_TEST_DB_PASSWORD");
        String username = "initial-admin";
        String email = "initial-admin@example.invalid";
        String publicUser = "public-" + UUID.randomUUID();
        mvc.perform(authPost("register", csrf(null), registration(publicUser, publicUser + "@example.invalid")))
                .andExpect(status().isCreated());
        assertThrows(IllegalStateException.class, () -> start(url, password, WebApplicationType.SERVLET,
                adminSettings(publicUser, publicUser + "@example.invalid")));
        for (int startup = 0; startup < 2; startup++) {
            try (var ignored = start(url, password, WebApplicationType.SERVLET, adminSettings(username, email))) {
                // Starting again with the same settings must be harmless.
            }
        }
        try (Connection connection = dataSource.getConnection();
             PreparedStatement query = connection.prepareStatement("""
                     SELECT u.username, u.role, q.limit_bytes FROM users u JOIN storage_quotas q ON q.user_id = u.id
                     WHERE u.username IN (?, ?) ORDER BY u.username
                     """)) {
            query.setString(1, username);
            query.setString(2, publicUser);
            try (ResultSet result = query.executeQuery()) {
                assertTrue(result.next());
                assertEquals(username, result.getString(1));
                assertEquals("ADMIN", result.getString(2));
                assertEquals(10_000_000_000L, result.getLong(3));
                assertTrue(result.next());
                assertEquals(publicUser, result.getString(1));
                assertEquals("USER", result.getString(2));
                assertFalse(result.next());
            }
        }
    }

    private static Map<String, Object> adminSettings(String username, String email) {
        return Map.of("HOMECLOUD_ADMIN_USERNAME", username, "HOMECLOUD_ADMIN_EMAIL", email,
                "HOMECLOUD_ADMIN_PASSWORD", TEST_PASSWORD);
    }

    private static int submitRegistration(CountDownLatch start, CsrfRequest csrf, String body) throws Exception {
        assertTrue(start.await(5, TimeUnit.SECONDS));
        return mvc.perform(authPost("register", csrf, body)).andReturn().getResponse().getStatus();
    }

    private static CsrfRequest csrf(MockHttpSession session) throws Exception {
        var request = get("/api/v1/auth/csrf");
        if (session != null) {
            request.session(session);
        }
        var result = mvc.perform(request).andExpect(status().isOk()).andReturn();
        var body = new JsonMapper().readTree(result.getResponse().getContentAsString());
        return new CsrfRequest((MockHttpSession) result.getRequest().getSession(false),
                body.get("headerName").asString(), body.get("token").asString());
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder authPost(String endpoint,
            CsrfRequest csrf, String body) {
        return post("/api/v1/auth/" + endpoint).session(csrf.session()).header(csrf.header(), csrf.token())
                .with(request -> {
                    request.setRequestedSessionId(csrf.session().getId());
                    request.setRequestedSessionIdValid(true);
                    return request;
                }).contentType("application/json").content(body);
    }

    private static String registration(String username, String email) {
        return "{\"username\":\"%s\",\"email\":\"%s\",\"password\":\"%s\"}".formatted(username, email, TEST_PASSWORD);
    }

    private static String login(String username, String password) {
        return "{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, password);
    }

    private record CsrfRequest(MockHttpSession session, String header, String token) {
    }

    @Test
    void foldersSupportOwnerScopedCrudAndPaginatedContents() throws Exception {
        FolderClient client = folderClient();
        mvc.perform(get("/api/v1/folders")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/folders").session(client.csrf().session()).contentType("application/json")
                .content("{\"name\":\"no token\"}")).andExpect(status().isForbidden());

        UUID top = createFolder(client, "Library", null);
        UUID nested = createFolder(client, "Books", top);
        UUID empty = createFolder(client, "Archive", top);
        UUID file;
        try (Connection connection = dataSource.getConnection()) {
            file = insertFile(connection, client.owner(), top, "Guide", "private-" + UUID.randomUUID(), 42);
        }
        mvc.perform(get("/api/v1/folders").session(client.csrf().session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(top.toString()));
        mvc.perform(get("/api/v1/folders").param("parentId", top.toString()).param("size", "1")
                .param("page", "1").session(client.csrf().session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items[0].id").value(nested.toString()));
        mvc.perform(get("/api/v1/folders/{id}/contents", top).param("size", "2").param("page", "1")
                .session(client.csrf().session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items[0].id").value(file.toString()))
                .andExpect(jsonPath("$.items[0].type").value("file"))
                .andExpect(jsonPath("$.items[0].sizeBytes").value(42))
                .andExpect(jsonPath("$.items[0].storageKey").doesNotHaveJsonPath());
        mvc.perform(folderWrite(patch("/api/v1/folders/{id}", nested), client, "{\"name\":\"Reading\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Reading"))
                .andExpect(jsonPath("$.parentId").value(top.toString()));
        mvc.perform(folderWrite(patch("/api/v1/folders/{id}", nested), client, "{\"parentId\":null}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.parentId").isEmpty());
        mvc.perform(get("/api/v1/folders/{id}", nested).session(client.csrf().session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(nested.toString()));
        mvc.perform(folderWrite(delete("/api/v1/folders/{id}", top), client, ""))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FOLDER_NOT_EMPTY"));
        mvc.perform(folderWrite(delete("/api/v1/folders/{id}", empty), client, ""))
                .andExpect(status().isNoContent());
        mvc.perform(folderWrite(delete("/api/v1/folders/{id}", top), client, ""))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FOLDER_NOT_EMPTY"));
        mvc.perform(get("/api/v1/folders/{id}", empty).session(client.csrf().session()))
                .andExpect(status().isNotFound());
    }

    @Test
    void foldersRejectForeignResourcesInvalidNamesAndCrossTypeCollisions() throws Exception {
        FolderClient client = folderClient();
        FolderClient other = folderClient();
        UUID self = createFolder(client, "Mine", null);
        UUID foreign = createFolder(other, "Private", null);
        for (String path : List.of("/api/v1/folders/" + foreign, "/api/v1/folders/" + foreign + "/contents",
                "/api/v1/folders?parentId=" + foreign)) {
            mvc.perform(get(path).session(client.csrf().session()))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("FOLDER_NOT_FOUND"));
        }
        mvc.perform(folderWrite(delete("/api/v1/folders/{id}", foreign), client, ""))
                .andExpect(status().isNotFound());
        mvc.perform(folderWrite(patch("/api/v1/folders/{id}", foreign), client, "{\"name\":\"changed\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(folderWrite(patch("/api/v1/folders/{id}", self), client, folderBody(null, foreign)))
                .andExpect(status().isNotFound());
        mvc.perform(folderWrite(post("/api/v1/folders"), client, folderBody("new", foreign)))
                .andExpect(status().isNotFound());
        for (String body : List.of("{\"name\":7}", "{\"name\":null}", "{\"name\":\"..\"}",
                "{\"name\":\"\\u00a0\"}", "{\"name\":\"a\\u202eb\"}", "{\"name\":\"\\ud800\"}",
                "{\"name\":\"bad/path\"}", "{\"name\":\"ok\",\"parentId\":\"1-1-1-1-1\"}",
                "{\"name\":\"ok\",\"ownerId\":\"" + other.owner() + "\"}", "[]")) {
            mvc.perform(folderWrite(post("/api/v1/folders"), client, body)).andExpect(status().isBadRequest());
        }
        mvc.perform(folderWrite(patch("/api/v1/folders/{id}", self), client, "{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/folders").param("size", "101").session(client.csrf().session()))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/folders").param("page", "-1").session(client.csrf().session()))
                .andExpect(status().isBadRequest());
        try (Connection connection = dataSource.getConnection()) {
            insertFile(connection, client.owner(), null, "Taken", "seed-" + UUID.randomUUID(), 0);
        }
        for (String name : List.of("Mine", "Taken")) {
            mvc.perform(folderWrite(post("/api/v1/folders"), client, folderBody(name, null)))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NAME_TAKEN"));
        }
        mvc.perform(folderWrite(patch("/api/v1/folders/{id}", self), client, "{\"name\":\"Taken\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NAME_TAKEN"));
        createFolder(client, "taken", null);
        createFolder(client, "😀".repeat(255), null);
        mvc.perform(folderWrite(post("/api/v1/folders"), client, folderBody("😀".repeat(256), null)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void opposingFolderMovesCannotCommitACycle() throws Exception {
        FolderClient client = folderClient();
        UUID first = createFolder(client, "First", null);
        UUID second = createFolder(client, "Second", null);
        var workers = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            Future<Integer> forward = workers.submit(() -> moveAfterSignal(client, first, second, ready, start));
            Future<Integer> reverse = workers.submit(() -> moveAfterSignal(client, second, first, ready, start));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            assertEquals(Set.of(200, 409), Set.copyOf(List.of(forward.get(10, TimeUnit.SECONDS),
                    reverse.get(10, TimeUnit.SECONDS))));
        } finally {
            start.countDown();
            workers.shutdownNow();
        }
        mvc.perform(get("/api/v1/folders").session(client.csrf().session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(1));
        mvc.perform(folderWrite(patch("/api/v1/folders/{id}", first), client, folderBody(null, first)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FOLDER_CYCLE"));
        UUID corruptRoot;
        try (Connection connection = dataSource.getConnection()) {
            corruptRoot = insertFolder(connection, client.owner(), null, "Legacy A");
            UUID corruptChild = insertFolder(connection, client.owner(), corruptRoot, "Legacy B");
            execute(connection, "UPDATE folders SET parent_id = ? WHERE id = ?", corruptChild, corruptRoot);
        }
        mvc.perform(folderWrite(patch("/api/v1/folders/{id}", first), client, folderBody(null, corruptRoot)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FOLDER_CYCLE"));
        mvc.perform(folderWrite(post("/api/v1/folders"), client, folderBody("New child", corruptRoot)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FOLDER_CYCLE"));
    }

    private static int moveAfterSignal(FolderClient client, UUID source, UUID target, CountDownLatch ready,
            CountDownLatch start) throws Exception {
        ready.countDown();
        assertTrue(start.await(5, TimeUnit.SECONDS));
        return mvc.perform(folderWrite(patch("/api/v1/folders/{id}", source), client, folderBody(null, target)))
                .andReturn().getResponse().getStatus();
    }

    private static FolderClient folderClient() throws Exception {
        String username = "folder-" + UUID.randomUUID();
        String peer = "192.0.2.31";
        CsrfRequest preLogin = csrf(null);
        var registration = mvc.perform(authPost("register", preLogin,
                registration(username, username + "@example.invalid")).with(request -> {
                    request.setRemoteAddr(peer);
                    return request;
                })).andExpect(status().isCreated()).andReturn();
        UUID owner = UUID.fromString(new JsonMapper().readTree(registration.getResponse().getContentAsString())
                .get("id").asString());
        var authenticated = mvc.perform(authPost("login", preLogin, login(username, TEST_PASSWORD)).with(request -> {
            request.setRemoteAddr(peer);
            return request;
        })).andExpect(status().isOk()).andReturn();
        return new FolderClient(owner, csrf((MockHttpSession) authenticated.getRequest().getSession(false)));
    }

    private static UUID createFolder(FolderClient client, String name, UUID parent) throws Exception {
        var created = mvc.perform(folderWrite(post("/api/v1/folders"), client, folderBody(name, parent)))
                .andExpect(status().isCreated()).andExpect(header().exists("Location")).andReturn();
        return UUID.fromString(new JsonMapper().readTree(created.getResponse().getContentAsString())
                .get("id").asString());
    }

    private static String folderBody(String name, UUID parent) {
        var body = new JsonMapper().createObjectNode();
        if (name != null) {
            body.put("name", name);
        }
        if (parent == null) {
            body.putNull("parentId");
        } else {
            body.put("parentId", parent.toString());
        }
        return body.toString();
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder folderWrite(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, FolderClient client,
            String body) {
        return request.session(client.csrf().session()).header(client.csrf().header(), client.csrf().token())
                .contentType("application/json").content(body);
    }

    private record FolderClient(UUID owner, CsrfRequest csrf) {}

    @Test
    void roundTripsAllFiveTablesThroughJpa() {
        UUID owner = UUID.randomUUID();
        UUID folder = UUID.randomUUID();
        UUID file = UUID.randomUUID();
        UUID quota = UUID.randomUUID();
        UUID activity = UUID.randomUUID();
        UUID optionalActivity = UUID.randomUUID();
        String storageKey = UUID.randomUUID().toString();
        Instant writtenAt = Instant.parse("2026-01-01T02:03:04.123456Z");
        Instant updatedAt = writtenAt.plusSeconds(1);
        Map<String, Object> details = Map.of("mime", "image/jpeg");

        try (EntityManager entityManager = application.getBean(EntityManagerFactory.class).createEntityManager()) {
            entityManager.getTransaction().begin();
            entityManager.persist(new UserAccount(owner, owner.toString(), owner + "@example.invalid",
                    "test fixture", UserAccount.Role.ADMIN, true, writtenAt, updatedAt));
            entityManager.persist(new Folder(folder, owner, null, "photos", writtenAt, updatedAt));
            entityManager.persist(new StoredFile(file, owner, folder, "photo.jpg", storageKey,
                    "image/jpeg", 5, writtenAt, updatedAt));
            entityManager.persist(new StorageQuota(quota, owner, 50, updatedAt));
            entityManager.persist(new ActivityLog(activity, owner, "upload", "file", file, details, writtenAt));
            entityManager.persist(new ActivityLog(optionalActivity, owner, "login", "user", null, null, writtenAt));
            entityManager.flush();
            entityManager.clear();
            assertArrayEquals(new Object[]{owner.toString(), owner + "@example.invalid", "test fixture",
                    UserAccount.Role.ADMIN, true, writtenAt, updatedAt}, entityManager.createQuery("""
                    SELECT u.username, u.email, u.passwordHash, u.role, u.active, u.createdAt, u.updatedAt
                    FROM UserAccount u WHERE u.id = :id
                    """, Object[].class).setParameter("id", owner).getSingleResult());
            assertArrayEquals(new Object[]{owner, null, "photos", writtenAt, updatedAt}, entityManager.createQuery("""
                    SELECT f.ownerId, f.parentId, f.name, f.createdAt, f.updatedAt FROM Folder f WHERE f.id = :id
                    """, Object[].class).setParameter("id", folder).getSingleResult());
            assertArrayEquals(new Object[]{owner, folder, "photo.jpg", storageKey, "image/jpeg", 5L, writtenAt, updatedAt},
                    entityManager.createQuery("""
                    SELECT f.ownerId, f.folderId, f.name, f.storageKey, f.mimeType, f.sizeBytes, f.createdAt, f.updatedAt
                    FROM StoredFile f WHERE f.id = :id
                    """, Object[].class).setParameter("id", file).getSingleResult());
            assertArrayEquals(new Object[]{owner, 50L, updatedAt}, entityManager.createQuery("""
                    SELECT q.userId, q.limitBytes, q.updatedAt FROM StorageQuota q WHERE q.id = :id
                    """, Object[].class).setParameter("id", quota).getSingleResult());
            String activityProjection = """
                    SELECT a.userId, a.action, a.resourceType, a.resourceId, a.details, a.createdAt
                    FROM ActivityLog a WHERE a.id = :id
                    """;
            assertArrayEquals(new Object[]{owner, "upload", "file", file, details, writtenAt},
                    entityManager.createQuery(activityProjection, Object[].class)
                            .setParameter("id", activity).getSingleResult());
            assertArrayEquals(new Object[]{owner, "login", "user", null, null, writtenAt},
                    entityManager.createQuery(activityProjection, Object[].class)
                            .setParameter("id", optionalActivity).getSingleResult());
            entityManager.getTransaction().rollback();
        }
    }

    @Test
    void rejectsInvalidOwnershipAndRestrictsNonEmptyFolderDeletion() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            UUID owner = insertUser(connection);
            UUID other = insertUser(connection);
            UUID parent = insertFolder(connection, owner, null, "parent");
            UUID child = insertFolder(connection, owner, parent, "child");
            insertFile(connection, owner, child, "file", UUID.randomUUID().toString(), 0);

            assertSqlState("23503", () -> insertFolder(connection, other, parent, "foreign"));
            assertSqlState("23503", () -> insertFolder(connection, owner, UUID.randomUUID(), "missing"));
            assertSqlState("23503", () -> insertFile(connection, other, parent, "foreign", "foreign-key", 0));
            assertSqlState("23503", () -> insertFile(connection, owner, UUID.randomUUID(), "missing", "missing-key", 0));
            assertSqlState("23503", () -> insertFolder(connection, UUID.randomUUID(), null, "missing owner"));
            assertSqlState("23001", () -> execute(connection, "DELETE FROM folders WHERE id = ?", parent));
            assertSqlState("23001", () -> execute(connection, "DELETE FROM folders WHERE id = ?", child));
            assertSqlState("23001", () -> execute(connection, "DELETE FROM users WHERE id = ?", owner));
        }
    }

    @Test
    void enforcesNameUniquenessAtRootAndInFolders() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            UUID owner = insertUser(connection);
            UUID other = insertUser(connection);
            UUID parent = insertFolder(connection, owner, null, "same");
            insertFolder(connection, other, null, "same");
            insertFolder(connection, owner, parent, "same");
            insertFolder(connection, owner, null, "Same");
            assertSqlState("23505", () -> insertFolder(connection, owner, null, "same"));
            assertSqlState("23505", () -> insertFolder(connection, owner, parent, "same"));

            insertFile(connection, owner, null, "picture", UUID.randomUUID().toString(), 0);
            insertFile(connection, other, null, "picture", UUID.randomUUID().toString(), 0);
            insertFile(connection, owner, parent, "picture", UUID.randomUUID().toString(), 0);
            insertFile(connection, owner, null, "Picture", UUID.randomUUID().toString(), 0);
            assertSqlState("23505", () -> insertFile(connection, owner, null, "picture", UUID.randomUUID().toString(), 0));
            assertSqlState("23505", () -> insertFile(connection, owner, parent, "picture", UUID.randomUUID().toString(), 0));
        }
    }

    @Test
    void enforcesAccountAndStorageConstraintsAndPreservesActivityHistory() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            UUID owner = insertUser(connection);
            UUID other = insertUser(connection);
            try (PreparedStatement defaults = connection.prepareStatement("SELECT role, is_active FROM users WHERE id = ?")) {
                defaults.setObject(1, owner);
                try (ResultSet result = defaults.executeQuery()) {
                    assertTrue(result.next());
                    assertEquals("USER", result.getString(1));
                    assertTrue(result.getBoolean(2));
                }
            }
            assertSqlState("23505", () -> execute(connection, """
                    UPDATE users SET username = (SELECT username FROM users WHERE id = ?) WHERE id = ?
                    """, owner, other));
            assertSqlState("23505", () -> execute(connection, """
                    UPDATE users SET email = (SELECT email FROM users WHERE id = ?) WHERE id = ?
                    """, owner, other));
            assertSqlState("23514", () -> execute(connection, "UPDATE users SET role = 'OTHER' WHERE id = ?", owner));
            assertSqlState("23514", () -> execute(connection, """
                    INSERT INTO storage_quotas VALUES (?, ?, -1, now())
                    """, UUID.randomUUID(), owner));
            execute(connection, "INSERT INTO storage_quotas VALUES (?, ?, 0, now())", UUID.randomUUID(), owner);
            assertSqlState("23505", () -> execute(connection, """
                    INSERT INTO storage_quotas VALUES (?, ?, 0, now())
                    """, UUID.randomUUID(), owner));
            assertSqlState("23514", () -> insertFile(connection, owner, null, "negative", "negative", -1));
            UUID parent = insertFolder(connection, owner, null, "parent");
            assertSqlState("23514", () -> execute(connection, "UPDATE folders SET parent_id = ? WHERE id = ?", parent, parent));

            String key = UUID.randomUUID().toString();
            UUID file = insertFile(connection, owner, null, "delete me", key, 0);
            assertSqlState("23505", () -> insertFile(connection, other, null, "duplicate key", key, 0));
            UUID deletion = UUID.randomUUID();
            execute(connection, "INSERT INTO activity_logs VALUES (?, ?, 'delete', 'file', ?, null, now())",
                    deletion, owner, file);
            execute(connection, "DELETE FROM files WHERE id = ?", file);
            try (PreparedStatement history = connection.prepareStatement("SELECT resource_id FROM activity_logs WHERE id = ?")) {
                history.setObject(1, deletion);
                try (ResultSet result = history.executeQuery()) {
                    assertTrue(result.next());
                    assertEquals(file, result.getObject(1, UUID.class));
                }
            }
        }
    }

    @Test
    void validatesNamesAndMimeMetadataAndComparesStorageKeysExactly() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            UUID owner = insertUser(connection);
            for (String invalid : List.of("", ".", "..", "a/b", "a\\b", "a\tb", "a\u007Fb",
                    "a\u0085b", "a\u009Fb", "   ", "\u00A0", "\u2003\u202F",
                    "a\u202Eb", "a\u2067b", "a\u061Cb", "a\u200Fb")) {
                assertSqlState("23514", () -> insertFolder(connection, owner, null, invalid));
                assertSqlState("23514", () -> insertFile(connection, owner, null, invalid, "invalid", 0));
            }
            String rtlName = "\u0635\u0648\u0631\u0629";
            insertFolder(connection, owner, null, rtlName);
            UUID file = insertFile(connection, owner, null, rtlName + ".jpg", "key-A", 0);
            insertFile(connection, owner, null, "photo with spaces.jpg", "key-a", 0);
            for (String invalid : List.of("", "   ", "\u00A0", "text/plain\r", "text/plain\n")) {
                assertSqlState("23514", () -> execute(connection, "UPDATE files SET mime_type = ? WHERE id = ?", invalid, file));
            }
            try (PreparedStatement metadata = connection.prepareStatement("""
                    SELECT collation_name FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name = 'files' AND column_name = 'storage_key'
                    """); ResultSet result = metadata.executeQuery()) {
                assertTrue(result.next());
                assertEquals("C", result.getString(1));
            }
        }
    }

    @Test
    void upgradesV1WithoutDiscardingExistingData() throws SQLException {
        Flyway.configure().dataSource(dataSource).schemas("upgrade_test").target("1").load().migrate();
        UUID owner = UUID.randomUUID();
        UUID file = UUID.randomUUID();
        try (Connection connection = dataSource.getConnection()) {
            execute(connection, """
                    INSERT INTO upgrade_test.users (id, username, email, password_hash, created_at, updated_at)
                    VALUES (?, 'owner', 'owner@example.invalid', 'test fixture', now(), now())
                    """, owner);
            execute(connection, """
                    INSERT INTO upgrade_test.files VALUES (?, ?, NULL, ?, 'opaque', 'image/jpeg', 0, now(), now())
                    """, file, owner, " ");
            Flyway upgrade = Flyway.configure().dataSource(dataSource).schemas("upgrade_test").load();
            FlywayException refusal = assertThrows(FlywayException.class, upgrade::migrate);
            assertTrue(refusal.getMessage().contains("files_visible_name"), refusal::getMessage);
            execute(connection, "UPDATE upgrade_test.files SET name = 'photo.jpg' WHERE id = ?", file);
            assertEquals(1, upgrade.migrate().migrationsExecuted);
            try (PreparedStatement fileQuery = connection.prepareStatement("""
                    SELECT owner_id, name, storage_key FROM upgrade_test.files WHERE id = ?
                    """)) {
                fileQuery.setObject(1, file);
                try (ResultSet result = fileQuery.executeQuery()) {
                    assertTrue(result.next());
                    assertEquals(owner, result.getObject(1, UUID.class));
                    assertEquals("photo.jpg", result.getString(2));
                    assertEquals("opaque", result.getString(3));
                }
            }
        }
    }

    @Test
    void onlyOneConcurrentInsertCanClaimTheSameRootName() throws Exception {
        UUID owner;
        try (Connection connection = dataSource.getConnection()) {
            owner = insertUser(connection);
        }
        ExecutorService workers = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<String> first = workers.submit(() -> claimRootName(owner, ready, start));
            Future<String> second = workers.submit(() -> claimRootName(owner, ready, start));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            assertEquals(Set.of("inserted", "23505"),
                    Set.copyOf(List.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS))));
        } finally {
            start.countDown();
            workers.shutdownNow();
        }
    }

    private static String claimRootName(UUID owner, CountDownLatch ready, CountDownLatch start) throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            execute(connection, "SET LOCAL statement_timeout = '4s'");
            ready.countDown();
            assertTrue(start.await(5, TimeUnit.SECONDS));
            insertFolder(connection, owner, null, "racing");
            connection.commit();
            return "inserted";
        } catch (SQLException failure) {
            if ("23505".equals(failure.getSQLState())) {
                return "23505";
            }
            throw failure;
        }
    }

    private static void assertMigrations(DataSource pool) throws SQLException {
        try (Connection connection = pool.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                SELECT version, success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank
                """); ResultSet result = statement.executeQuery()) {
            List<String> versions = new ArrayList<>();
            while (result.next()) {
                assertTrue(result.getBoolean("success"));
                versions.add(result.getString("version"));
            }
            assertEquals(List.of("1", "2"), versions);
        }
    }

    private static UUID insertUser(Connection connection) throws SQLException {
        UUID id = UUID.randomUUID();
        execute(connection, """
                INSERT INTO users (id, username, email, password_hash, created_at, updated_at)
                VALUES (?, ?, ?, 'test fixture', now(), now())
                """, id, id.toString(), id + "@example.invalid");
        return id;
    }

    private static UUID insertFolder(Connection connection, UUID owner, UUID parent, String name) throws SQLException {
        UUID id = UUID.randomUUID();
        execute(connection, "INSERT INTO folders VALUES (?, ?, ?, ?, now(), now())", id, owner, parent, name);
        return id;
    }

    private static UUID insertFile(Connection connection, UUID owner, UUID folder, String name, String key, long size)
            throws SQLException {
        UUID id = UUID.randomUUID();
        execute(connection, "INSERT INTO files VALUES (?, ?, ?, ?, ?, 'image/jpeg', ?, now(), now())",
                id, owner, folder, name, key, size);
        return id;
    }

    private static void execute(Connection connection, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < values.length; index++) {
                statement.setObject(index + 1, values[index]);
            }
            statement.execute();
        }
    }

    private static void assertSqlState(String state, Executable operation) {
        assertEquals(state, assertThrows(SQLException.class, operation).getSQLState());
    }
}

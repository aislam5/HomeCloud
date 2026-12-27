package com.homecloud.database;

import com.homecloud.HomeCloudApplication;
import com.homecloud.activity.ActivityLog;
import com.homecloud.files.StoredFile;
import com.homecloud.files.UploadRecovery;
import com.homecloud.files.DeleteRecovery;
import com.homecloud.folders.Folder;
import com.homecloud.storage.StorageQuota;
import com.homecloud.storage.UploadStorage;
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
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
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

@org.junit.jupiter.api.TestMethodOrder(org.junit.jupiter.api.MethodOrderer.OrderAnnotation.class)
class DatabaseFoundationIT {
    private static final java.util.concurrent.atomic.AtomicInteger TEST_PEER =
            new java.util.concurrent.atomic.AtomicInteger();
    private static final String TEST_ROLE = "homecloud_test";
    private static ConfigurableApplicationContext application;
    private static DataSource dataSource;
    private static MockMvc mvc;
    private static final String TEST_PASSWORD = "a-disposable-password";
    private static final String BOUNDARY = "homecloud-test-boundary";
    private static final String MULTIPART = "multipart/form-data; boundary=" + BOUNDARY;

    @TempDir
    static Path testStorage;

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
        application = start(url, password, WebApplicationType.SERVLET, Map.of(
                "homecloud.storage.root", testStorage.toString(),
                "homecloud.storage.max-upload-bytes", "2048",
                "homecloud.storage.reserve-bytes", "0",
                "homecloud.storage.recovery-delay-ms", "3600000"));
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
    @org.junit.jupiter.api.Order(1)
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
        return mvc.perform(authPost("register", csrf, body).with(request -> {
            // Keep this database race independent of real HTTP registrations on loopback.
            request.setRemoteAddr("198.51.100.10");
            return request;
        })).andReturn().getResponse().getStatus();
    }

    private static CsrfRequest csrf(MockHttpSession session) throws Exception {
        var request = get("/api/v1/auth/csrf").with(input -> {
            input.setRemoteAddr("198.18.0." + TEST_PEER.incrementAndGet());
            return input;
        });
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
        String peer = "198.19.0." + TEST_PEER.incrementAndGet();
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
    void uploadsAndDownloadsBinaryBytesThroughTomcatWithSessionAndCsrf() throws Exception {
        var client = httpFileClient();
        var http = client.http();
        var base = client.base();
        var token = client.token();
        String cookie = client.cookie();
        byte[] bytes = {0, 1, 13, 10, 45, 45, (byte) 255};
        var upload = httpRequest(base, "/api/v1/files").header("Cookie", cookie).header("Content-Type", MULTIPART)
                .header(token.header(), token.value())
                .POST(HttpRequest.BodyPublishers.ofByteArray(multipart("binary.dat", bytes, null, false)));
        HttpResponse<String> created = http.send(upload.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(201, created.statusCode(), created::body);
        var file = new JsonMapper().readTree(created.body());
        assertEquals("binary.dat", file.get("name").asString());
        assertEquals(bytes.length, file.get("sizeBytes").asInt());
        assertTrue(file.get("folderId").isNull());
        assertFalse(file.has("storageKey"));

        String downloadPath = "/api/v1/files/" + UUID.fromString(file.get("id").asString()) + "/download";
        assertEquals(downloadPath, created.headers().firstValue("Location").orElseThrow());
        var download = http.send(httpRequest(base, downloadPath).header("Cookie", cookie).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, download.statusCode());
        assertEquals("application/octet-stream", download.headers().firstValue("Content-Type").orElseThrow());
        assertTrue(download.headers().firstValue("Content-Disposition").orElseThrow().startsWith("attachment"));
        assertArrayEquals(bytes, download.body());
        assertEquals(401, http.send(httpRequest(base, downloadPath).GET().build(),
                HttpResponse.BodyHandlers.discarding()).statusCode());
        mvc.perform(get(downloadPath).session(folderClient().csrf().session())).andExpect(status().isNotFound());

        var unsupported = httpRequest(base, "/api/v1/files").header("Cookie", cookie).header("Content-Type", "text/plain")
                .header(token.header(), token.value()).POST(HttpRequest.BodyPublishers.ofString("plain text"));
        var rejected = http.send(unsupported.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(415, rejected.statusCode());
        assertEquals("UNSUPPORTED_MEDIA_TYPE", new JsonMapper().readTree(rejected.body()).get("code").asString());
    }

    private static HttpFileClient httpFileClient() throws Exception {
        int port = ((WebServerApplicationContext) application).getWebServer().getPort();
        URI base = URI.create("http://127.0.0.1:" + port);
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        HttpResponse<String> initial = http.send(httpRequest(base, "/api/v1/auth/csrf").GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, initial.statusCode());
        String initialCookie = sessionCookie(initial);
        var initialToken = new JsonMapper().readTree(initial.body());
        String username = "upload-" + UUID.randomUUID();
        var registration = httpRequest(base, "/api/v1/auth/register")
                .header("Content-Type", "application/json").header("Cookie", initialCookie)
                .header(initialToken.get("headerName").asString(), initialToken.get("token").asString())
                .POST(HttpRequest.BodyPublishers.ofString(registration(username, username + "@example.invalid")));
        var registered = http.send(registration.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(201, registered.statusCode());
        UUID owner = UUID.fromString(new JsonMapper().readTree(registered.body()).get("id").asString());
        var signIn = httpRequest(base, "/api/v1/auth/login")
                .header("Content-Type", "application/json").header("Cookie", initialCookie)
                .header(initialToken.get("headerName").asString(), initialToken.get("token").asString())
                .POST(HttpRequest.BodyPublishers.ofString(login(username, TEST_PASSWORD)));
        HttpResponse<Void> authenticated = http.send(signIn.build(), HttpResponse.BodyHandlers.discarding());
        assertEquals(200, authenticated.statusCode());
        String cookie = sessionCookie(authenticated);
        HttpResponse<String> refreshed = http.send(httpRequest(base, "/api/v1/auth/csrf")
                .header("Cookie", cookie).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, refreshed.statusCode());
        var token = new JsonMapper().readTree(refreshed.body());
        return new HttpFileClient(http, base, owner, cookie,
                new HttpFileToken(token.get("headerName").asString(), token.get("token").asString()));
    }

    private record HttpFileClient(HttpClient http, URI base, UUID owner, String cookie, HttpFileToken token) {}
    private record HttpFileToken(String header, String value) {}

    @Test
    void folderClaimsTheNameWhileTheUploadIsStreaming() throws Exception {
        var client = httpFileClient();
        UUID parent = createHttpFolder(client, "parent", null);
        for (UUID destination : new UUID[] {null, parent}) {
            String name = "claimed.dat";
            byte[] body = multipart(name, new byte[1024], destination, false);
            try (Socket socket = new Socket(client.base().getHost(), client.base().getPort())) {
                socket.setSoTimeout(5000);
                var output = socket.getOutputStream();
                String headers = "POST /api/v1/files HTTP/1.1\r\nHost: " + client.base().getAuthority()
                        + "\r\nCookie: " + client.cookie() + "\r\n" + client.token().header() + ": " + client.token().value()
                        + "\r\nContent-Type: " + MULTIPART + "\r\nContent-Length: " + body.length
                        + "\r\nConnection: close\r\n\r\n";
                output.write(headers.getBytes(StandardCharsets.US_ASCII));
                int prefix = body.length - 512;
                output.write(body, 0, prefix);
                output.flush();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (uploadReservationCount(client.owner()) == 0 && System.nanoTime() < deadline) {
                    Thread.sleep(25);
                }
                assertEquals(1, uploadReservationCount(client.owner()), "Reserve before the last file bytes arrive");
                createHttpFolder(client, name, destination);
                output.write(body, prefix, body.length - prefix);
                output.flush();
                String reply = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                assertTrue(reply.startsWith("HTTP/1.1 409 "), reply);
                assertTrue(reply.contains("NAME_TAKEN"), reply);
                assertNoUploadReservations(client.owner());
            }
        }
    }

    private static UUID createHttpFolder(HttpFileClient client, String name, UUID parent) throws Exception {
        String body = parent == null ? "{\"name\":\"" + name + "\"}"
                : "{\"name\":\"" + name + "\",\"parentId\":\"" + parent + "\"}";
        var request = httpRequest(client.base(), "/api/v1/folders").header("Content-Type", "application/json")
                .header("Cookie", client.cookie()).header(client.token().header(), client.token().value())
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var response = client.http().send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(201, response.statusCode(), response::body);
        return UUID.fromString(new JsonMapper().readTree(response.body()).get("id").asString());
    }

    @Test
    void validatesMultipartOrderOwnershipNamesAndLimitsWithoutRetainingFailedReservations() throws Exception {
        FolderClient owner = folderClient();
        FolderClient other = folderClient();
        UUID parent = createFolder(owner, "parent", null);
        UUID foreign = createFolder(other, "foreign", null);
        createFolder(owner, "taken.dat", parent);
        byte[] bytes = {1, 2, 3};

        mvc.perform(post("/api/v1/files").session(owner.csrf().session()).contentType(MULTIPART)
                .content(multipart("missing-token.dat", bytes, parent, false))).andExpect(status().isForbidden());
        mvc.perform(fileUpload(owner, "trailing.dat", bytes, parent, true)).andExpect(status().isBadRequest());
        mvc.perform(fileUpload(owner, "foreign.dat", bytes, foreign, false)).andExpect(status().isNotFound());
        mvc.perform(fileUpload(owner, "../invalid.dat", bytes, parent, false)).andExpect(status().isBadRequest());
        mvc.perform(fileUpload(owner, "taken.dat", bytes, parent, false)).andExpect(status().isConflict());
        mvc.perform(fileUpload(owner, "large.dat", new byte[2049], parent, false)).andExpect(status().is(413));
        assertNoUploadReservations(owner.owner());

        mvc.perform(fileUpload(owner, "trailing.dat", bytes, parent, false))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.folderId").value(parent.toString()));
        mvc.perform(fileUpload(owner, "trailing.dat", bytes, parent, false)).andExpect(status().isConflict());
        assertNoUploadReservations(owner.owner());
    }

    @Test
    void concurrentUploadsCannotSpendTheSameQuota() throws Exception {
        FolderClient owner = folderClient();
        try (Connection connection = dataSource.getConnection()) {
            execute(connection, "UPDATE storage_quotas SET limit_bytes = 2500 WHERE user_id = ?", owner.owner());
        }
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> first = pool.submit(() -> uploadAfterSignal(owner, "first.dat", ready, start));
            Future<Integer> second = pool.submit(() -> uploadAfterSignal(owner, "second.dat", ready, start));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            assertEquals(List.of(201, 403), List.of(first.get(10, TimeUnit.SECONDS),
                    second.get(10, TimeUnit.SECONDS)).stream().sorted().toList());
        } finally {
            pool.shutdownNow();
        }
        assertNoUploadReservations(owner.owner());
    }

    @Test
    void recoverySkipsActiveWriterThenRemovesBothIncompleteDiskStates() throws Exception {
        FolderClient owner = folderClient();
        byte[] bytes = {3, 5, 8};
        String committed = mvc.perform(fileUpload(owner, "committed.dat", bytes, null, false))
                .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        UploadStorage storage = application.getBean(UploadStorage.class);
        UploadRecovery recovery = application.getBean(UploadRecovery.class);
        UUID staged = UUID.randomUUID();
        UUID promoted = UUID.randomUUID();
        try (UploadStorage.Lease activeWriter = storage.tryLock(promoted).orElseThrow()) {
            insertExpiredReservation(owner.owner(), promoted);
            storage.stage(promoted, new ByteArrayInputStream(bytes), bytes.length);
            storage.promote(promoted);
            recovery.reconcile();
            assertEquals(1, uploadReservationCount(owner.owner()));
            try (var input = storage.open(promoted)) {
                assertArrayEquals(bytes, input.readAllBytes());
            }
        }
        try (UploadStorage.Lease interruptedWriter = storage.tryLock(staged).orElseThrow()) {
            insertExpiredReservation(owner.owner(), staged);
            storage.stage(staged, new ByteArrayInputStream(bytes), bytes.length);
        }
        try (Connection connection = dataSource.getConnection()) {
            execute(connection, "UPDATE upload_reservations SET retry_after = now() WHERE owner_id = ?", owner.owner());
        }
        recovery.reconcile();
        assertNoUploadReservations(owner.owner());
        assertThrows(IOException.class, () -> storage.open(promoted));
        try (UploadStorage.Lease lease = storage.tryLock(staged).orElseThrow()) {
            assertEquals(bytes.length, storage.stage(staged, new ByteArrayInputStream(bytes), bytes.length));
            storage.discard(staged);
        }
        var download = mvc.perform(get(committed).session(owner.csrf().session()))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertArrayEquals(bytes, download.getContentAsByteArray());
    }

    private static void insertExpiredReservation(UUID owner, UUID storage) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            execute(connection, """
                    INSERT INTO upload_reservations (storage_id, owner_id, reserved_bytes, retry_after)
                    VALUES (?, ?, 10, now() - interval '1 minute')
                    """, storage, owner);
        }
    }

    @Test
    void recoveryRetriesWhenAnObjectCannotBeRemoved() throws Exception {
        FolderClient owner = folderClient();
        UUID key = UUID.randomUUID();
        insertExpiredReservation(owner.owner(), key);
        Path blockedObject = Files.createDirectory(testStorage.resolve("object-" + key));
        Path blocker = Files.createFile(blockedObject.resolve("holds-directory-open"));
        var recovery = application.getBean(UploadRecovery.class);
        recovery.reconcile();
        assertEquals(1, uploadReservationCount(owner.owner()));

        Files.delete(blocker);
        try (Connection connection = dataSource.getConnection()) {
            execute(connection, "UPDATE upload_reservations SET retry_after = now() WHERE storage_id = ?", key);
        }
        recovery.reconcile();
        assertNoUploadReservations(owner.owner());
        assertFalse(Files.exists(blockedObject));
    }

    @Test
    void fileMetadataSupportsPaginationRenameMoveAndOwnerIsolation() throws Exception {
        FolderClient owner = folderClient();
        FolderClient other = folderClient();
        UUID folder = createFolder(owner, "destination", null);
        UUID foreign = createFolder(other, "foreign", null);
        byte[] bytes = {7, 0, 9};
        UUID file = createFile(owner, "z.dat", bytes, null);
        createFile(owner, "a.dat", bytes, null);
        String path = "/api/v1/files/" + file;
        mvc.perform(get("/api/v1/files").session(owner.csrf().session()).param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(2))
                .andExpect(jsonPath("$.items[0].name").value("a.dat"));
        mvc.perform(get("/api/v1/files").session(owner.csrf().session()).param("size", "1").param("page", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(file.toString()));
        mvc.perform(get(path).session(owner.csrf().session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.storageKey").doesNotExist());
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).session(other.csrf().session())).andExpect(status().isNotFound());
        mvc.perform(folderWrite(patch(path), other, "{\"name\":\"stolen.dat\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(delete(path).session(owner.csrf().session())).andExpect(status().isForbidden());
        mvc.perform(patch(path).session(owner.csrf().session()).contentType("application/json")
                .content("{\"name\":\"new.dat\"}")).andExpect(status().isForbidden());
        mvc.perform(folderWrite(patch(path), owner, "{\"folderId\":\"" + foreign + "\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(folderWrite(patch(path), owner, "{\"name\":\"renamed.dat\",\"folderId\":\"" + folder + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.folderId").value(folder.toString()));
        mvc.perform(get("/api/v1/files").session(owner.csrf().session()).param("folderId", folder.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].name").value("renamed.dat"));
        mvc.perform(folderWrite(patch(path), owner, "{\"folderId\":null}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("renamed.dat"))
                .andExpect(jsonPath("$.folderId").isEmpty());
        assertArrayEquals(bytes, mvc.perform(get(path + "/download").session(owner.csrf().session()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        createFolder(owner, "blocked", null);
        for (String body : List.of("{}", "{\"unknown\":true}", "{\"name\":null}", "{\"name\":\"../bad\"}",
                "{\"folderId\":123}")) {
            mvc.perform(folderWrite(patch(path), owner, body)).andExpect(status().isBadRequest());
        }
        mvc.perform(folderWrite(patch(path), owner, "{\"name\":\"blocked\"}"))
                .andExpect(status().isConflict());
        mvc.perform(folderWrite(patch(path), owner, "{\"name\":\"a.dat\"}"))
                .andExpect(status().isConflict());
        for (String query : List.of("page=-1", "size=0", "size=101", "folderId=invalid")) {
            mvc.perform(get("/api/v1/files?" + query).session(owner.csrf().session()))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void concurrentFileMovesClaimOnlyOneDestinationName() throws Exception {
        FolderClient owner = folderClient();
        UUID left = createFolder(owner, "left", null);
        UUID right = createFolder(owner, "right", null);
        UUID first = createFile(owner, "same.dat", new byte[] {1}, left);
        UUID second = createFile(owner, "same.dat", new byte[] {2}, right);
        var workers = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            Future<Integer> a = workers.submit(() -> moveFileToRoot(owner, first, ready, start));
            Future<Integer> b = workers.submit(() -> moveFileToRoot(owner, second, ready, start));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            assertEquals(List.of(200, 409), List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS))
                    .stream().sorted().toList());
        } finally {
            start.countDown();
            workers.shutdownNow();
        }
    }

    private static int moveFileToRoot(FolderClient owner, UUID file, CountDownLatch ready, CountDownLatch start)
            throws Exception {
        ready.countDown();
        assertTrue(start.await(5, TimeUnit.SECONDS));
        return mvc.perform(folderWrite(patch("/api/v1/files/" + file), owner, "{\"folderId\":null}"))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void pendingDeletionHidesFileAndRetainsNameAndQuotaUntilRecovery() throws Exception {
        FolderClient owner = folderClient();
        FolderClient other = folderClient();
        UUID folder = createFolder(owner, "parent", null);
        UUID file = createFile(owner, "pending.dat", new byte[] {1, 2, 3}, folder);
        UUID key = storageKey(file);
        String path = "/api/v1/files/" + file;
        mvc.perform(folderWrite(delete(path), other, "")).andExpect(status().isNotFound());
        UploadStorage storage = application.getBean(UploadStorage.class);
        try (var lease = storage.tryLock(key).orElseThrow()) {
            mvc.perform(folderWrite(delete(path), owner, "")).andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("DELETE_PENDING"));
            mvc.perform(get(path).session(owner.csrf().session())).andExpect(status().isNotFound());
            mvc.perform(get(path + "/download").session(owner.csrf().session())).andExpect(status().isNotFound());
            mvc.perform(get("/api/v1/files").param("folderId", folder.toString()).session(owner.csrf().session()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(0));
            mvc.perform(get("/api/v1/folders/" + folder + "/contents").session(owner.csrf().session()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(0));
            mvc.perform(folderWrite(patch(path), owner, "{\"name\":\"other.dat\"}"))
                    .andExpect(status().isNotFound());
            mvc.perform(fileUpload(owner, "pending.dat", new byte[] {4}, folder, false))
                    .andExpect(status().isConflict());
            assertEquals(3, fileUsage(owner.owner()));
            mvc.perform(folderWrite(delete("/api/v1/folders/" + folder), owner, ""))
                    .andExpect(status().isConflict());
        }
        try (Connection connection = dataSource.getConnection()) {
            execute(connection, "UPDATE file_deletions SET retry_after = now() WHERE file_id = ?", file);
        }
        var recovery = application.getBean(DeleteRecovery.class);
        recovery.reconcile();
        recovery.reconcile();
        assertEquals(0, fileUsage(owner.owner()));
        assertThrows(IOException.class, () -> storage.open(key));
        try (Connection connection = dataSource.getConnection();
                var query = connection.prepareStatement("SELECT count(*) FROM activity_logs WHERE resource_id = ? AND action = 'FILE_DELETED'")) {
            query.setObject(1, file);
            try (var result = query.executeQuery()) {
                assertTrue(result.next());
                assertEquals(1, result.getInt(1));
            }
        }
        mvc.perform(folderWrite(delete(path), owner, "")).andExpect(status().isNotFound());
        createFile(owner, "pending.dat", new byte[] {4}, folder);
    }

    @Test
    void deletesFilesWhosePhysicalObjectIsAlreadyMissing() throws Exception {
        FolderClient owner = folderClient();
        UUID file = createFile(owner, "gone.dat", new byte[] {9}, null);
        application.getBean(UploadStorage.class).discard(storageKey(file));
        mvc.perform(folderWrite(delete("/api/v1/files/" + file), owner, "")).andExpect(status().isNoContent());
        assertEquals(0, fileUsage(owner.owner()));
    }

    @Test
    void deletionHandlesAnOpenReaderOnTheNativeFilesystem() throws Exception {
        FolderClient owner = folderClient();
        UUID file = createFile(owner, "open.dat", new byte[] {1, 2, 3}, null);
        UploadStorage storage = application.getBean(UploadStorage.class);
        try (var reader = storage.open(storageKey(file))) {
            assertEquals(1, reader.read());
            int status = mvc.perform(folderWrite(delete("/api/v1/files/" + file), owner, ""))
                    .andReturn().getResponse().getStatus();
            assertTrue(status == 204 || status == 503, "Native sharing rules determine when removal can finish");
            mvc.perform(get("/api/v1/files/" + file).session(owner.csrf().session())).andExpect(status().isNotFound());
        }
        try (Connection connection = dataSource.getConnection()) {
            execute(connection, "UPDATE file_deletions SET retry_after = now() WHERE file_id = ?", file);
        }
        application.getBean(DeleteRecovery.class).reconcile();
        assertEquals(0, fileUsage(owner.owner()));
    }

    @Test
    void deletionIntentMustBelongToTheFileOwner() throws Exception {
        FolderClient owner = folderClient();
        FolderClient other = folderClient();
        UUID file = createFile(owner, "owned.dat", new byte[] {1}, null);
        try (Connection connection = dataSource.getConnection()) {
            assertSqlState("23503", () -> execute(connection,
                    "INSERT INTO file_deletions (file_id, owner_id) VALUES (?, ?)", file, other.owner()));
        }
        mvc.perform(get("/api/v1/files/" + file).session(owner.csrf().session())).andExpect(status().isOk());
    }

    @Test
    void deletionRetriesAfterPhysicalRemovalFailure() throws Exception {
        FolderClient owner = folderClient();
        UUID file = createFile(owner, "retry.dat", new byte[] {9}, null);
        UUID key = storageKey(file);
        application.getBean(UploadStorage.class).discard(key);
        Path object = Files.createDirectory(testStorage.resolve("object-" + key));
        Path blocker = Files.createFile(object.resolve("blocker"));
        mvc.perform(folderWrite(delete("/api/v1/files/" + file), owner, ""))
                .andExpect(status().isServiceUnavailable());
        assertEquals(1, fileUsage(owner.owner()));
        Files.delete(blocker);
        try (Connection connection = dataSource.getConnection()) {
            execute(connection, "UPDATE file_deletions SET retry_after = now() WHERE file_id = ?", file);
        }
        application.getBean(DeleteRecovery.class).reconcile();
        assertEquals(0, fileUsage(owner.owner()));
        assertFalse(Files.exists(object));
    }

    private static UUID createFile(FolderClient owner, String name, byte[] bytes, UUID folder) throws Exception {
        var result = mvc.perform(fileUpload(owner, name, bytes, folder, false)).andExpect(status().isCreated())
                .andReturn().getResponse();
        return UUID.fromString(new JsonMapper().readTree(result.getContentAsString()).get("id").asString());
    }

    @Test
    void dashboardAndUsageAreOwnerScopedAndKeepPendingBytesCharged() throws Exception {
        FolderClient owner = folderClient();
        FolderClient other = folderClient();
        UUID folder = createFolder(owner, "owned", null);
        UUID file = createFile(owner, "visible.dat", new byte[] {1, 2, 3}, folder);
        createFile(other, "private.dat", new byte[8], null);
        for (String endpoint : List.of("/storage/usage", "/dashboard/summary", "/activity")) {
            mvc.perform(get("/api/v1" + endpoint)).andExpect(status().isUnauthorized());
        }
        mvc.perform(get("/api/v1/storage/usage").session(owner.csrf().session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.usedBytes").value(3))
                .andExpect(jsonPath("$.limitBytes").value(10_000_000_000L));
        mvc.perform(get("/api/v1/dashboard/summary").session(owner.csrf().session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fileCount").value(1))
                .andExpect(jsonPath("$.folderCount").value(1)).andExpect(jsonPath("$.usedBytes").value(3));
        try (var lease = application.getBean(UploadStorage.class).tryLock(storageKey(file)).orElseThrow()) {
            mvc.perform(folderWrite(delete("/api/v1/files/" + file), owner, ""))
                    .andExpect(status().isServiceUnavailable());
            mvc.perform(get("/api/v1/dashboard/summary").session(owner.csrf().session()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.fileCount").value(0))
                    .andExpect(jsonPath("$.usedBytes").value(3));
        }
    }

    @Test
    void activityPaginationUsesUuidTiesAndOmitsPrivateDetails() throws Exception {
        FolderClient owner = folderClient();
        FolderClient other = folderClient();
        UUID first = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID second = UUID.fromString("00000000-0000-0000-0000-000000000001");
        try (Connection connection = dataSource.getConnection()) {
            for (UUID id : List.of(first, second, UUID.randomUUID())) {
                UUID account = id.equals(first) || id.equals(second) ? owner.owner() : other.owner();
                execute(connection, """
                        INSERT INTO activity_logs (id,user_id,action,resource_type,details,created_at)
                        VALUES (?,?,'FILE_UPLOADED','FILE','{"password":"private-secret","storageKey":"private-key"}',
                        '2099-01-01T00:00:00Z')
                        """, id, account);
            }
        }
        var result = mvc.perform(get("/api/v1/activity").session(owner.csrf().session()).param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(2))
                .andExpect(jsonPath("$.items[0].id").value(first.toString())).andReturn().getResponse();
        assertFalse(result.getContentAsString().contains("private-secret"));
        assertFalse(result.getContentAsString().contains("private-key"));
        mvc.perform(get("/api/v1/activity").session(owner.csrf().session()).param("size", "1").param("page", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(second.toString()));
        for (String query : List.of("size=0", "size=101", "page=-1", "page=bad")) {
            mvc.perform(get("/api/v1/activity?" + query).session(owner.csrf().session()))
                    .andExpect(status().isBadRequest());
        }
    }

    private static FolderClient adminClient() throws Exception {
        FolderClient admin = folderClient();
        try (Connection connection = dataSource.getConnection()) {
            execute(connection, "UPDATE users SET role = 'ADMIN' WHERE id = ?", admin.owner());
        }
        return admin;
    }

    @Test
    void folderActivityCommitsWithSuccessfulChangesOnly() throws Exception {
        FolderClient owner = folderClient();
        UUID parent = createFolder(owner, "parent", null);
        UUID child = createFolder(owner, "child", parent);
        mvc.perform(folderWrite(post("/api/v1/folders"), owner,
                "{\"name\":\"child\",\"parentId\":\"" + parent + "\"}"))
                .andExpect(status().isConflict());
        mvc.perform(folderWrite(patch("/api/v1/folders/" + child), owner, "{\"name\":\"renamed\"}"))
                .andExpect(status().isOk());
        mvc.perform(folderWrite(patch("/api/v1/folders/" + child), owner, "{\"parentId\":null}"))
                .andExpect(status().isOk());
        mvc.perform(folderWrite(delete("/api/v1/folders/" + child), owner, ""))
                .andExpect(status().isNoContent());
        mvc.perform(folderWrite(delete("/api/v1/folders/" + parent), owner, ""))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/activity").session(owner.csrf().session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(6))
                .andExpect(jsonPath("$.items[0].action").value("FOLDER_DELETED"));
    }

    @Test
    void adminRoutesRequireRoleCsrfAndValidBodiesAndDeactivateExistingSessions() throws Exception {
        FolderClient admin = adminClient();
        FolderClient user = folderClient();
        mvc.perform(folderWrite(patch("/api/v1/admin/users/" + admin.owner()), admin, "{\"isActive\":false}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SELF_DEACTIVATION"));
        String path = "/api/v1/admin/users/" + user.owner();
        mvc.perform(get("/api/v1/admin/users")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/users").session(user.csrf().session())).andExpect(status().isForbidden());
        mvc.perform(folderWrite(patch(path), user, "{\"isActive\":false}"))
                .andExpect(status().isForbidden());
        var listing = mvc.perform(get("/api/v1/admin/users").session(admin.csrf().session()).param("size", "100"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(listing.contains("passwordHash"));
        assertFalse(listing.contains("storageKey"));
        for (String query : List.of("size=0", "size=101", "page=-1", "page=bad")) {
            mvc.perform(get("/api/v1/admin/users?" + query).session(admin.csrf().session()))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(patch(path).session(admin.csrf().session()).contentType("application/json")
                .content("{\"isActive\":false}")).andExpect(status().isForbidden());
        for (String body : List.of("null", "{}", "{\"isActive\":null}", "{\"isActive\":1}",
                "{\"isActive\":true,\"role\":\"ADMIN\"}")) {
            mvc.perform(folderWrite(patch(path), admin, body)).andExpect(status().isBadRequest());
        }
        for (String body : List.of("null", "{}", "{\"limitBytes\":-1}", "{\"limitBytes\":1.2}",
                "{\"limitBytes\":9223372036854775808}", "{\"limitBytes\":null}", "{\"limitBytes\":1,\"x\":0}")) {
            mvc.perform(folderWrite(patch(path + "/quota"), admin, body)).andExpect(status().isBadRequest());
        }
        mvc.perform(folderWrite(patch("/api/v1/admin/users/" + UUID.randomUUID()), admin, "{\"isActive\":false}"))
                .andExpect(status().isNotFound());
        mvc.perform(folderWrite(patch(path + "/quota"), admin, "{\"limitBytes\":5000}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.limitBytes").value(5000));
        mvc.perform(folderWrite(patch(path), admin, "{\"isActive\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.isActive").value(false));
        mvc.perform(get("/api/v1/auth/me").session(user.csrf().session())).andExpect(status().isUnauthorized());
    }

    @Test
    void quotaChangesCountCommittedBytesAndUploadReservations() throws Exception {
        FolderClient admin = adminClient();
        FolderClient user = folderClient();
        createFile(user, "owned.dat", new byte[] {1, 2, 3}, null);
        UUID reservation = UUID.randomUUID();
        try (Connection connection = dataSource.getConnection()) {
            execute(connection, "INSERT INTO upload_reservations(storage_id,owner_id,reserved_bytes) VALUES (?,?,100)",
                    reservation, user.owner());
        }
        String path = "/api/v1/admin/users/" + user.owner() + "/quota";
        mvc.perform(folderWrite(patch(path), admin, "{\"limitBytes\":102}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("QUOTA_IN_USE"));
        mvc.perform(folderWrite(patch(path), admin, "{\"limitBytes\":103}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.limitBytes").value(103));
        try (Connection connection = dataSource.getConnection()) {
            execute(connection, "DELETE FROM upload_reservations WHERE storage_id = ?", reservation);
        }
        mvc.perform(folderWrite(patch(path), admin, "{\"limitBytes\":2}"))
                .andExpect(status().isConflict());
        mvc.perform(folderWrite(patch(path), admin, "{\"limitBytes\":3}"))
                .andExpect(status().isOk());
    }

    @Test
    void opposingAdministratorDeactivationsLeaveOneActiveAdministrator() throws Exception {
        FolderClient first = adminClient();
        FolderClient second = adminClient();
        var workers = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            Future<Integer> firstRequest = workers.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return mvc.perform(folderWrite(patch("/api/v1/admin/users/" + second.owner()), first,
                        "{\"isActive\":false}")).andReturn().getResponse().getStatus();
            });
            Future<Integer> secondRequest = workers.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return mvc.perform(folderWrite(patch("/api/v1/admin/users/" + first.owner()), second,
                        "{\"isActive\":false}")).andReturn().getResponse().getStatus();
            });
            start.countDown();
            var statuses = List.of(firstRequest.get(10, TimeUnit.SECONDS), secondRequest.get(10, TimeUnit.SECONDS));
            assertEquals(1, statuses.stream().filter(status -> status == 200).count());
            assertTrue(statuses.stream().allMatch(status -> status == 200 || status == 401 || status == 403));
        } finally {
            start.countDown();
            workers.shutdownNow();
        }
        try (Connection connection = dataSource.getConnection();
                var query = connection.prepareStatement("SELECT count(*) FROM users WHERE id IN (?, ?) AND is_active")) {
            query.setObject(1, first.owner());
            query.setObject(2, second.owner());
            try (var result = query.executeQuery()) {
                assertTrue(result.next());
                assertEquals(1, result.getInt(1));
            }
        }
    }

    @Test
    void quotaDecreaseAndUploadCannotBothSpendTheSameCapacity() throws Exception {
        FolderClient admin = adminClient();
        FolderClient user = folderClient();
        String path = "/api/v1/admin/users/" + user.owner() + "/quota";
        var workers = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            Future<Integer> upload = workers.submit(() -> uploadAfterSignal(user, "race.dat", ready, start));
            Future<Integer> quota = workers.submit(() -> {
                ready.countDown();
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return mvc.perform(folderWrite(patch(path), admin, "{\"limitBytes\":0}"))
                        .andReturn().getResponse().getStatus();
            });
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            int uploaded = upload.get(10, TimeUnit.SECONDS);
            int updated = quota.get(10, TimeUnit.SECONDS);
            assertTrue(uploaded == 201 && updated == 409 || uploaded == 403 && updated == 200,
                    "Upload and quota admission must serialize");
        } finally {
            start.countDown();
            workers.shutdownNow();
        }
    }

    private static UUID storageKey(UUID file) throws SQLException {
        try (Connection connection = dataSource.getConnection();
                var query = connection.prepareStatement("SELECT storage_key FROM files WHERE id = ?")) {
            query.setObject(1, file);
            try (var result = query.executeQuery()) {
                assertTrue(result.next());
                return UUID.fromString(result.getString(1));
            }
        }
    }

    private static long fileUsage(UUID owner) throws SQLException {
        try (Connection connection = dataSource.getConnection();
                var query = connection.prepareStatement("SELECT COALESCE(sum(size_bytes),0) FROM files WHERE owner_id = ?")) {
            query.setObject(1, owner);
            try (var result = query.executeQuery()) {
                assertTrue(result.next());
                return result.getLong(1);
            }
        }
    }

    private static int uploadAfterSignal(FolderClient owner, String name, CountDownLatch ready, CountDownLatch start)
            throws Exception {
        ready.countDown();
        assertTrue(start.await(5, TimeUnit.SECONDS));
        return mvc.perform(fileUpload(owner, name, new byte[1700], null, false)).andReturn().getResponse().getStatus();
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder fileUpload(
            FolderClient client, String name, byte[] bytes, UUID folder, boolean trailingFolder) {
        return post("/api/v1/files").session(client.csrf().session()).header(client.csrf().header(), client.csrf().token())
                .contentType(MULTIPART).content(multipart(name, bytes, folder, trailingFolder));
    }

    private static byte[] multipart(String name, byte[] file, UUID folder, boolean trailingFolder) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        String folderPart = "--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"folderId\"\r\n\r\n"
                + folder + "\r\n";
        if (folder != null && !trailingFolder) {
            body.writeBytes(folderPart.getBytes(StandardCharsets.US_ASCII));
        }
        body.writeBytes(("--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                + name + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        body.writeBytes(file);
        body.writeBytes("\r\n".getBytes(StandardCharsets.US_ASCII));
        if (folder != null && trailingFolder) {
            body.writeBytes(folderPart.getBytes(StandardCharsets.US_ASCII));
        }
        body.writeBytes(("--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.US_ASCII));
        return body.toByteArray();
    }

    private static HttpRequest.Builder httpRequest(URI base, String path) {
        return HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(10));
    }

    private static String sessionCookie(HttpResponse<?> response) {
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private static void assertNoUploadReservations(UUID owner) throws SQLException {
        assertEquals(0, uploadReservationCount(owner));
    }

    private static int uploadReservationCount(UUID owner) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement query = connection.prepareStatement(
                     "SELECT COUNT(*) FROM upload_reservations WHERE owner_id = ?")) {
            query.setObject(1, owner);
            try (ResultSet result = query.executeQuery()) {
                assertTrue(result.next());
                return result.getInt(1);
            }
        }
    }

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
            Flyway upgrade = Flyway.configure().dataSource(dataSource).schemas("upgrade_test").target("2").load();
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
            assertEquals(List.of("1", "2", "3", "4"), versions);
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

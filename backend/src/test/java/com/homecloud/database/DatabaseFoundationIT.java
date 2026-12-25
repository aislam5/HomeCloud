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

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseFoundationIT {
    private static final String TEST_ROLE = "homecloud_test";
    private static ConfigurableApplicationContext application;
    private static DataSource dataSource;

    @BeforeAll
    static void migrateAndRestart() throws SQLException {
        String url = requireEnvironment("HOMECLOUD_TEST_DB_URL");
        String password = requireEnvironment("HOMECLOUD_TEST_DB_PASSWORD");
        if (!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/homecloud_test")) {
            throw new IllegalArgumentException(
                    "HOMECLOUD_TEST_DB_URL must name the disposable homecloud_test database on 127.0.0.1");
        }

        requireFreshDatabase(url, password);
        try (ConfigurableApplicationContext initial = start(url, password)) {
            assertMigrations(testPool(initial, url));
        }
        application = start(url, password);
        dataSource = testPool(application, url);
        assertMigrations(dataSource);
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

    private static ConfigurableApplicationContext start(String url, String password) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().addFirst(new MapPropertySource("disposablePostgres", Map.of(
                "spring.config.location", "classpath:/application.properties",
                "HOMECLOUD_DB_URL", url,
                "HOMECLOUD_DB_USER", TEST_ROLE,
                "HOMECLOUD_DB_PASSWORD", password)));
        return new SpringApplicationBuilder(HomeCloudApplication.class)
                .web(WebApplicationType.NONE)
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

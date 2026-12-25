package com.homecloud.database;

import com.homecloud.HomeCloudApplication;
import com.homecloud.activity.ActivityLog;
import com.homecloud.files.StoredFile;
import com.homecloud.folders.Folder;
import com.homecloud.storage.StorageQuota;
import com.homecloud.users.UserAccount;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.postgresql.ds.PGSimpleDataSource;
import org.postgresql.util.PSQLException;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseFoundationIT {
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

        try (ConfigurableApplicationContext initial = start(url, password);
             Connection connection = initial.getBean(DataSource.class).getConnection()) {
            assertEquals(1, migrationCount(connection));
        }
        application = start(url, password);
        dataSource = application.getBean(DataSource.class);
        try (Connection connection = dataSource.getConnection()) {
            assertEquals(1, migrationCount(connection));
        }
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
        PGSimpleDataSource testDataSource = new PGSimpleDataSource();
        testDataSource.setURL(url);
        testDataSource.setUser("homecloud_test");
        testDataSource.setPassword(password);
        return new SpringApplicationBuilder(HomeCloudApplication.class)
                .web(WebApplicationType.NONE)
                .environment(environment)
                .properties("spring.config.location=classpath:/application.properties")
                .initializers(context -> {
                    context.getBeanFactory().registerSingleton("dataSource", testDataSource);
                    Map<String, Object> settings = Map.ofEntries(
                            Map.entry("spring.flyway.enabled", true),
                            Map.entry("spring.flyway.clean-disabled", true),
                            Map.entry("spring.jpa.hibernate.ddl-auto", "validate"));
                    context.getEnvironment().getPropertySources().addFirst(
                            new MapPropertySource("disposablePostgres", settings));
                })
                .run();
    }

    @Test
    void roundTripsAllFiveTablesThroughJpa() {
        UUID owner = UUID.randomUUID();
        UUID folder = UUID.randomUUID();
        UUID file = UUID.randomUUID();
        UUID quota = UUID.randomUUID();
        UUID activity = UUID.randomUUID();
        Instant writtenAt = Instant.parse("2026-01-01T02:03:04.123456Z");
        Map<String, Object> details = Map.of("mime", "image/jpeg");

        try (EntityManager entityManager = application.getBean(EntityManagerFactory.class).createEntityManager()) {
            entityManager.getTransaction().begin();
            entityManager.persist(new UserAccount(owner, owner.toString(), owner + "@example.invalid",
                    "test fixture", UserAccount.Role.ADMIN, true, writtenAt, writtenAt));
            entityManager.persist(new Folder(folder, owner, null, "photos", writtenAt, writtenAt));
            entityManager.persist(new StoredFile(file, owner, folder, "photo.jpg", UUID.randomUUID().toString(),
                    "image/jpeg", 5, writtenAt, writtenAt));
            entityManager.persist(new StorageQuota(quota, owner, 50, writtenAt));
            entityManager.persist(new ActivityLog(activity, owner, "upload", "file", file, details, writtenAt));
            entityManager.flush();
            entityManager.clear();
            assertEquals(UserAccount.Role.ADMIN, select(entityManager, "UserAccount", "role", owner, UserAccount.Role.class));
            assertTrue(select(entityManager, "UserAccount", "active", owner, Boolean.class));
            assertEquals(writtenAt, select(entityManager, "UserAccount", "createdAt", owner, Instant.class));
            assertNull(select(entityManager, "Folder", "parentId", folder, UUID.class));
            assertEquals(folder, select(entityManager, "StoredFile", "folderId", file, UUID.class));
            assertEquals(5L, select(entityManager, "StoredFile", "sizeBytes", file, Long.class));
            assertEquals(50L, select(entityManager, "StorageQuota", "limitBytes", quota, Long.class));
            assertEquals(details, select(entityManager, "ActivityLog", "details", activity, Map.class));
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
            assertSqlState("23514", () -> insertFolder(connection, owner, null, ".."));
            assertSqlState("23514", () -> insertFolder(connection, owner, null, "c1\u0085control"));
            assertSqlState("23514", () -> insertFile(connection, owner, null, "a/b", "traversal", 0));
            assertSqlState("23514", () -> insertFile(connection, owner, null, "c0\tcontrol", "c0", 0));
            assertSqlState("23514", () -> insertFile(connection, owner, null, "c1\u009Fcontrol", "c1", 0));
            assertSqlState("23514", () -> insertFile(connection, owner, null, "negative", "negative", -1));
            UUID parent = insertFolder(connection, owner, null, "parent");
            assertSqlState("23514", () -> execute(connection, "UPDATE folders SET parent_id = ? WHERE id = ?", parent, parent));

            String key = UUID.randomUUID().toString();
            UUID file = insertFile(connection, owner, null, "delete me", key, 0);
            assertSqlState("23505", () -> insertFile(connection, other, null, "duplicate key", key, 0));
            execute(connection, "INSERT INTO activity_logs VALUES (?, ?, 'delete', 'file', ?, null, now())",
                    UUID.randomUUID(), owner, file);
            execute(connection, "DELETE FROM files WHERE id = ?", file);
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
            execute(connection, "SET statement_timeout TO '4s'");
            ready.countDown();
            assertTrue(start.await(5, TimeUnit.SECONDS));
            insertFolder(connection, owner, null, "racing");
            return "inserted";
        } catch (PSQLException failure) {
            return failure.getSQLState();
        }
    }

    private static int migrationCount(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT count(*) FROM flyway_schema_history WHERE version = '1' AND success
                """); ResultSet result = statement.executeQuery()) {
            result.next();
            return result.getInt(1);
        }
    }

    private static <T> T select(EntityManager manager, String entity, String property, UUID id, Class<T> type) {
        return manager.createQuery("select item." + property + " from " + entity + " item where item.id = :id", type)
                .setParameter("id", id).getSingleResult();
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

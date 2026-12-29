package com.homecloud.config;

import java.nio.file.Path;
import java.nio.file.Files;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProductionConfigurationTest {
    @TempDir Path directory;

    private MockEnvironment settings() {
        return new MockEnvironment().withProperty("server.address", "127.0.0.1")
                .withProperty("server.forward-headers-strategy", "none")
                .withProperty("server.servlet.session.cookie.secure", "true")
                .withProperty("server.servlet.session.cookie.http-only", "true")
                .withProperty("server.servlet.session.cookie.same-site", "lax")
                .withProperty("server.servlet.session.tracking-modes", "cookie")
                .withProperty("spring.servlet.multipart.enabled", "false")
                .withProperty("spring.jpa.hibernate.ddl-auto", "validate")
                .withProperty("spring.web.resources.static-locations", "classpath:/static/")
                .withProperty("spring.datasource.url", "jdbc:postgresql://127.0.0.1:55499/homecloud_prod")
                .withProperty("spring.datasource.username", "homecloud_prod")
                .withProperty("spring.datasource.password", "isolated-test-password")
                .withProperty("homecloud.storage.root", directory.resolve("private-storage").toString());
    }

    @Test void acceptsExplicitPrivateProductionSettings() {
        assertDoesNotThrow(() -> ProductionConfiguration.validate(settings()));
        assertDoesNotThrow(() -> ProductionConfiguration.validate(settings().withProperty("server.servlet.session.cookie.same-site", "strict")));
        for (String port : new String[] {"", ":1", ":65535"}) {
            assertDoesNotThrow(() -> ProductionConfiguration.validate(settings().withProperty("spring.datasource.url",
                    "jdbc:postgresql://127.0.0.1" + port + "/homecloud_prod")));
        }
    }

    @Test void rejectsUnsafeEffectiveOverrides() {
        String[][] overrides = {{"server.address", "0.0.0.0"},
                {"server.forward-headers-strategy", "framework"},
                {"server.servlet.session.cookie.secure", "false"},
                {"server.servlet.session.cookie.http-only", "false"},
                {"server.servlet.session.cookie.same-site", "none"},
                {"server.servlet.session.cookie.same-site", ""},
                {"server.servlet.session.tracking-modes", "url"},
                {"server.servlet.session.tracking-modes", "cookie,url"},
                {"spring.servlet.multipart.enabled", "true"},
                {"spring.jpa.hibernate.ddl-auto", "update"},
                {"spring.web.resources.static-locations", "file:/"},
                {"spring.datasource.url", "jdbc:postgresql://127.0.0.1/homecloud_dev"},
                {"spring.datasource.url", "jdbc:postgresql://example.com/homecloud_prod"},
                {"spring.datasource.url", "jdbc:postgresql://127.0.0.1/homecloud_prod?user=postgres"},
                {"spring.datasource.url", "jdbc:postgresql://127.0.0.1:5432"},
                {"spring.datasource.url", "jdbc:postgresql://127.0.0.1:5432/"},
                {"spring.datasource.url", "jdbc:postgresql://127.0.0.1:0/homecloud_prod"},
                {"spring.datasource.url", "jdbc:postgresql://127.0.0.1:65536/homecloud_prod"},
                {"spring.datasource.url", "jdbc:postgresql://[invalid"},
                {"spring.datasource.username", "postgres"},
                {"spring.datasource.password", "            "},
                {"spring.datasource.password", "short"}, {"homecloud.storage.root", "storage"},
                {"homecloud.storage.root", "\\\\host\\share\\storage"}};
        for (String[] override : overrides) {
            assertThrows(IllegalStateException.class,
                    () -> ProductionConfiguration.validate(settings().withProperty(override[0], override[1])), override[0]);
        }
    }

    @Test @EnabledOnOs(OS.WINDOWS)
    void rejectsWindowsJunctionAncestorsIncludingMissingStorageTail() throws Exception {
        Path target = Files.createDirectory(directory.resolve("checkout"));
        Files.createDirectory(target.resolve(".git"));
        Path junction = directory.resolve("junction");
        Process process = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J", junction.toString(), target.toString())
                .redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        org.junit.jupiter.api.Assertions.assertEquals(0, process.waitFor(), output);
        try {
            for (Path storage : new Path[] {junction, junction.resolve("missing").resolve("storage")}) {
                assertThrows(IllegalStateException.class, () -> ProductionConfiguration.validate(settings()
                        .withProperty("homecloud.storage.root", storage.toString())));
            }
            Files.delete(target.resolve(".git"));
            assertThrows(IllegalStateException.class, () -> ProductionConfiguration.validate(settings()
                    .withProperty("homecloud.storage.root", junction.resolve("storage").toString())));
        } finally {
            Files.delete(junction);
        }
    }

    @Test void rejectsDevelopmentProfileAndGitStorage() throws Exception {
        MockEnvironment mixed = settings();
        mixed.setActiveProfiles("production", "local-dev");
        assertThrows(IllegalStateException.class, () -> ProductionConfiguration.validate(mixed));
        java.nio.file.Files.createDirectory(directory.resolve(".git"));
        assertThrows(IllegalStateException.class, () -> ProductionConfiguration.validate(settings()));
    }

    @Test void rejectsBeforeDatasourceSingletonCreation() {
        var created = new java.util.concurrent.atomic.AtomicBoolean();
        try (var context = new AnnotationConfigApplicationContext()) {
            MockEnvironment unsafe = settings().withProperty("spring.datasource.username", "homecloud_dev");
            unsafe.setActiveProfiles("production");
            context.setEnvironment(unsafe);
            context.register(ProductionConfiguration.class);
            context.registerBean("dataSource", Object.class, () -> { created.set(true); return new Object(); });
            assertThrows(IllegalStateException.class, context::refresh);
            org.junit.jupiter.api.Assertions.assertFalse(created.get());
        }
    }
}

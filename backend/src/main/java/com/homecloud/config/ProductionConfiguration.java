package com.homecloud.config;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/** Reject unsafe effective settings before datasource or storage beans can start. */
@Configuration(proxyBeanMethods = false)
@Profile("production")
class ProductionConfiguration {
    private static final Set<String> RESERVED = Set.of("postgres", "homecloud_dev", "homecloud_test", "homecloud_e2e");

    @Bean
    static BeanFactoryPostProcessor productionSafety(Environment environment) {
        return factory -> validate(environment);
    }

    static void validate(Environment env) {
        require(!Arrays.asList(env.getActiveProfiles()).contains("local-dev"), "Production cannot use local-dev.");
        require("127.0.0.1".equals(env.getProperty("server.address")), "Production must bind to IPv4 loopback.");
        require("none".equals(env.getProperty("server.forward-headers-strategy")), "Forwarded headers must remain disabled.");
        require("true".equals(env.getProperty("server.servlet.session.cookie.secure")), "Production requires Secure cookies.");
        require("true".equals(env.getProperty("server.servlet.session.cookie.http-only")), "Production requires HttpOnly cookies.");
        require("validate".equals(env.getProperty("spring.jpa.hibernate.ddl-auto")), "Production requires schema validation.");
        require("classpath:/static/".equals(env.getProperty("spring.web.resources.static-locations")), "Only packaged public assets may be served.");
        String url = env.getRequiredProperty("spring.datasource.url");
        require(url.startsWith("jdbc:postgresql://"), "Production requires an explicit PostgreSQL URL.");
        URI database = URI.create(url.substring(5));
        require("127.0.0.1".equals(database.getHost()) && database.getUserInfo() == null
                && database.getQuery() == null && database.getFragment() == null,
                "Production database must use loopback without URL credentials or options.");
        String name = database.getPath().substring(1);
        require(name.matches("[a-z][a-z0-9_]*") && !RESERVED.contains(name), "Use a dedicated production database.");
        String user = env.getRequiredProperty("spring.datasource.username");
        require(user.matches("[a-z][a-z0-9_]*") && !RESERVED.contains(user), "Use a dedicated production database role.");
        require(env.getRequiredProperty("spring.datasource.password").length() >= 12, "Use a separate production password of at least 12 characters.");
        Path storage = Path.of(env.getRequiredProperty("homecloud.storage.root"));
        require(storage.isAbsolute() && storage.normalize().getParent() != null, "Production storage must be an absolute dedicated directory.");
        for (Path ancestor = storage.toAbsolutePath().normalize(); ancestor != null; ancestor = ancestor.getParent()) {
            require(!Files.exists(ancestor.resolve(".git")) && !Files.isSymbolicLink(ancestor),
                    "Production storage must be outside Git and symbolic links.");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) { throw new IllegalStateException(message); }
    }
}

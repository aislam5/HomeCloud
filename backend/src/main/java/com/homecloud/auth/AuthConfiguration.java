package com.homecloud.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AuthConfiguration {
    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    AuthenticationManager authenticationManager(AccountService accounts) {
        return request -> authentication(accounts.authenticate(request.getName(), request.getCredentials().toString()));
    }

    @Bean
    HttpSessionSecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    HttpSessionCsrfTokenRepository csrfTokenRepository() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    SessionAuthenticationStrategy sessionAuthenticationStrategy(HttpSessionCsrfTokenRepository csrfTokens) {
        return new CompositeSessionAuthenticationStrategy(List.of(new ChangeSessionIdAuthenticationStrategy(),
                new CsrfAuthenticationStrategy(csrfTokens)));
    }

    @Bean
    AuthRateLimit authRateLimit() {
        return new AuthRateLimit(Clock.systemUTC());
    }

    @Bean
    SecurityFilterChain authFilterChain(HttpSecurity http, AccountService accounts,
            HttpSessionCsrfTokenRepository csrfTokens, HttpSessionSecurityContextRepository securityContexts)
            throws Exception {
        return http.csrf(csrf -> csrf.csrfTokenRepository(csrfTokens)
                        .csrfTokenRequestHandler(new UploadCsrfHandler()))
                .securityContext(context -> context.securityContextRepository(securityContexts))
                .requestCache(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, failure) -> AuthResponses.writeUnauthorized(response))
                        .accessDeniedHandler((request, response, failure) -> AuthResponses.writeForbidden(response)))
                .authorizeHttpRequests(rules -> rules
                        .requestMatchers(HttpMethod.GET, "/", "/index.html", "/assets/**").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/", "/index.html", "/assets/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/health", "/api/v1/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/api/v1/health").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/me").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/logout").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/folders", "/api/v1/folders/{id}",
                                "/api/v1/folders/{id}/contents").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/folders").authenticated()
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/folders/{id}").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/folders/{id}").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/files").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/files", "/api/v1/files/{id}").authenticated()
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/files/{id}").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/files/{id}").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/dashboard/summary", "/api/v1/storage/usage",
                                "/api/v1/activity").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/admin/users").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/admin/users/{id}",
                                "/api/v1/admin/users/{id}/quota").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/files/{id}/download").authenticated()
                        .anyRequest().denyAll())
                .addFilterBefore(new SessionlessCsrfFilter(), CsrfFilter.class)
                .addFilterBefore(new ActiveAccountFilter(accounts), AnonymousAuthenticationFilter.class)
                .build();
    }

    private static final class UploadCsrfHandler implements CsrfTokenRequestHandler {
        private final XorCsrfTokenRequestAttributeHandler delegate = new XorCsrfTokenRequestAttributeHandler();

        @Override
        public void handle(HttpServletRequest request, HttpServletResponse response, Supplier<CsrfToken> token) {
            delegate.handle(request, response, token);
        }

        @Override
        public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken token) {
            // Do not ask the servlet container to parse upload parameters while checking CSRF.
            if (request.getMethod().equals("POST")
                    && request.getRequestURI().equals(request.getContextPath() + "/api/v1/files")
                    && request.getHeader(token.getHeaderName()) == null) {
                return null;
            }
            return delegate.resolveCsrfTokenValue(request, token);
        }
    }

    @Bean
    SmartInitializingSingleton initialAdmin(Environment environment, AccountService accounts) {
        return () -> {
            String username = environment.getProperty("HOMECLOUD_ADMIN_USERNAME");
            String email = environment.getProperty("HOMECLOUD_ADMIN_EMAIL");
            String password = environment.getProperty("HOMECLOUD_ADMIN_PASSWORD");
            if (username != null || email != null || password != null) {
                if (username == null || email == null || password == null) {
                    throw new IllegalStateException("Set all three initial admin settings together.");
                }
                accounts.provisionAdmin(username, email, password);
            }
        };
    }

    private static Authentication authentication(AccountPrincipal account) {
        return UsernamePasswordAuthenticationToken.authenticated(account, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + account.role().name())));
    }

    private static final class SessionlessCsrfFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (CsrfFilter.DEFAULT_CSRF_MATCHER.matches(request) && request.getSession(false) == null) {
                AuthResponses.writeForbidden(response);
                return;
            }
            chain.doFilter(request, response);
        }
    }

    private static final class ActiveAccountFilter extends OncePerRequestFilter {
        private final AccountService accounts;

        private ActiveAccountFilter(AccountService accounts) {
            this.accounts = accounts;
        }

        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            return request.getRequestURI().equals(request.getContextPath() + "/api/v1/health");
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            Authentication existing = SecurityContextHolder.getContext().getAuthentication();
            if (existing != null && existing.getPrincipal() instanceof AccountPrincipal principal) {
                var current = accounts.activeAccount(principal.id());
                if (current.isEmpty()) {
                    new SecurityContextLogoutHandler().logout(request, response, existing);
                } else if (!principal.equals(current.get())) {
                    SecurityContext fresh = SecurityContextHolder.createEmptyContext();
                    fresh.setAuthentication(authentication(current.get()));
                    SecurityContextHolder.setContext(fresh);
                }
            }
            chain.doFilter(request, response);
        }
    }
}

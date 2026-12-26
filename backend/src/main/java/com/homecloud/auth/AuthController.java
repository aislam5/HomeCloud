package com.homecloud.auth;

import com.homecloud.users.UserAccount;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping("/api/v1/auth")
class AuthController {
    private static final int ANONYMOUS_IDLE_SECONDS = 60;
    private static final String AUTHENTICATED_IDLE_ATTRIBUTE = AuthController.class.getName() + ".idleSeconds";
    private final AccountService accounts;
    private final AuthenticationManager authenticationManager;
    private final SessionAuthenticationStrategy sessions;
    private final HttpSessionSecurityContextRepository securityContexts;
    private final AuthRateLimit rateLimit;

    AuthController(AccountService accounts, AuthenticationManager authenticationManager,
            SessionAuthenticationStrategy sessions, HttpSessionSecurityContextRepository securityContexts,
            AuthRateLimit rateLimit) {
        this.accounts = accounts;
        this.authenticationManager = authenticationManager;
        this.sessions = sessions;
        this.securityContexts = securityContexts;
        this.rateLimit = rateLimit;
    }

    @GetMapping("/csrf")
    ResponseEntity<CsrfResponse> csrf(CsrfToken token, HttpServletRequest request) {
        boolean bootstrap = request.getSession(false) == null;
        if (bootstrap) {
            rateLimit.bootstrapCsrf(request.getRemoteAddr());
        }
        var body = new CsrfResponse(token.getHeaderName(), token.getToken());
        if (bootstrap) {
            var session = request.getSession(false);
            int currentTimeout = session.getMaxInactiveInterval();
            session.setAttribute(AUTHENTICATED_IDLE_ATTRIBUTE, currentTimeout);
            session.setMaxInactiveInterval(currentTimeout <= 0
                    ? ANONYMOUS_IDLE_SECONDS : Math.min(currentTimeout, ANONYMOUS_IDLE_SECONDS));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    @PostMapping(path = "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<UserResponse> register(@RequestBody Registration request, HttpServletRequest servletRequest) {
        rateLimit.register(servletRequest.getRemoteAddr());
        var account = accounts.register(request.username(), request.email(), request.password());
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(UserResponse.from(account));
    }

    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<UserResponse> login(@RequestBody Login input, HttpServletRequest request, HttpServletResponse response) {
        rateLimit.loginPeer(request.getRemoteAddr());
        String username;
        String password;
        try {
            username = AccountInput.username(input.username());
            password = AccountInput.password(input.password());
        } catch (AuthError failure) {
            throw new BadCredentialsException("Invalid username or password.");
        }
        rateLimit.loginAccount(request.getRemoteAddr(), username);
        Authentication authentication = authenticationManager.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(username, password));
        sessions.onAuthentication(authentication, request, response);
        var session = request.getSession(false);
        if (session != null && session.getAttribute(AUTHENTICATED_IDLE_ATTRIBUTE) instanceof Integer idleSeconds) {
            session.setMaxInactiveInterval(idleSeconds);
            session.removeAttribute(AUTHENTICATED_IDLE_ATTRIBUTE);
        }
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContexts.saveContext(context, request, response);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(UserResponse.from((AccountPrincipal) authentication.getPrincipal()));
    }

    @GetMapping("/me")
    ResponseEntity<UserResponse> me(@AuthenticationPrincipal AccountPrincipal account) {
        if (account == null) {
            throw AuthError.unauthenticated();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(UserResponse.from(account));
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(Authentication authentication, HttpServletRequest request, HttpServletResponse response) {
        new SecurityContextLogoutHandler().logout(request, response, authentication);
        return ResponseEntity.noContent().build();
    }

    record Registration(String username, String email, String password) {
    }

    record Login(String username, String password) {
    }

    record CsrfResponse(String headerName, String token) {
    }

    record UserResponse(UUID id, String username, String email, UserAccount.Role role) {
        static UserResponse from(AccountPrincipal account) {
            return new UserResponse(account.id(), account.username(), account.email(), account.role());
        }
    }
}

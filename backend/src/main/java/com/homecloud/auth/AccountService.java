package com.homecloud.auth;

import com.homecloud.storage.StorageQuota;
import com.homecloud.storage.StorageQuotaRepository;
import com.homecloud.users.UserAccount;
import com.homecloud.users.UserAccountRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AccountService {
    private static final long DEFAULT_QUOTA_BYTES = 10_000_000_000L;

    private final UserAccountRepository users;
    private final StorageQuotaRepository quotas;
    private final PasswordEncoder passwords;
    private final EntityManager entityManager;
    private final TransactionTemplate transactions;
    private final String unknownAccountHash;

    AccountService(UserAccountRepository users, StorageQuotaRepository quotas, PasswordEncoder passwords,
            EntityManager entityManager, PlatformTransactionManager transactionManager) {
        this.users = users;
        this.quotas = quotas;
        this.passwords = passwords;
        this.entityManager = entityManager;
        this.transactions = new TransactionTemplate(transactionManager);
        this.unknownAccountHash = passwords.encode(UUID.randomUUID().toString());
    }

    AccountPrincipal register(String rawUsername, String rawEmail, String password) {
        String username = AccountInput.username(rawUsername);
        String email = AccountInput.email(rawEmail);
        String passwordHash = passwords.encode(AccountInput.password(password));
        return transactions.execute(status -> create(username, email, passwordHash, UserAccount.Role.USER));
    }

    AccountPrincipal authenticate(String username, String password) {
        Optional<UserAccount> result = users.findByUsername(username);
        String storedHash = result.map(UserAccount::getPasswordHash).orElse(unknownAccountHash);
        boolean matches = passwords.matches(password, storedHash);
        if (!matches || result.isEmpty() || !result.get().isActive()) {
            throw new BadCredentialsException("Invalid username or password.");
        }
        return AccountPrincipal.from(result.get());
    }

    Optional<AccountPrincipal> activeAccount(UUID id) {
        return users.findById(id).filter(UserAccount::isActive).map(AccountPrincipal::from);
    }

    void provisionAdmin(String rawUsername, String rawEmail, String rawPassword) {
        String username = AccountInput.username(rawUsername);
        String email = AccountInput.email(rawEmail);
        String passwordHash = passwords.encode(AccountInput.password(rawPassword));
        transactions.executeWithoutResult(status -> createFirstAdmin(username, email, passwordHash));
    }

    private void createFirstAdmin(String username, String email, String passwordHash) {
        // Serialize provisioning and exclude account inserts while checking the first-admin invariant.
        entityManager.createNativeQuery("LOCK TABLE users IN SHARE ROW EXCLUSIVE MODE").executeUpdate();
        Optional<UserAccount> existing = users.findByUsername(username);
        if (existing.isPresent() && existing.get().getRole() == UserAccount.Role.ADMIN
                && existing.get().getEmail().equals(email)) {
            return;
        }
        if (existing.isPresent() || users.existsByEmail(email) || users.existsByRole(UserAccount.Role.ADMIN)) {
            throw new IllegalStateException("Initial admin configuration conflicts with an existing account.");
        }
        create(username, email, passwordHash, UserAccount.Role.ADMIN);
    }

    private AccountPrincipal create(String username, String email, String passwordHash, UserAccount.Role role) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        UserAccount account = new UserAccount(id, username, email, passwordHash, role, true, now, now);
        users.saveAndFlush(account);
        quotas.save(new StorageQuota(UUID.randomUUID(), id, DEFAULT_QUOTA_BYTES, now));
        return AccountPrincipal.from(account);
    }
}

package kg.abfit.service;

import kg.abfit.repo.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

/**
 * ТЗ 7.1: после 5 неверных попыток вход блокируется на 15 минут.
 * Значения берутся из настроек (app.security.*).
 */
@Service
public class LoginAttemptService {

    private final UserRepository users;
    private final int maxAttempts;
    private final long lockMinutes;

    public LoginAttemptService(UserRepository users,
                               @Value("${app.security.max-failed-attempts}") int maxAttempts,
                               @Value("${app.security.lock-minutes}") long lockMinutes) {
        this.users = users;
        this.maxAttempts = maxAttempts;
        this.lockMinutes = lockMinutes;
    }

    @EventListener
    @Transactional
    public void onBadCredentials(AuthenticationFailureBadCredentialsEvent event) {
        String email = event.getAuthentication().getName();
        if (email == null) {
            return;
        }
        users.findByEmailIgnoreCase(email.trim().toLowerCase(Locale.ROOT)).ifPresent(u -> {
            int attempts = u.getFailedAttempts() + 1;
            if (attempts >= maxAttempts) {
                u.setLockUntil(Instant.now().plus(Duration.ofMinutes(lockMinutes)));
                u.setFailedAttempts(0);
            } else {
                u.setFailedAttempts(attempts);
            }
        });
    }

    @EventListener
    @Transactional
    public void onSuccess(AuthenticationSuccessEvent event) {
        String email = event.getAuthentication().getName();
        if (email == null) {
            return;
        }
        users.findByEmailIgnoreCase(email.trim().toLowerCase(Locale.ROOT)).ifPresent(u -> {
            if (u.getFailedAttempts() != 0 || u.getLockUntil() != null) {
                u.setFailedAttempts(0);
                u.setLockUntil(null);
            }
        });
    }

    public long getLockMinutes() {
        return lockMinutes;
    }
}

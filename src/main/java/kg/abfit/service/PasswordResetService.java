package kg.abfit.service;

import kg.abfit.domain.PasswordResetToken;
import kg.abfit.domain.User;
import kg.abfit.repo.PasswordResetTokenRepository;
import kg.abfit.repo.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Восстановление пароля по email (ТЗ 4.1). Ответ на запрос всегда одинаков, существует email или нет (нельзя
 * узнать, кто зарегистрирован). Ссылка одноразовая, живёт {@code app.security.reset-minutes} минут, в базе хранится
 * только хэш. После смены пароля снимается блокировка входа после неверных попыток. Заблокированному администратором
 * пользователю письмо не отправляется.
 */
@Service
public class PasswordResetService {

    /** Те же требования к паролю, что при регистрации: 8–64 символа, буква и цифра. */
    private static final Pattern PASSWORD = Pattern.compile("^(?=.*\\p{L})(?=.*\\d).{8,64}$");
    private static final Duration THROTTLE = Duration.ofMinutes(2);
    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);

    private final PasswordResetTokenRepository tokens;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final EmailSender email;
    private final AuditService audit;
    private final String baseUrl;
    private final long validMinutes;
    private final SecureRandom random = new SecureRandom();

    public PasswordResetService(PasswordResetTokenRepository tokens, UserRepository users, PasswordEncoder encoder,
                                EmailSender email, AuditService audit,
                                @Value("${app.base-url:http://localhost:8080}") String baseUrl,
                                @Value("${app.security.reset-minutes:60}") long validMinutes) {
        this.tokens = tokens;
        this.users = users;
        this.encoder = encoder;
        this.email = email;
        this.audit = audit;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.validMinutes = validMinutes;
    }

    /** Создаёт ссылку и отправляет письмо. Возвращает ссылку (для тестов), если письмо создано, иначе empty. */
    @Transactional
    public Optional<String> request(String emailAddress) {
        if (emailAddress == null || emailAddress.isBlank()) {
            return Optional.empty();
        }
        Optional<User> found = users.findByEmailIgnoreCase(emailAddress.trim());
        if (found.isEmpty() || found.get().isBlocked()) {
            return Optional.empty();
        }
        User user = found.get();
        if (tokens.existsByUserIdAndCreatedAtAfter(user.getId(), Instant.now().minus(THROTTLE))) {
            return Optional.empty();
        }
        tokens.deleteByUser(user.getId());
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        PasswordResetToken t = new PasswordResetToken();
        t.setUser(user);
        t.setTokenHash(hash(token));
        t.setExpiresAt(Instant.now().plus(Duration.ofMinutes(validMinutes)));
        tokens.save(t);
        String link = baseUrl + "/reset-password?token=" + token;
        audit.log(null, "PASSWORD_RESET_REQUEST", user.getEmail());
        String text = "Вы запросили восстановление пароля в фитнес-клубе ABFit.\n\nСсылка действует " + validMinutes
                + " минут и работает один раз:\n" + link + "\n\nЕсли это были не вы, просто проигнорируйте письмо.";
        if (email.enabled()) {
            try {
                email.send(user.getEmail(), "ABFit: восстановление пароля", text);
            } catch (RuntimeException e) {
                log.warn("Письмо для восстановления пароля не отправлено: {}", e.getMessage());
            }
        } else {
            // без почтового сервера (разработка) ссылку можно взять из журнала приложения
            log.info("[DEV] Почта не настроена. Ссылка восстановления пароля для {}: {}", user.getEmail(), link);
        }
        return Optional.of(link);
    }

    /** Ссылка действительна: токен существует, не использован и не просрочен. */
    @Transactional(readOnly = true)
    public boolean isValid(String token) {
        return find(token).isPresent();
    }

    /**
     * Устанавливает новый пароль по ссылке. Неверная или просроченная ссылка —
     * {@code reset.error.invalid}, слабый пароль — {@code password.invalid}, не совпали — {@code password.mismatch}.
     */
    @Transactional
    public void reset(String token, String password, String confirm) {
        PasswordResetToken t = find(token).orElseThrow(() -> new BusinessException("reset.error.invalid"));
        if (password == null || !PASSWORD.matcher(password).matches()
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BusinessException("password.invalid");
        }
        if (!password.equals(confirm)) {
            throw new BusinessException("password.mismatch");
        }
        User user = t.getUser();
        user.setPasswordHash(encoder.encode(password));
        user.setFailedAttempts(0);
        user.setLockUntil(null);
        t.setUsedAt(Instant.now());
        tokens.deleteByUser(user.getId());
        audit.log(null, "PASSWORD_RESET", user.getEmail());
    }

    /** Удаляет просроченные ссылки (ежедневная задача). */
    @Transactional
    public int purgeExpired() {
        return tokens.deleteExpired(Instant.now());
    }

    private Optional<PasswordResetToken> find(String token) {
        if (token == null || token.isBlank() || token.length() > 100) {
            return Optional.empty();
        }
        return tokens.findByTokenHash(hash(token.trim()))
                .filter(t -> t.getUsedAt() == null && t.getExpiresAt().isAfter(Instant.now()))
                .filter(t -> !t.getUser().isBlocked());
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

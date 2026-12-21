package kg.abfit.service;

import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.stereotype.Component;

/**
 * Журнал входов (ТЗ 4.5): успешные входы и неудачные попытки (неверный пароль, временная или ручная блокировка).
 * Пароли в журнал не попадают, только email и причина.
 */
@Component
public class LoginAuditListener {

    private final AuditService audit;

    public LoginAuditListener(AuditService audit) {
        this.audit = audit;
    }

    @EventListener
    public void onSuccess(AuthenticationSuccessEvent event) {
        if (event.getAuthentication().getPrincipal() instanceof AppUserDetails user) {
            audit.log(user, "LOGIN", user.getUsername());
        }
    }

    @EventListener
    public void onFailure(AbstractAuthenticationFailureEvent event) {
        String who = String.valueOf(event.getAuthentication().getName());
        audit.log(null, "LOGIN_FAILED", who + ": " + event.getException().getClass().getSimpleName());
    }
}

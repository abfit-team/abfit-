package kg.abfit.service;

import kg.abfit.domain.AuditLog;
import kg.abfit.repo.AuditLogRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

/** Журнал действий администраторов и тренеров: хранит, кто и что изменил (ТЗ 4.4: «история действий сохраняется»). */
@Service
public class AuditService {

    private final AuditLogRepository logs;
    private final int retentionDays;

    public AuditService(AuditLogRepository logs, @Value("${app.audit.retention-days:90}") int retentionDays) {
        this.logs = logs;
        this.retentionDays = retentionDays;
    }

    /** Удаляет записи журнала старше срока хранения (ТЗ 4.5: 90 дней). Возвращает число удалённых. */
    @Transactional
    public int purgeOld() {
        return logs.deleteOlderThan(Instant.now().minus(Duration.ofDays(retentionDays)));
    }

    /** Пишет запись в той же транзакции, что и само действие. actor может быть null (системное действие). */
    @Transactional
    public void log(AppUserDetails actor, String actionCode, String details) {
        AuditLog entry = new AuditLog();
        if (actor != null) {
            entry.setActorId(actor.getId());
            entry.setActorName(actor.getFullName());
        }
        entry.setActionCode(actionCode);
        if (details != null) {
            entry.setDetails(details.length() > 500 ? details.substring(0, 500) : details);
        }
        logs.save(entry);
    }
}

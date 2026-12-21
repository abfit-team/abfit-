package kg.abfit.config;

import kg.abfit.service.AuditService;
import kg.abfit.service.NotificationService;
import kg.abfit.service.PasswordResetService;
import kg.abfit.service.PersonalTrainingService;
import kg.abfit.service.ReminderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Планировщик задач Spring Scheduler (ТЗ 6.1): раз в минуту отменяет неоплаченные запросы персональных тренировок,
 * создаёт напоминания и уведомления об окончании абонемента, отправляет и повторяет письма.
 * Каждая задача выполняется отдельно: сбой одной не останавливает остальные (ТЗ 5.1).
 * Отключается свойством {@code app.scheduler.enabled=false} (в тестах задачи вызываются напрямую).
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class ScheduledJobs {

    private static final Logger log = LoggerFactory.getLogger(ScheduledJobs.class);

    private final PersonalTrainingService personal;
    private final ReminderService reminders;
    private final NotificationService notifications;
    private final AuditService audit;
    private final PasswordResetService passwordReset;

    public ScheduledJobs(PersonalTrainingService personal, ReminderService reminders, NotificationService notifications,
                         AuditService audit, PasswordResetService passwordReset) {
        this.audit = audit;
        this.passwordReset = passwordReset;
        this.personal = personal;
        this.reminders = reminders;
        this.notifications = notifications;
    }

    @Scheduled(fixedDelayString = "${app.scheduler.interval-ms:60000}",
            initialDelayString = "${app.scheduler.initial-delay-ms:30000}")
    public void run() {
        try {
            int n = personal.cancelUnpaid();
            if (n > 0) {
                log.info("Автоотмена неоплаченных запросов: {}", n);
            }
        } catch (RuntimeException e) {
            log.error("Автоотмена неоплаченных запросов не выполнена", e);
        }
        try {
            int n = reminders.sendReminders();
            if (n > 0) {
                log.info("Создано напоминаний: {}", n);
            }
        } catch (RuntimeException e) {
            log.error("Напоминания не созданы", e);
        }
        try {
            notifications.deliverEmails();
        } catch (RuntimeException e) {
            log.error("Отправка писем не выполнена", e);
        }
    }

    /** Раз в сутки (ночью по времени клуба): журнал старше 90 дней и просроченные ссылки восстановления пароля. */
    @Scheduled(cron = "0 30 3 * * *", zone = "${app.club-zone}")
    public void dailyCleanup() {
        try {
            int n = audit.purgeOld();
            if (n > 0) {
                log.info("Удалено записей журнала старше срока хранения: {}", n);
            }
        } catch (RuntimeException e) {
            log.error("Очистка журнала не выполнена", e);
        }
        try {
            passwordReset.purgeExpired();
        } catch (RuntimeException e) {
            log.error("Очистка ссылок восстановления пароля не выполнена", e);
        }
    }
}

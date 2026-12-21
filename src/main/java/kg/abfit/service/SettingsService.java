package kg.abfit.service;

import kg.abfit.domain.AppSetting;
import kg.abfit.repo.AppSettingRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Настройки клуба, которые хранятся в базе данных и меняются администратором без правки кода (ТЗ 4.4, 5.4):
 * <ul>
 *   <li>T — срок оплаты персональной тренировки после принятия запроса, часов;</li>
 *   <li>N — за сколько часов до начала ещё можно бесплатно отменить оплаченную тренировку;</li>
 *   <li>за сколько часов напоминать о занятии и о конце срока отмены, за сколько дней — об окончании абонемента.</li>
 * </ul>
 * Пока администратор значение не менял, действует значение по умолчанию из application.properties.
 * Для страницы настроек админ-панели (этап 80%, Болотбекова А.Р.) есть {@link #set}: он проверяет диапазон
 * и пишет изменение в журнал действий.
 */
@Service
public class SettingsService {

    public static final String PAY_HOURS = "personal.pay-hours";
    public static final String CANCEL_HOURS = "personal.cancel-hours";
    public static final String REMINDER_HOURS = "reminder.session-hours";
    public static final String CANCEL_REMINDER_HOURS = "reminder.cancel-hours";
    public static final String EXPIRY_DAYS = "reminder.expiry-days";

    private static final int MAX_VALUE = 720;

    private final AppSettingRepository settings;
    private final AuditService audit;
    private final int defaultPayHours;
    private final int defaultCancelHours;
    private final int defaultReminderHours;
    private final int defaultCancelReminderHours;
    private final int defaultExpiryDays;

    public SettingsService(AppSettingRepository settings, AuditService audit,
                           @Value("${app.personal.pay-hours:24}") int defaultPayHours,
                           @Value("${app.personal.cancel-hours:24}") int defaultCancelHours,
                           @Value("${app.reminder.session-hours:3}") int defaultReminderHours,
                           @Value("${app.reminder.cancel-hours:3}") int defaultCancelReminderHours,
                           @Value("${app.reminder.expiry-days:3}") int defaultExpiryDays) {
        this.settings = settings;
        this.audit = audit;
        this.defaultPayHours = defaultPayHours;
        this.defaultCancelHours = defaultCancelHours;
        this.defaultReminderHours = defaultReminderHours;
        this.defaultCancelReminderHours = defaultCancelReminderHours;
        this.defaultExpiryDays = defaultExpiryDays;
    }

    /** T — срок оплаты принятой тренировки, часов (по умолчанию 24). */
    public int payHours() { return get(PAY_HOURS, defaultPayHours); }

    /** N — за сколько часов до начала можно отменить оплаченную тренировку с полным возвратом (по умолчанию 24). */
    public int cancelHours() { return get(CANCEL_HOURS, defaultCancelHours); }

    /** За сколько часов до занятия напоминать о нём. */
    public int reminderHours() { return get(REMINDER_HOURS, defaultReminderHours); }

    /** За сколько часов до конца срока бесплатной отмены напоминать об этом. */
    public int cancelReminderHours() { return get(CANCEL_REMINDER_HOURS, defaultCancelReminderHours); }

    /** За сколько дней до окончания абонемента предупреждать клиента. */
    public int expiryDays() { return get(EXPIRY_DAYS, defaultExpiryDays); }

    /**
     * Меняет настройку. Допустимы целые числа от 1 до 720; для N (часы бесплатной отмены) допустим и 0 —
     * тогда отменить можно до самого начала. Неизвестный ключ — {@link BusinessException}.
     */
    @Transactional
    public void set(String key, int value, AppUserDetails actor) {
        if (!isKnown(key)) {
            throw new BusinessException("settings.error.unknown");
        }
        int min = CANCEL_HOURS.equals(key) ? 0 : 1;
        if (value < min || value > MAX_VALUE) {
            throw new BusinessException("settings.error.range", min, MAX_VALUE);
        }
        AppSetting s = settings.findById(key).orElse(null);
        String old = s == null ? "по умолчанию" : s.getValue();
        if (s == null) {
            settings.save(new AppSetting(key, Integer.toString(value)));
        } else {
            s.setValue(Integer.toString(value));
        }
        audit.log(actor, "SETTING_UPDATE", key + ": " + old + " → " + value);
    }

    /**
     * Сохраняет сразу несколько настроек (страница «Настройки» админ-панели). Все значения проверяются в одной
     * транзакции: если хотя бы одно неверно, не сохраняется ни одно.
     */
    @Transactional
    public void setAll(java.util.Map<String, Integer> values, AppUserDetails actor) {
        for (java.util.Map.Entry<String, Integer> e : values.entrySet()) {
            set(e.getKey(), e.getValue(), actor);
        }
    }

    private static boolean isKnown(String key) {
        return PAY_HOURS.equals(key) || CANCEL_HOURS.equals(key) || REMINDER_HOURS.equals(key)
                || CANCEL_REMINDER_HOURS.equals(key) || EXPIRY_DAYS.equals(key);
    }

    private int get(String key, int fallback) {
        return settings.findById(key).map(s -> parse(s.getValue(), fallback)).orElse(fallback);
    }

    private static int parse(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}

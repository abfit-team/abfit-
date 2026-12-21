package kg.abfit.service;

import kg.abfit.domain.EmailStatus;
import kg.abfit.domain.Notification;
import kg.abfit.domain.Role;
import kg.abfit.domain.User;
import kg.abfit.repo.NotificationRepository;
import kg.abfit.repo.UserRepository;
import kg.abfit.service.Views.NotificationKind;
import kg.abfit.service.Views.NotificationPage;
import kg.abfit.service.Views.NotificationView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.MessageSource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

/**
 * Уведомления на сайте (значок-колокольчик) и по email (ТЗ 4.5). Текст берётся из messages.properties
 * по ключу и сохраняется в уведомлении. Письма уходят отдельной задачей планировщика
 * ({@link #deliverEmails()}): сбой почтового сервера не мешает основной операции, письмо отправляется
 * повторно, всего до {@value #MAX_EMAIL_ATTEMPTS} попыток.
 *
 * <p>Просмотр уведомлений (ТЗ 4.2, этап 100%): список постранично, фильтры «только непрочитанные» и по виду,
 * счётчики, «прочитать все». Открытие уведомления отмечает его прочитанным и ведёт на нужную страницу.
 */
@Service
public class NotificationService {

    public static final int MAX_EMAIL_ATTEMPTS = 3;
    private static final Locale RU = Locale.forLanguageTag("ru");
    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository notifications;
    private final UserRepository users;
    private final MessageSource messages;
    private final EmailSender email;
    private final ZoneId clubZone;

    public NotificationService(NotificationRepository notifications, UserRepository users, MessageSource messages,
                               EmailSender email, @Value("${app.club-zone}") String clubZone) {
        this.notifications = notifications;
        this.users = users;
        this.messages = messages;
        this.email = email;
        this.clubZone = ZoneId.of(clubZone);
    }

    /** Создаёт уведомление в той же транзакции, что и само событие. {@code key} — ключ шаблона в messages.properties. */
    @Transactional
    public void send(User user, String kind, String link, String key, Object... args) {
        create(user, null, kind, link, key, args);
    }

    /**
     * Создаёт уведомление, если пользователю ещё не было уведомления с таким {@code dedupeKey}
     * (напоминания не должны повторяться при каждом запуске планировщика). Возвращает true, если создано.
     */
    @Transactional
    public boolean sendOnce(User user, String dedupeKey, String kind, String link, String key, Object... args) {
        if (notifications.existsByUserIdAndDedupeKey(user.getId(), dedupeKey)) {
            return false;
        }
        create(user, dedupeKey, kind, link, key, args);
        return true;
    }

    /** Уведомление всем администраторам (например, о неудавшемся возврате). */
    @Transactional
    public void notifyAdmins(String kind, String link, String key, Object... args) {
        for (User admin : users.findByRole(Role.ADMIN)) {
            create(admin, null, kind, link, key, args);
        }
    }

    private void create(User user, String dedupeKey, String kind, String link, String key, Object[] args) {
        Notification n = new Notification();
        n.setUser(user);
        n.setKind(kind);
        n.setLink(link);
        n.setDedupeKey(dedupeKey);
        String text = messages.getMessage(key, args, key, RU);
        n.setText(text.length() > 500 ? text.substring(0, 500) : text);
        n.setEmailStatus(email.enabled() ? EmailStatus.PENDING : EmailStatus.NONE);
        notifications.save(n);
    }

    /**
     * Уведомление о новом сообщении в чате: одно на диалог, пока предыдущее не прочитано, чтобы переписка
     * не засыпала колокольчик. Диалог открыт — уведомления по нему отмечаются прочитанными ({@link #markLinkRead}).
     */
    @Transactional
    public void sendChat(User recipient, String link, String senderName) {
        if (notifications.existsByUserIdAndKindAndLinkAndReadAtIsNull(recipient.getId(), "CHAT", link)) {
            return;
        }
        create(recipient, null, "CHAT", link, "notif.chat.new", new Object[]{senderName});
    }

    /** Отмечает прочитанными уведомления пользователя, которые ведут на {@code link}. */
    @Transactional
    public void markLinkRead(Long userId, String link) {
        notifications.markLinkRead(userId, link, Instant.now());
    }

    // ---------- просмотр ----------

    /** Простой список без фильтров (первая страница — для обратной совместимости). */
    @Transactional(readOnly = true)
    public Page<NotificationView> list(Long userId, int page, int size) {
        return list(userId, "", false, page, size);
    }

    /** Список уведомлений пользователя: вид (пустая строка — любой), «только непрочитанные», постранично. */
    @Transactional(readOnly = true)
    public Page<NotificationView> list(Long userId, String kind, boolean unreadOnly, int page, int size) {
        String k = kind == null ? "" : kind.trim();
        return notifications.filtered(userId, k, unreadOnly, PageRequest.of(Math.max(page, 0), size))
                .map(this::view);
    }

    /** Всё для страницы «Уведомления»: список по фильтрам, счётчики и виды, которые есть у пользователя. */
    @Transactional(readOnly = true)
    public NotificationPage page(Long userId, String kind, boolean unreadOnly, int page, int size) {
        List<NotificationKind> kinds = notifications.kindsOf(userId).stream()
                .map(code -> new NotificationKind(code, kindLabel(code))).toList();
        return new NotificationPage(list(userId, kind, unreadOnly, page, size),
                notifications.countByUserIdAndReadAtIsNull(userId), notifications.countByUserId(userId), kinds);
    }

    /**
     * Открытие уведомления: отмечает его прочитанным и возвращает адрес страницы, куда оно ведёт. Адрес — только
     * внутри сайта (начинается с одного «/»), иначе возвращается список уведомлений. Чужое уведомление — 403.
     */
    @Transactional
    public String open(Long userId, Long notificationId) {
        markRead(userId, notificationId);
        Notification n = notifications.findById(notificationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String link = n.getLink();
        boolean internal = link != null && link.startsWith("/") && !link.startsWith("//") && !link.contains("\\");
        return internal ? link : "/notifications";
    }

    private NotificationView view(Notification n) {
        return new NotificationView(n.getId(), n.getKind(), n.getText(), n.getLink(),
                Fmt.dateTime(n.getCreatedAt(), clubZone), n.getReadAt() != null, kindLabel(n.getKind()), icon(n.getKind()));
    }

    private String kindLabel(String kind) {
        return messages.getMessage("notifications.kind." + kind, null, kind, RU);
    }

    /** Значок Bootstrap Icons для вида уведомления. */
    static String icon(String kind) {
        return switch (kind == null ? "" : kind) {
            case "PAYMENT" -> "bi-credit-card";
            case "REFUND", "REFUND_FAILED" -> "bi-arrow-counterclockwise";
            case "REMINDER" -> "bi-alarm";
            case "EXPIRY" -> "bi-hourglass-split";
            case "CANCEL" -> "bi-x-circle";
            case "BOOKING" -> "bi-calendar-check";
            case "SESSION" -> "bi-calendar-event";
            case "PERSONAL" -> "bi-person-check";
            case "ATTENDANCE" -> "bi-clipboard-check";
            case "COMPLAINT" -> "bi-flag";
            case "CUSTOM_MEMBERSHIP" -> "bi-ticket-perforated";
            case "REVIEW" -> "bi-star";
            case "CHAT" -> "bi-chat-dots";
            case "ACCOUNT" -> "bi-person-badge";
            case "PRICE" -> "bi-tag";
            default -> "bi-bell";
        };
    }

    /** Число непрочитанных — для значка в меню. */
    @Transactional(readOnly = true)
    public long unread(Long userId) {
        return notifications.countByUserIdAndReadAtIsNull(userId);
    }

    @Transactional
    public void markAllRead(Long userId) {
        notifications.markAllRead(userId, Instant.now());
    }

    /** Отмечает прочитанным своё уведомление; чужое — 403. */
    @Transactional
    public void markRead(Long userId, Long notificationId) {
        Notification n = notifications.findById(notificationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!n.getUser().getId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (n.getReadAt() == null) {
            n.setReadAt(Instant.now());
        }
    }

    // ---------- письма ----------

    /**
     * Отправляет письма, которые ждут отправки; каждый вызов — одна попытка на письмо. После
     * {@value #MAX_EMAIL_ATTEMPTS} неудачных попыток письмо получает статус FAILED. Сбой почтового сервера
     * не прерывает работу: исключение перехватывается, остальные функции системы не страдают (ТЗ 5.1).
     * Возвращает число успешно отправленных писем.
     */
    @Transactional
    public int deliverEmails() {
        if (!email.enabled()) {
            return 0;
        }
        int sent = 0;
        for (Notification n : notifications.findTop50ByEmailStatusOrderByIdAsc(EmailStatus.PENDING)) {
            n.setEmailAttempts(n.getEmailAttempts() + 1);
            try {
                email.send(n.getUser().getEmail(), "ABFit: уведомление", n.getText() + "\n\n— Фитнес-клуб ABFit");
                n.setEmailStatus(EmailStatus.SENT);
                sent++;
            } catch (RuntimeException e) {
                log.warn("Не удалось отправить письмо (попытка {} из {}): {}", n.getEmailAttempts(),
                        MAX_EMAIL_ATTEMPTS, e.getMessage());
                if (n.getEmailAttempts() >= MAX_EMAIL_ATTEMPTS) {
                    n.setEmailStatus(EmailStatus.FAILED);
                }
            }
        }
        return sent;
    }
}

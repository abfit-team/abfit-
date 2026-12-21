package kg.abfit.service;

import kg.abfit.domain.*;
import kg.abfit.repo.CustomMembershipRequestRepository;
import kg.abfit.repo.MembershipTypeRepository;
import kg.abfit.repo.UserRepository;
import kg.abfit.service.Views.CustomRequestView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/**
 * Индивидуальные абонементы (ТЗ 4.2, 4.4). Цепочка:
 * <ol>
 *   <li>клиент отправляет запрос через форму ({@link #submit});</li>
 *   <li>администратор согласует условия и создаёт персональный тип абонемента ({@link #offer}) либо отклоняет
 *       запрос ({@link #reject}); клиент получает уведомление;</li>
 *   <li>клиент оплачивает созданный тип обычным путём: страница /prices/{id}/buy, платёжная система,
 *       активация только после подтверждения оплаты (после неё запрос получает статус PURCHASED).</li>
 * </ol>
 * Персональный тип виден и доступен только этому клиенту ({@link MembershipType#getForClient()}).
 *
 * <p>Клиентская часть (форма, список, оплата) — этап 80%, Торобаева Б.Т. Методы {@link #offer}, {@link #reject} и
 * {@link #pending} — серверная логика для раздела администратора «обработка запросов на индивидуальные абонементы»
 * (этап 80%, Болотбекова А.Р.): в админ-панели остаётся сделать страницу и вызвать эти методы.
 */
@Service
public class CustomMembershipService {

    public static final int DESCRIPTION_MIN = 5;
    public static final int DESCRIPTION_MAX = 1000;
    private static final int COMMENT_MAX = 500;

    /** Условия, которые администратор согласовал с клиентом. */
    public record OfferData(String name, MembershipKind kind, Integer sessions, Integer months,
                            BigDecimal price, String comment) {}

    private final CustomMembershipRequestRepository requests;
    private final MembershipTypeRepository types;
    private final UserRepository users;
    private final NotificationService notifications;
    private final AuditService audit;
    private final ZoneId clubZone;

    public CustomMembershipService(CustomMembershipRequestRepository requests, MembershipTypeRepository types,
                                   UserRepository users, NotificationService notifications, AuditService audit,
                                   @Value("${app.club-zone}") String clubZone) {
        this.requests = requests;
        this.types = types;
        this.users = users;
        this.notifications = notifications;
        this.audit = audit;
        this.clubZone = ZoneId.of(clubZone);
    }

    // ---------- клиент ----------

    /** Клиент отправляет запрос. Пока предыдущий запрос не обработан, новый отправить нельзя. */
    @Transactional
    public CustomMembershipRequest submit(AppUserDetails actor, String description) {
        User client = users.findById(actor.getId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (client.isBlocked()) {
            throw new BusinessException("custom.error.blocked");
        }
        String text = description == null ? "" : description.strip();
        if (text.length() < DESCRIPTION_MIN) {
            throw new BusinessException("custom.error.short", DESCRIPTION_MIN);
        }
        if (text.length() > DESCRIPTION_MAX) {
            throw new BusinessException("custom.error.long", DESCRIPTION_MAX);
        }
        if (requests.existsByClientIdAndStatus(client.getId(), CustomRequestStatus.NEW)) {
            throw new BusinessException("custom.error.open");
        }
        CustomMembershipRequest r = new CustomMembershipRequest();
        r.setClient(client);
        r.setDescription(text);
        r.setStatus(CustomRequestStatus.NEW);
        requests.save(r);
        audit.log(actor, "CUSTOM_REQUEST", "запрос #" + r.getId() + " от " + client.getEmail());
        notifications.notifyAdmins("CUSTOM_MEMBERSHIP", "/admin", "notif.custom.newForAdmin", client.getFullName());
        return r;
    }

    /** Запросы клиента, сначала новые, с условиями согласованного абонемента. */
    @Transactional(readOnly = true)
    public List<CustomRequestView> forClient(Long clientId) {
        return requests.findByClientIdOrderByCreatedAtDesc(clientId).stream().map(this::toView).toList();
    }

    // ---------- администратор (серверная логика; страницу делает Болотбекова А.Р.) ----------

    /** Необработанные запросы (старые первыми) — для списка в админ-панели. */
    @Transactional(readOnly = true)
    public Page<CustomRequestView> pending(int page, int size) {
        return requests.findByStatusOrderByCreatedAtAsc(CustomRequestStatus.NEW, PageRequest.of(Math.max(page, 0), size))
                .map(this::toView);
    }

    /** Уже обработанные запросы (история), сначала новые. */
    @Transactional(readOnly = true)
    public Page<CustomRequestView> handled(int page, int size) {
        return requests.findByStatusNotOrderByCreatedAtDesc(CustomRequestStatus.NEW,
                PageRequest.of(Math.max(page, 0), size)).map(this::toView);
    }

    @Transactional(readOnly = true)
    public long pendingCount() {
        return requests.countByStatus(CustomRequestStatus.NEW);
    }

    /**
     * Администратор согласовал условия: создаётся персональный тип абонемента только для этого клиента,
     * запрос получает статус OFFERED, клиент — уведомление с просьбой оплатить.
     */
    @Transactional
    public MembershipType offer(AppUserDetails admin, Long requestId, OfferData d) {
        CustomMembershipRequest r = requests.findById(requestId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (r.getStatus() != CustomRequestStatus.NEW) {
            throw new BusinessException("custom.error.handled");
        }
        if (d == null || d.name() == null || d.name().isBlank() || d.kind() == null) {
            throw new BusinessException("custom.error.offer");
        }
        if (d.price() == null || d.price().signum() <= 0) {
            throw new BusinessException("custom.error.price");
        }
        Integer sessions = d.sessions();
        Integer months = d.months();
        if (d.kind() == MembershipKind.SINGLE) {
            sessions = 1;
            months = null;
        } else if (d.kind() == MembershipKind.PACKAGE) {
            if (sessions == null || sessions < 1 || sessions > 1000) {
                throw new BusinessException("membership.admin.error.sessions");
            }
            if (months == null || months < 1 || months > 60) {
                throw new BusinessException("membership.admin.error.months");
            }
        } else {
            sessions = null;
            if (months == null || months < 1 || months > 60) {
                throw new BusinessException("membership.admin.error.months");
            }
        }
        MembershipType t = new MembershipType();
        t.setName(shorten(d.name().strip(), 80));
        t.setDescription("Индивидуальный абонемент для " + r.getClient().getFullName());
        t.setKind(d.kind());
        t.setSessionsCount(sessions);
        t.setDurationMonths(months);
        t.setPrice(d.price());
        t.setActive(true);
        t.setSortOrder(1000);
        t.setForClient(r.getClient());
        types.save(t);

        r.setOfferedType(t);
        r.setStatus(CustomRequestStatus.OFFERED);
        r.setAdminComment(clean(d.comment(), COMMENT_MAX));
        r.setDecidedAt(Instant.now());
        audit.log(admin, "CUSTOM_OFFER", "запрос #" + r.getId() + ", «" + t.getName() + "», " + t.getPrice());
        notifications.send(r.getClient(), "CUSTOM_MEMBERSHIP", "/account/custom-membership", "notif.custom.offered",
                t.getName(), Fmt.money(t.getPrice()));
        return t;
    }

    /** Администратор отклонил запрос; причина необязательна, клиент её увидит. */
    @Transactional
    public void reject(AppUserDetails admin, Long requestId, String reason) {
        CustomMembershipRequest r = requests.findById(requestId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (r.getStatus() != CustomRequestStatus.NEW) {
            throw new BusinessException("custom.error.handled");
        }
        r.setStatus(CustomRequestStatus.REJECTED);
        r.setAdminComment(clean(reason, COMMENT_MAX));
        r.setDecidedAt(Instant.now());
        audit.log(admin, "CUSTOM_REJECT", "запрос #" + r.getId());
        notifications.send(r.getClient(), "CUSTOM_MEMBERSHIP", "/account/custom-membership", "notif.custom.rejected",
                r.getAdminComment() == null ? "—" : r.getAdminComment());
    }

    // ---------- вызывается при оплате ----------

    /** Клиент оплатил персональный тип: запрос получает статус PURCHASED. Для обычных типов ничего не делает. */
    @Transactional
    public void onPurchased(MembershipType type) {
        if (type == null || type.getForClient() == null) {
            return;
        }
        requests.findByOfferedType(type).ifPresent(r -> r.setStatus(CustomRequestStatus.PURCHASED));
    }

    private CustomRequestView toView(CustomMembershipRequest r) {
        MembershipType t = r.getOfferedType();
        return new CustomRequestView(r.getId(), r.getDescription(), r.getStatus(),
                Fmt.dateTime(r.getCreatedAt(), clubZone), r.getAdminComment(),
                t == null ? null : t.getId(), t == null ? null : t.getName(), t == null ? null : t.getKind(),
                t == null ? null : t.getSessionsCount(), t == null ? null : t.getDurationMonths(),
                t == null ? null : t.getPrice());
    }

    private static String clean(String text, int max) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String t = text.strip();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static String shorten(String text, int max) {
        return text.length() > max ? text.substring(0, max) : text;
    }
}

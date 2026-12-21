package kg.abfit.service;

import kg.abfit.domain.MembershipKind;
import kg.abfit.domain.MembershipType;
import kg.abfit.domain.Payment;
import kg.abfit.domain.UserMembership;
import kg.abfit.repo.UserMembershipRepository;
import kg.abfit.service.Views.TicketView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Абонементы клиентов: активация после подтверждённой оплаты, срок действия с момента оплаты,
 * списание и возврат занятий.
 *
 * <p>Этап 60%: абонемент создаётся только из оплаченного платежа ({@link #activate}); сам платёж и его
 * статусы ведёт {@link PaymentService}. Списание занятия при записи вызывает {@link BookingService}.
 */
@Service
public class MembershipService {

    /** Срок действия разового посещения, если у типа он не задан. */
    public static final int SINGLE_VISIT_VALID_MONTHS = 1;

    private final UserMembershipRepository memberships;
    private final ZoneId clubZone;

    public MembershipService(UserMembershipRepository memberships, @Value("${app.club-zone}") String clubZone) {
        this.memberships = memberships;
        this.clubZone = ZoneId.of(clubZone);
    }

    /**
     * Создаёт абонемент по оплаченному платежу. Цена и скидка берутся из платежа (зафиксированы при его создании),
     * срок действия отсчитывается с момента подтверждения оплаты.
     */
    @Transactional
    public UserMembership activate(Payment payment) {
        MembershipType type = payment.getType();
        Instant paidAt = payment.getPaidAt() != null ? payment.getPaidAt() : Instant.now();
        int months = type.getDurationMonths() == null ? SINGLE_VISIT_VALID_MONTHS : type.getDurationMonths();

        UserMembership m = new UserMembership();
        m.setClient(payment.getClient());
        m.setType(type);
        m.setName(type.getName());
        m.setKind(type.getKind());
        if (type.getKind() == MembershipKind.UNLIMITED) {
            m.setTotalSessions(null);
            m.setRemainingSessions(null);
        } else {
            int count = type.getSessionsCount() == null ? 1 : type.getSessionsCount();
            m.setTotalSessions(count);
            m.setRemainingSessions(count);
        }
        m.setActivatedAt(paidAt);
        m.setExpiresAt(paidAt.atZone(clubZone).plusMonths(months).toInstant());
        m.setBasePrice(payment.getBasePrice());
        m.setDiscountPercent(payment.getDiscountPercent());
        m.setDiscountName(payment.getDiscountName());
        m.setPricePaid(payment.getAmount());
        return memberships.save(m);
    }

    /**
     * Абонемент, с которого можно записаться на занятие, начинающееся в момент {@code sessionStart}:
     * сейчас действует, остались занятия (или безлимит) и срок не истекает до начала занятия.
     * Если подходят несколько — берётся тот, что раньше истекает.
     */
    @Transactional(readOnly = true)
    public Optional<UserMembership> findUsable(Long clientId, Instant sessionStart) {
        Instant now = Instant.now();
        return memberships.findByClientIdOrderByActivatedAtDesc(clientId).stream()
                .filter(m -> m.isActiveAt(now) && m.getExpiresAt().isAfter(sessionStart))
                .min(Comparator.comparing(UserMembership::getExpiresAt));
    }

    /** Списывает одно занятие с действующего абонемента клиента (на момент «сейчас»). Неявка занятие не возвращает. */
    @Transactional
    public UserMembership consumeSession(Long clientId) {
        return consumeSession(clientId, Instant.now());
    }

    /** Списывает одно занятие с абонемента, подходящего для занятия, которое начнётся в {@code sessionStart}. */
    @Transactional
    public UserMembership consumeSession(Long clientId, Instant sessionStart) {
        UserMembership chosen = findUsable(clientId, sessionStart)
                .orElseThrow(() -> new BusinessException("membership.error.none"));
        chosen.consumeSession();
        return memberships.save(chosen);
    }

    /** Возвращает занятие на абонемент (отмена занятия тренером или клубом). */
    @Transactional
    public void restoreSession(UserMembership membership) {
        membership.restoreSession();
        memberships.save(membership);
    }

    @Transactional(readOnly = true)
    public List<TicketView> tickets(Long clientId) {
        Instant now = Instant.now();
        return memberships.findByClientIdOrderByActivatedAtDesc(clientId).stream()
                .map(m -> toView(m, now))
                .toList();
    }

    /** Только действующие абонементы — для личного кабинета. */
    @Transactional(readOnly = true)
    public List<TicketView> activeTickets(Long clientId) {
        return tickets(clientId).stream().filter(t -> "ACTIVE".equals(t.state())).toList();
    }

    private TicketView toView(UserMembership m, Instant now) {
        String state;
        if (!now.isBefore(m.getExpiresAt())) {
            state = "EXPIRED";
        } else if (m.getKind() != MembershipKind.UNLIMITED
                && (m.getRemainingSessions() == null || m.getRemainingSessions() <= 0)) {
            state = "USED_UP";
        } else {
            state = "ACTIVE";
        }
        return new TicketView(m.getId(), m.getName(), m.getKind(), m.getTotalSessions(), m.getRemainingSessions(),
                Fmt.date(m.getActivatedAt(), clubZone), Fmt.date(m.getExpiresAt(), clubZone), state,
                m.getDiscountPercent(), m.getPricePaid());
    }
}

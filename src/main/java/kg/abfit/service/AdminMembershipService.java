package kg.abfit.service;

import kg.abfit.domain.Discount;
import kg.abfit.domain.MembershipKind;
import kg.abfit.domain.MembershipType;
import kg.abfit.repo.DiscountRepository;
import kg.abfit.repo.MembershipTypeRepository;
import kg.abfit.repo.UserMembershipRepository;
import kg.abfit.web.forms.DiscountForm;
import kg.abfit.web.forms.MembershipTypeForm;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Администратор: управление типами абонементов, ценами и скидками (ТЗ 4.4).
 * Изменения цен не затрагивают уже купленные абонементы: цена и скидка фиксируются при покупке.
 */
@Service
public class AdminMembershipService {

    private final MembershipTypeRepository types;
    private final DiscountRepository discounts;
    private final UserMembershipRepository purchases;
    private final AuditService audit;
    private final NotificationService notifications;

    public AdminMembershipService(MembershipTypeRepository types, DiscountRepository discounts,
                                  UserMembershipRepository purchases, AuditService audit,
                                  NotificationService notifications) {
        this.notifications = notifications;
        this.types = types;
        this.discounts = discounts;
        this.purchases = purchases;
        this.audit = audit;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    // ---------- типы абонементов ----------

    @Transactional(readOnly = true)
    public List<MembershipType> types() { return types.findAllByOrderBySortOrderAscIdAsc(); }

    @Transactional(readOnly = true)
    public MembershipTypeForm typeForm(Long id) {
        MembershipType t = types.findById(id).orElseThrow(AdminMembershipService::notFound);
        MembershipTypeForm f = new MembershipTypeForm();
        f.setId(t.getId());
        f.setName(t.getName());
        f.setDescription(t.getDescription());
        f.setKind(t.getKind());
        f.setSessionsCount(t.getSessionsCount());
        f.setDurationMonths(t.getDurationMonths());
        f.setPrice(t.getPrice());
        f.setSortOrder(t.getSortOrder());
        f.setActive(t.isActive());
        return f;
    }

    /** Условия зависят от вида: разовое — одно занятие; пакет — занятия и срок; безлимит — только срок. */
    @Transactional
    public void saveType(MembershipTypeForm f, AppUserDetails actor) {
        Integer sessions = f.getSessionsCount();
        Integer months = f.getDurationMonths();
        if (f.getKind() == MembershipKind.SINGLE) {
            sessions = 1;
            months = null;
        } else if (f.getKind() == MembershipKind.PACKAGE) {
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
        MembershipType t = f.getId() == null ? new MembershipType()
                : types.findById(f.getId()).orElseThrow(AdminMembershipService::notFound);
        BigDecimal oldPrice = f.getId() == null ? null : t.getPrice();
        t.setName(f.getName().trim());
        t.setDescription(f.getDescription() == null || f.getDescription().isBlank() ? null : f.getDescription().trim());
        t.setKind(f.getKind());
        t.setSessionsCount(sessions);
        t.setDurationMonths(months);
        t.setPrice(f.getPrice());
        t.setSortOrder(f.getSortOrder());
        t.setActive(f.isActive());
        types.save(t);
        audit.log(actor, f.getId() == null ? "MEMBERSHIP_TYPE_CREATE" : "MEMBERSHIP_TYPE_UPDATE",
                t.getName() + ", " + t.getPrice());
        // цена выросла: клиенты с действующим абонементом этого типа узнают, что их цена не изменится
        if (oldPrice != null && t.getPrice().compareTo(oldPrice) > 0) {
            for (var client : purchases.findActiveClientsByType(t.getId(), Instant.now())) {
                notifications.send(client, "PRICE", "/prices", "notif.membership.priceUp",
                        t.getName(), Fmt.money(oldPrice), Fmt.money(t.getPrice()));
            }
        }
    }

    /** Скрыть тип из продажи или вернуть. Купленные абонементы остаются действующими. */
    @Transactional
    public void toggleType(Long id, AppUserDetails actor) {
        MembershipType t = types.findById(id).orElseThrow(AdminMembershipService::notFound);
        t.setActive(!t.isActive());
        audit.log(actor, t.isActive() ? "MEMBERSHIP_TYPE_SHOW" : "MEMBERSHIP_TYPE_HIDE", t.getName());
    }

    /** Сколько раз тип уже куплен — чтобы показать администратору. */
    @Transactional(readOnly = true)
    public long soldCount(Long typeId) {
        return purchases.countByTypeId(typeId);
    }

    // ---------- скидки ----------

    @Transactional(readOnly = true)
    public List<Discount> discounts() { return discounts.findAllByOrderByIdDesc(); }

    @Transactional(readOnly = true)
    public DiscountForm discountForm(Long id) {
        Discount d = discounts.findById(id).orElseThrow(AdminMembershipService::notFound);
        DiscountForm f = new DiscountForm();
        f.setId(d.getId());
        f.setName(d.getName());
        f.setDiscountPercent(d.getDiscountPercent());
        f.setTypeId(d.getMembershipType() == null ? null : d.getMembershipType().getId());
        f.setValidFrom(d.getValidFrom());
        f.setValidTo(d.getValidTo());
        f.setActive(d.isActive());
        return f;
    }

    @Transactional
    public void saveDiscount(DiscountForm f, AppUserDetails actor) {
        if (f.getValidFrom() != null && f.getValidTo() != null && f.getValidTo().isBefore(f.getValidFrom())) {
            throw new BusinessException("discount.error.dates");
        }
        MembershipType type = null;
        if (f.getTypeId() != null) {
            type = types.findById(f.getTypeId()).orElseThrow(() -> new BusinessException("discount.error.type"));
        }
        Discount d = f.getId() == null ? new Discount()
                : discounts.findById(f.getId()).orElseThrow(AdminMembershipService::notFound);
        d.setName(f.getName().trim());
        d.setDiscountPercent(f.getDiscountPercent());
        d.setMembershipType(type);
        d.setValidFrom(f.getValidFrom());
        d.setValidTo(f.getValidTo());
        d.setActive(f.isActive());
        discounts.save(d);
        audit.log(actor, f.getId() == null ? "DISCOUNT_CREATE" : "DISCOUNT_UPDATE",
                d.getName() + ", " + d.getDiscountPercent() + "%");
    }

    @Transactional
    public void toggleDiscount(Long id, AppUserDetails actor) {
        Discount d = discounts.findById(id).orElseThrow(AdminMembershipService::notFound);
        d.setActive(!d.isActive());
        audit.log(actor, d.isActive() ? "DISCOUNT_ON" : "DISCOUNT_OFF", d.getName());
    }

    @Transactional
    public void deleteDiscount(Long id, AppUserDetails actor) {
        Discount d = discounts.findById(id).orElseThrow(AdminMembershipService::notFound);
        discounts.delete(d);
        audit.log(actor, "DISCOUNT_DELETE", d.getName());
    }
}

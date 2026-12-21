package kg.abfit.service;

import kg.abfit.domain.Discount;
import kg.abfit.domain.MembershipType;
import kg.abfit.repo.DiscountRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Автоматический расчёт скидки (ТЗ 4.2): из всех действующих скидок, подходящих к типу абонемента
 * на сегодняшний день, берётся самая большая; скидки не суммируются.
 */
@Service
@Transactional(readOnly = true)
public class PricingService {

    /** Результат расчёта: базовая цена, процент и название скидки (если есть), итоговая цена. */
    public record Quote(BigDecimal basePrice, int discountPercent, String discountName, BigDecimal finalPrice) {}

    private final DiscountRepository discounts;
    private final ZoneId clubZone;

    public PricingService(DiscountRepository discounts, @Value("${app.club-zone}") String clubZone) {
        this.discounts = discounts;
        this.clubZone = ZoneId.of(clubZone);
    }

    public Quote quote(MembershipType type) {
        return quoteFor(type, LocalDate.now(clubZone), discounts.findByActiveTrue());
    }

    /** Расчёт для нескольких типов за один запрос к базе (для страницы цен). */
    public Map<Long, Quote> quoteAll(List<MembershipType> types) {
        LocalDate today = LocalDate.now(clubZone);
        List<Discount> active = discounts.findByActiveTrue();
        Map<Long, Quote> result = new HashMap<>();
        for (MembershipType t : types) {
            result.put(t.getId(), quoteFor(t, today, active));
        }
        return result;
    }

    public static Quote quoteFor(MembershipType type, LocalDate day, List<Discount> active) {
        Discount best = null;
        for (Discount d : active) {
            if (d.appliesTo(type, day) && (best == null || d.getDiscountPercent() > best.getDiscountPercent())) {
                best = d;
            }
        }
        BigDecimal base = type.getPrice();
        if (best == null) {
            return new Quote(base, 0, null, base);
        }
        return new Quote(base, best.getDiscountPercent(), best.getName(),
                applyDiscount(base, best.getDiscountPercent()));
    }

    /** Цена после скидки, округление до копеек (сотых). */
    public static BigDecimal applyDiscount(BigDecimal price, int percent) {
        BigDecimal factor = BigDecimal.valueOf(100L - percent);
        return price.multiply(factor).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }
}

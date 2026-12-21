package kg.abfit.domain;

import jakarta.persistence.*;
import java.time.LocalDate;

/**
 * Скидка на абонементы. Может действовать на один тип абонемента или на все (membershipType = null),
 * ограничиваться датами и выключаться. При покупке применяется самая большая из подходящих скидок.
 */
@Entity
@Table(name = "discounts")
public class Discount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(nullable = false)
    private int discountPercent;

    /** null — скидка на все абонементы. */
    @ManyToOne
    @JoinColumn(name = "membership_type_id")
    private MembershipType membershipType;

    /** Первый день действия (включительно); null — без ограничения. */
    private LocalDate validFrom;

    /** Последний день действия (включительно); null — без ограничения. */
    private LocalDate validTo;

    @Column(nullable = false)
    private boolean active = true;

    /** Скидка действует в указанный день для указанного типа абонемента. */
    public boolean appliesTo(MembershipType type, LocalDate day) {
        if (!active) {
            return false;
        }
        if (membershipType != null && !membershipType.getId().equals(type.getId())) {
            return false;
        }
        if (validFrom != null && day.isBefore(validFrom)) {
            return false;
        }
        return validTo == null || !day.isAfter(validTo);
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public int getDiscountPercent() { return discountPercent; }
    public void setDiscountPercent(int discountPercent) { this.discountPercent = discountPercent; }
    public MembershipType getMembershipType() { return membershipType; }
    public void setMembershipType(MembershipType membershipType) { this.membershipType = membershipType; }
    public LocalDate getValidFrom() { return validFrom; }
    public void setValidFrom(LocalDate validFrom) { this.validFrom = validFrom; }
    public LocalDate getValidTo() { return validTo; }
    public void setValidTo(LocalDate validTo) { this.validTo = validTo; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}

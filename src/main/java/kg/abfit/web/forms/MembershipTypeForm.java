package kg.abfit.web.forms;

import jakarta.validation.constraints.*;
import kg.abfit.domain.MembershipKind;
import java.math.BigDecimal;

/** Тип абонемента: разовое посещение, пакет занятий или безлимит. */
public class MembershipTypeForm {
    private Long id;
    @NotBlank @Size(max = 80)
    private String name;
    @Size(max = 300)
    private String description;
    @NotNull
    private MembershipKind kind = MembershipKind.PACKAGE;
    private Integer sessionsCount;
    private Integer durationMonths;
    @NotNull @DecimalMin("1") @Digits(integer = 8, fraction = 2)
    private BigDecimal price;
    @NotNull @Min(0) @Max(1000)
    private Integer sortOrder = 10;
    private boolean active = true;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public MembershipKind getKind() { return kind; }
    public void setKind(MembershipKind kind) { this.kind = kind; }
    public Integer getSessionsCount() { return sessionsCount; }
    public void setSessionsCount(Integer sessionsCount) { this.sessionsCount = sessionsCount; }
    public Integer getDurationMonths() { return durationMonths; }
    public void setDurationMonths(Integer durationMonths) { this.durationMonths = durationMonths; }
    public BigDecimal getPrice() { return price; }
    public void setPrice(BigDecimal price) { this.price = price; }
    public Integer getSortOrder() { return sortOrder; }
    public void setSortOrder(Integer sortOrder) { this.sortOrder = sortOrder; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}

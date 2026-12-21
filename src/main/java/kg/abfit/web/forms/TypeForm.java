package kg.abfit.web.forms;

import jakarta.validation.constraints.*;

/** Тип тренировки (направление): групповое занятие или персональная тренировка. */
public class TypeForm {
    private Long id;
    @NotBlank @Size(max = 80)
    private String name;
    @Size(max = 500)
    private String description;
    @Size(max = 40) @Pattern(regexp = "^$|^bi-[a-z0-9-]{1,36}$")
    private String iconClass;
    @NotNull
    private Long categoryId;
    private boolean groupClass = true;
    /** Цена персональной тренировки, сом (обязательна для персональных типов). */
    @DecimalMin("0.00") @Digits(integer = 8, fraction = 2)
    private java.math.BigDecimal personalPrice;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getIconClass() { return iconClass; }
    public void setIconClass(String iconClass) { this.iconClass = iconClass; }
    public Long getCategoryId() { return categoryId; }
    public void setCategoryId(Long categoryId) { this.categoryId = categoryId; }
    public java.math.BigDecimal getPersonalPrice() { return personalPrice; }
    public void setPersonalPrice(java.math.BigDecimal personalPrice) { this.personalPrice = personalPrice; }
    public boolean isGroupClass() { return groupClass; }
    public void setGroupClass(boolean groupClass) { this.groupClass = groupClass; }
}

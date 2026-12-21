package kg.abfit.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "training_types")
public class TrainingType {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 80)
    private String name;

    @Column(length = 500)
    private String description;

    /** Класс иконки Bootstrap Icons, например «bi-lightning-charge». */
    @Column(length = 40)
    private String iconClass;

    @ManyToOne(optional = false)
    @JoinColumn(name = "category_id")
    private TrainingCategory category;

    /** true — групповое занятие по расписанию, false — персональная тренировка. */
    @Column(name = "group_class", nullable = false)
    private boolean groupClass = true;

    /** Цена персональной тренировки, сом (для групповых типов не задаётся: они идут по абонементу). */
    @Column(precision = 10, scale = 2)
    private java.math.BigDecimal personalPrice;

    public java.math.BigDecimal getPersonalPrice() { return personalPrice; }
    public void setPersonalPrice(java.math.BigDecimal personalPrice) { this.personalPrice = personalPrice; }

    public Long getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getIconClass() { return iconClass; }
    public void setIconClass(String iconClass) { this.iconClass = iconClass; }
    public TrainingCategory getCategory() { return category; }
    public void setCategory(TrainingCategory category) { this.category = category; }
    public boolean isGroupClass() { return groupClass; }
    public void setGroupClass(boolean groupClass) { this.groupClass = groupClass; }
}

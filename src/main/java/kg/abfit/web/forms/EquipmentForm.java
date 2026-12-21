package kg.abfit.web.forms;

import jakarta.validation.constraints.*;

public class EquipmentForm {
    private Long id;
    @NotBlank @Size(max = 80)
    private String name;
    @Size(max = 300)
    private String description;
    @NotNull @Min(1) @Max(10000)
    private Integer quantity;
    /** Класс иконки Bootstrap Icons, например «bi-box»; можно оставить пустым. */
    @Size(max = 40) @Pattern(regexp = "^$|^bi-[a-z0-9-]{1,36}$")
    private String iconClass;
    @NotNull
    private Long hallId;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Integer getQuantity() { return quantity; }
    public void setQuantity(Integer quantity) { this.quantity = quantity; }
    public String getIconClass() { return iconClass; }
    public void setIconClass(String iconClass) { this.iconClass = iconClass; }
    public Long getHallId() { return hallId; }
    public void setHallId(Long hallId) { this.hallId = hallId; }
}

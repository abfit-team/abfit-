package kg.abfit.web.forms;

import jakarta.validation.constraints.*;

public class HallForm {
    private Long id;
    @NotBlank @Size(max = 80)
    private String name;
    @Size(max = 500)
    private String description;
    @NotNull @Min(1) @Max(500)
    private Integer capacity;
    @NotBlank @Size(max = 50)
    private String zoneId = "Asia/Bishkek";

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Integer getCapacity() { return capacity; }
    public void setCapacity(Integer capacity) { this.capacity = capacity; }
    public String getZoneId() { return zoneId; }
    public void setZoneId(String zoneId) { this.zoneId = zoneId; }
}

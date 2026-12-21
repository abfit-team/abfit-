package kg.abfit.web.forms;

import jakarta.validation.constraints.*;

public class CategoryForm {
    private Long id;
    @NotBlank @Size(max = 80)
    private String name;
    @Size(max = 500)
    private String description;
    @NotNull @Min(0) @Max(1000)
    private Integer sortOrder = 10;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Integer getSortOrder() { return sortOrder; }
    public void setSortOrder(Integer sortOrder) { this.sortOrder = sortOrder; }
}

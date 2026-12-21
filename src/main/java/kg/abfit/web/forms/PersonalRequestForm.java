package kg.abfit.web.forms;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import java.time.LocalDateTime;

/** Запрос персональной тренировки: тип, желаемые дата и время (время клуба), комментарий (ТЗ 4.2). */
public class PersonalRequestForm {
    @NotNull
    private Long typeId;
    @NotNull
    @DateTimeFormat(pattern = "yyyy-MM-dd'T'HH:mm")
    private LocalDateTime start;
    @Size(max = 500)
    private String comment;

    public Long getTypeId() { return typeId; }
    public void setTypeId(Long typeId) { this.typeId = typeId; }
    public LocalDateTime getStart() { return start; }
    public void setStart(LocalDateTime start) { this.start = start; }
    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }
}

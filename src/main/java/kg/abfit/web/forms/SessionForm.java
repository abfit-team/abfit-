package kg.abfit.web.forms;

import jakarta.validation.constraints.*;
import kg.abfit.domain.Level;
import org.springframework.format.annotation.DateTimeFormat;
import java.time.LocalDateTime;

/** Форма группового занятия. Дата и время — местное время выбранного зала. */
public class SessionForm {
    @NotNull
    private Long typeId;
    /** Заполняется только администратором; у тренера занятие всегда его собственное. */
    private Long trainerId;
    @NotNull
    private Long hallId;
    @NotNull
    @DateTimeFormat(pattern = "yyyy-MM-dd'T'HH:mm")
    private LocalDateTime start;
    @NotNull @Min(15) @Max(240)
    private Integer durationMinutes = 60;
    @NotNull
    private Level level = Level.BEGINNER;
    @NotNull @Min(1) @Max(500)
    private Integer capacity;

    public Long getTypeId() { return typeId; }
    public void setTypeId(Long typeId) { this.typeId = typeId; }
    public Long getTrainerId() { return trainerId; }
    public void setTrainerId(Long trainerId) { this.trainerId = trainerId; }
    public Long getHallId() { return hallId; }
    public void setHallId(Long hallId) { this.hallId = hallId; }
    public LocalDateTime getStart() { return start; }
    public void setStart(LocalDateTime start) { this.start = start; }
    public Integer getDurationMinutes() { return durationMinutes; }
    public void setDurationMinutes(Integer durationMinutes) { this.durationMinutes = durationMinutes; }
    public Level getLevel() { return level; }
    public void setLevel(Level level) { this.level = level; }
    public Integer getCapacity() { return capacity; }
    public void setCapacity(Integer capacity) { this.capacity = capacity; }
}

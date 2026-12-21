package kg.abfit.web.forms;

import jakarta.validation.constraints.*;
import org.springframework.web.multipart.MultipartFile;

/** Заявка тренера, поданная уже зарегистрированным клиентом (при регистрации используется RegistrationForm). */
public class TrainerApplicationForm {
    @NotBlank @Size(max = 150)
    private String specialization;
    @NotNull @Min(0) @Max(60)
    private Integer experienceYears;
    @NotBlank @Size(min = 20, max = 2000)
    private String about;
    private MultipartFile document;

    public String getSpecialization() { return specialization; }
    public void setSpecialization(String specialization) { this.specialization = specialization; }
    public Integer getExperienceYears() { return experienceYears; }
    public void setExperienceYears(Integer experienceYears) { this.experienceYears = experienceYears; }
    public String getAbout() { return about; }
    public void setAbout(String about) { this.about = about; }
    public MultipartFile getDocument() { return document; }
    public void setDocument(MultipartFile document) { this.document = document; }
}

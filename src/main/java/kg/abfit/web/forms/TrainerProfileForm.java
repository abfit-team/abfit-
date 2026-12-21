package kg.abfit.web.forms;

import jakarta.validation.constraints.*;

/** Публичный профиль тренера. Телефон и email здесь нет — их видит только администратор. */
public class TrainerProfileForm {
    @NotBlank @Size(max = 150)
    private String specialization;
    @NotNull @Min(0) @Max(60)
    private Integer experienceYears;
    @NotBlank @Size(min = 20, max = 2000)
    private String about;
    /** Сертификаты через точку с запятой. */
    @Size(max = 500)
    private String certificates;

    public String getSpecialization() { return specialization; }
    public void setSpecialization(String specialization) { this.specialization = specialization; }
    public Integer getExperienceYears() { return experienceYears; }
    public void setExperienceYears(Integer experienceYears) { this.experienceYears = experienceYears; }
    public String getAbout() { return about; }
    public void setAbout(String about) { this.about = about; }
    public String getCertificates() { return certificates; }
    public void setCertificates(String certificates) { this.certificates = certificates; }
}

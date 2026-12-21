package kg.abfit.web;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.multipart.MultipartFile;

/** Форма регистрации. Поля заявки тренера обязательны только при отмеченном «Я тренер». */
public class RegistrationForm {

    @NotBlank
    @Size(max = 100)
    private String fullName;

    @NotBlank
    @Email
    @Size(max = 120)
    private String email;

    @NotBlank
    @Pattern(regexp = "^\\+?[0-9 ()\\-]{9,20}$")
    private String phone;

    @NotBlank
    @Pattern(regexp = "^(?=.*\\p{L})(?=.*\\d).{8,64}$")
    private String password;

    private String confirmPassword;

    private boolean trainer;

    @Size(max = 150)
    private String specialization;

    private Integer experienceYears;

    @Size(max = 2000)
    private String about;

    private MultipartFile document;

    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
    public String getConfirmPassword() { return confirmPassword; }
    public void setConfirmPassword(String confirmPassword) { this.confirmPassword = confirmPassword; }
    public boolean isTrainer() { return trainer; }
    public void setTrainer(boolean trainer) { this.trainer = trainer; }
    public String getSpecialization() { return specialization; }
    public void setSpecialization(String specialization) { this.specialization = specialization; }
    public Integer getExperienceYears() { return experienceYears; }
    public void setExperienceYears(Integer experienceYears) { this.experienceYears = experienceYears; }
    public String getAbout() { return about; }
    public void setAbout(String about) { this.about = about; }
    public MultipartFile getDocument() { return document; }
    public void setDocument(MultipartFile document) { this.document = document; }
}

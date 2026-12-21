package kg.abfit.domain;

import jakarta.persistence.*;

/** Публичный профиль тренера. Контакты (телефон, email) хранятся только в User. */
@Entity
@Table(name = "trainer_profiles")
public class TrainerProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(optional = false)
    @JoinColumn(name = "user_id", unique = true)
    private User user;

    @Column(nullable = false, length = 150)
    private String specialization;

    @Column(nullable = false)
    private int experienceYears;

    @Column(length = 2000)
    private String about;

    /** Сертификаты через точку с запятой. */
    @Column(length = 500)
    private String certificates;

    /** Имя файла фото профиля на диске (JPEG/PNG до 2 МБ); null — фото нет, показываются инициалы. */
    @Column(length = 60)
    private String photoFile;

    public Long getId() { return id; }
    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }
    public String getSpecialization() { return specialization; }
    public void setSpecialization(String specialization) { this.specialization = specialization; }
    public int getExperienceYears() { return experienceYears; }
    public void setExperienceYears(int experienceYears) { this.experienceYears = experienceYears; }
    public String getAbout() { return about; }
    public void setAbout(String about) { this.about = about; }
    public String getCertificates() { return certificates; }
    public void setCertificates(String certificates) { this.certificates = certificates; }

    public String getPhotoFile() { return photoFile; }
    public void setPhotoFile(String photoFile) { this.photoFile = photoFile; }
}

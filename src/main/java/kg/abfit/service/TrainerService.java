package kg.abfit.service;

import kg.abfit.domain.TrainerProfile;
import kg.abfit.repo.TrainerProfileRepository;
import kg.abfit.web.forms.TrainerProfileForm;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;

/** Публичный профиль тренера: просмотр, правка и фото (ТЗ 4.3) самим тренером. */
@Service
public class TrainerService {

    private final TrainerProfileRepository profiles;
    private final AuditService audit;
    private final FileStorageService files;

    public TrainerService(TrainerProfileRepository profiles, AuditService audit, FileStorageService files) {
        this.profiles = profiles;
        this.audit = audit;
        this.files = files;
    }

    /**
     * Тренер загружает фото профиля (ТЗ 4.3): JPEG или PNG до 2 МБ, тип проверяется по содержимому.
     * Прежнее фото удаляется с диска. Ошибка — {@code trainer.photo.error}.
     */
    @Transactional
    public void changePhoto(AppUserDetails actor, MultipartFile photo) {
        if (!files.isPhotoAllowed(photo)) {
            throw new BusinessException("trainer.photo.error");
        }
        TrainerProfile p = profileOf(actor.getId());
        String stored;
        try {
            stored = files.store(photo);
        } catch (IOException e) {
            throw new BusinessException("trainer.photo.error");
        }
        String old = p.getPhotoFile();
        p.setPhotoFile(stored);
        if (old != null) {
            files.delete(old);
        }
        audit.log(actor, "TRAINER_PHOTO_CHANGE", "профиль тренера #" + p.getId());
    }

    /** Удаляет фото профиля: снова показываются инициалы. */
    @Transactional
    public void removePhoto(AppUserDetails actor) {
        TrainerProfile p = profileOf(actor.getId());
        if (p.getPhotoFile() != null) {
            files.delete(p.getPhotoFile());
            p.setPhotoFile(null);
            audit.log(actor, "TRAINER_PHOTO_REMOVE", "профиль тренера #" + p.getId());
        }
    }

    /** Путь к файлу фото для публичной раздачи; нет тренера или фото — 404. */
    @Transactional(readOnly = true)
    public Path photoPath(Long profileId) {
        TrainerProfile p = profiles.findById(profileId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (p.getPhotoFile() == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Path path = files.resolveStored(p.getPhotoFile());
        if (!java.nio.file.Files.exists(path)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return path;
    }

    @Transactional(readOnly = true)
    public TrainerProfile profileOf(Long userId) {
        return profiles.findByUserId(userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public TrainerProfileForm formOf(Long userId) {
        TrainerProfile p = profileOf(userId);
        TrainerProfileForm f = new TrainerProfileForm();
        f.setSpecialization(p.getSpecialization());
        f.setExperienceYears(p.getExperienceYears());
        f.setAbout(p.getAbout());
        f.setCertificates(p.getCertificates());
        return f;
    }

    @Transactional
    public void update(AppUserDetails actor, TrainerProfileForm f) {
        TrainerProfile p = profiles.findByUserId(actor.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        p.setSpecialization(f.getSpecialization().trim());
        p.setExperienceYears(f.getExperienceYears());
        p.setAbout(f.getAbout().trim());
        String certs = f.getCertificates() == null ? "" : f.getCertificates().trim();
        p.setCertificates(certs.isEmpty() ? null : certs);
        audit.log(actor, "TRAINER_PROFILE_UPDATE", "профиль тренера #" + p.getId());
    }
}

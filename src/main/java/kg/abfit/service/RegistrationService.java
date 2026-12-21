package kg.abfit.service;

import kg.abfit.domain.ApplicationStatus;
import kg.abfit.domain.Role;
import kg.abfit.domain.TrainerApplication;
import kg.abfit.domain.User;
import kg.abfit.repo.TrainerApplicationRepository;
import kg.abfit.repo.UserRepository;
import kg.abfit.web.RegistrationForm;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Locale;

@Service
public class RegistrationService {

    private final UserRepository users;
    private final TrainerApplicationRepository applications;
    private final PasswordEncoder encoder;
    private final FileStorageService files;

    public RegistrationService(UserRepository users, TrainerApplicationRepository applications,
                               PasswordEncoder encoder, FileStorageService files) {
        this.users = users;
        this.applications = applications;
        this.encoder = encoder;
        this.files = files;
    }

    /**
     * Регистрирует клиента. Если отмечено «Я тренер» — создаёт заявку со статусом «ожидает»;
     * до одобрения администратором пользователь работает как клиент (ТЗ 4.3).
     */
    @Transactional
    public User register(RegistrationForm f) {
        User u = new User();
        u.setFullName(f.getFullName().trim());
        u.setEmail(f.getEmail().trim().toLowerCase(Locale.ROOT));
        u.setPhone(f.getPhone().trim());
        u.setPasswordHash(encoder.encode(f.getPassword()));
        u.setRole(Role.CLIENT);
        users.saveAndFlush(u);

        if (f.isTrainer()) {
            final String stored = storeDocument(f);
            // если транзакция откатится — не оставляем файл на диске
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        files.delete(stored);
                    }
                }
            });

            TrainerApplication app = new TrainerApplication();
            app.setUser(u);
            app.setSpecialization(f.getSpecialization().trim());
            app.setExperienceYears(f.getExperienceYears());
            app.setAbout(f.getAbout().trim());
            app.setDocumentPath(stored);
            String original = StringUtils.cleanPath(String.valueOf(f.getDocument().getOriginalFilename()));
            app.setDocumentName(original.length() > 150 ? original.substring(0, 150) : original);
            app.setStatus(ApplicationStatus.PENDING);
            applications.save(app);
        }
        return u;
    }

    private String storeDocument(RegistrationForm f) {
        try {
            return files.store(f.getDocument());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

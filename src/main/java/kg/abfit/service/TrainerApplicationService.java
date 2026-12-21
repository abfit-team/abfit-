package kg.abfit.service;

import kg.abfit.domain.ApplicationStatus;
import kg.abfit.domain.Role;
import kg.abfit.domain.TrainerApplication;
import kg.abfit.domain.User;
import kg.abfit.repo.TrainerApplicationRepository;
import kg.abfit.repo.UserRepository;
import kg.abfit.web.forms.TrainerApplicationForm;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;
import org.springframework.validation.BindingResult;

import java.io.IOException;
import java.io.UncheckedIOException;

/** Заявка тренера, поданная зарегистрированным клиентом (ТЗ 4.3: до одобрения он остаётся клиентом). */
@Service
public class TrainerApplicationService {

    private final TrainerApplicationRepository applications;
    private final UserRepository users;
    private final FileStorageService files;

    public TrainerApplicationService(TrainerApplicationRepository applications, UserRepository users,
                                     FileStorageService files) {
        this.applications = applications;
        this.users = users;
        this.files = files;
    }

    /** Клиент может подать заявку, если ещё не тренер и нет заявки на рассмотрении. */
    @Transactional(readOnly = true)
    public boolean canApply(Long userId, Role role) {
        return role == Role.CLIENT && !applications.existsByUserIdAndStatus(userId, ApplicationStatus.PENDING);
    }

    /** Проверка документа (аннотации полей проверяются отдельно через @Valid). */
    public void validate(TrainerApplicationForm f, BindingResult br) {
        if (f.getDocument() == null || f.getDocument().isEmpty()) {
            br.rejectValue("document", "trainer.document.required");
        } else if (!files.isAllowed(f.getDocument())) {
            br.rejectValue("document", "trainer.document.invalid");
        }
    }

    @Transactional
    public TrainerApplication submit(Long userId, Role role, TrainerApplicationForm f) {
        if (!canApply(userId, role)) {
            throw new BusinessException("application.error.cannotApply");
        }
        User user = users.getReferenceById(userId);
        final String stored;
        try {
            stored = files.store(f.getDocument());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
        app.setUser(user);
        app.setSpecialization(f.getSpecialization().trim());
        app.setExperienceYears(f.getExperienceYears());
        app.setAbout(f.getAbout().trim());
        app.setDocumentPath(stored);
        String original = StringUtils.cleanPath(String.valueOf(f.getDocument().getOriginalFilename()));
        app.setDocumentName(original.length() > 150 ? original.substring(0, 150) : original);
        app.setStatus(ApplicationStatus.PENDING);
        return applications.save(app);
    }
}

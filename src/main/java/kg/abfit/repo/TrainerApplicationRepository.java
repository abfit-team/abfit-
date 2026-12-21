package kg.abfit.repo;

import kg.abfit.domain.ApplicationStatus;
import kg.abfit.domain.TrainerApplication;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface TrainerApplicationRepository extends JpaRepository<TrainerApplication, Long> {
    Optional<TrainerApplication> findFirstByUserIdOrderByCreatedAtDesc(Long userId);
    boolean existsByUserIdAndStatus(Long userId, ApplicationStatus status);
    long countByStatus(ApplicationStatus status);
    List<TrainerApplication> findAllByOrderByCreatedAtDesc();

    org.springframework.data.domain.Page<TrainerApplication> findAllByOrderByCreatedAtDesc(
            org.springframework.data.domain.Pageable pageable);
}

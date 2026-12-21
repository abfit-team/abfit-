package kg.abfit.repo;

import kg.abfit.domain.TrainingType;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface TrainingTypeRepository extends JpaRepository<TrainingType, Long> {
    List<TrainingType> findAllByOrderByNameAsc();
    List<TrainingType> findByGroupClassTrueOrderByNameAsc();
    Optional<TrainingType> findByNameIgnoreCase(String name);
    boolean existsByCategoryId(Long categoryId);
}

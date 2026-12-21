package kg.abfit.repo;

import jakarta.persistence.LockModeType;
import kg.abfit.domain.TrainerProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;

public interface TrainerProfileRepository extends JpaRepository<TrainerProfile, Long> {
    List<TrainerProfile> findAllByOrderByUserFullNameAsc();
    Optional<TrainerProfile> findByUserId(Long userId);

    /** Блокирует строку тренера до конца транзакции (см. HallRepository.lockById). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from TrainerProfile t where t.id = :id")
    Optional<TrainerProfile> lockById(@Param("id") Long id);
}

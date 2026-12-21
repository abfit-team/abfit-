package kg.abfit.repo;

import jakarta.persistence.LockModeType;
import kg.abfit.domain.Hall;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;

public interface HallRepository extends JpaRepository<Hall, Long> {
    List<Hall> findAllByOrderByNameAsc();
    Optional<Hall> findByNameIgnoreCase(String name);

    /** Блокирует строку зала до конца транзакции: два одновременных создания занятий не пересекутся. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from Hall h where h.id = :id")
    Optional<Hall> lockById(@Param("id") Long id);
}

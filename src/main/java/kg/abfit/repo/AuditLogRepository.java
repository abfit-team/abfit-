package kg.abfit.repo;

import kg.abfit.domain.AuditLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {
    Page<AuditLog> findAllByOrderByCreatedAtDesc(Pageable pageable);

    /** Удаляет записи старше срока хранения. */
    @Modifying
    @Query("delete from AuditLog l where l.createdAt < :before")
    int deleteOlderThan(@Param("before") Instant before);
}

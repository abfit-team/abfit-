package kg.abfit.repo;

import kg.abfit.domain.PasswordResetToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {

    Optional<PasswordResetToken> findByTokenHash(String tokenHash);

    /** Есть ли недавно созданная ссылка у пользователя (защита от рассылки писем по кругу). */
    boolean existsByUserIdAndCreatedAtAfter(Long userId, Instant moment);

    @Modifying
    @Query("delete from PasswordResetToken t where t.user.id = :userId")
    int deleteByUser(@Param("userId") Long userId);

    @Modifying
    @Query("delete from PasswordResetToken t where t.expiresAt < :moment")
    int deleteExpired(@Param("moment") Instant moment);
}

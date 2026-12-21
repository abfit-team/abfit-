package kg.abfit.repo;

import kg.abfit.domain.Review;
import kg.abfit.domain.ReviewStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ReviewRepository extends JpaRepository<Review, Long>, JpaSpecificationExecutor<Review> {

    boolean existsByBookingId(Long bookingId);

    boolean existsByPersonalRequestId(Long personalRequestId);

    List<Review> findByClientIdOrderByCreatedAtDesc(Long clientId);

    /** Опубликованные отзывы о тренере, сначала новые. */
    Page<Review> findByTrainerIdAndStatusOrderByCreatedAtDesc(Long trainerId, ReviewStatus status, Pageable pageable);

    long countByTrainerIdAndStatus(Long trainerId, ReviewStatus status);

    long countByStatus(ReviewStatus status);

    /** Средняя оценка по опубликованным отзывам; null, если отзывов нет. */
    @Query("select avg(r.rating) from Review r where r.trainer.id = :trainerId "
            + "and r.status = kg.abfit.domain.ReviewStatus.PUBLISHED")
    Double averageRating(@Param("trainerId") Long trainerId);

    /** Для администратора: отзывы в нужном статусе, сначала старые (их нужно обработать первыми). */
    Page<Review> findByStatusOrderByCreatedAtAsc(ReviewStatus status, Pageable pageable);

    Page<Review> findAllByOrderByCreatedAtDesc(Pageable pageable);
}

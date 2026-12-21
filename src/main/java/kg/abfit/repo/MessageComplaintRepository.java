package kg.abfit.repo;

import kg.abfit.domain.ComplaintStatus;
import kg.abfit.domain.MessageComplaint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface MessageComplaintRepository extends JpaRepository<MessageComplaint, Long>, JpaSpecificationExecutor<MessageComplaint> {

    boolean existsByMessageIdAndReporterId(Long messageId, Long reporterId);

    long countByStatus(ComplaintStatus status);

    org.springframework.data.domain.Page<MessageComplaint> findByStatusOrderByCreatedAtAsc(
            ComplaintStatus status, org.springframework.data.domain.Pageable pageable);

    org.springframework.data.domain.Page<MessageComplaint> findAllByOrderByCreatedAtDesc(
            org.springframework.data.domain.Pageable pageable);

    /** Из перечисленных сообщений — те, на которые пользователь уже пожаловался. */
    @Query("select c.message.id from MessageComplaint c where c.reporter.id = :reporterId and c.message.id in :ids")
    List<Long> findComplainedMessageIds(@Param("reporterId") Long reporterId, @Param("ids") Collection<Long> ids);
}

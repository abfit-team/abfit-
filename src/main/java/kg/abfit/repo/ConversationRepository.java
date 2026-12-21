package kg.abfit.repo;

import kg.abfit.domain.Conversation;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface ConversationRepository extends JpaRepository<Conversation, Long> {

    Optional<Conversation> findByClientIdAndTrainerId(Long clientId, Long trainerProfileId);

    List<Conversation> findByClientIdOrderByLastMessageAtDesc(Long clientId);

    List<Conversation> findByTrainerUserIdOrderByLastMessageAtDesc(Long trainerUserId);
}

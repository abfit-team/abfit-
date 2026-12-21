package kg.abfit.service;

import kg.abfit.domain.User;
import kg.abfit.repo.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Цель тренировок клиента: её (и имя) видит тренер в списке записавшихся и в запросах (ТЗ 4.3, 7.4). */
@Service
public class ClientProfileService {

    public static final int GOAL_LENGTH = 200;

    private final UserRepository users;

    public ClientProfileService(UserRepository users) {
        this.users = users;
    }

    @Transactional(readOnly = true)
    public String goalOf(Long userId) {
        return users.findById(userId).map(User::getTrainingGoal).orElse(null);
    }

    @Transactional
    public void updateGoal(Long userId, String goal) {
        User u = users.findById(userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String g = goal == null ? "" : goal.strip();
        if (g.length() > GOAL_LENGTH) {
            throw new BusinessException("goal.error.length", GOAL_LENGTH);
        }
        u.setTrainingGoal(g.isEmpty() ? null : g);
    }
}

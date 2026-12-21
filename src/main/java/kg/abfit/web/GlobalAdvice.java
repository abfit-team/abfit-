package kg.abfit.web;

import jakarta.servlet.http.HttpServletRequest;
import kg.abfit.domain.Role;
import kg.abfit.service.AppUserDetails;
import kg.abfit.service.ChatService;
import kg.abfit.service.NotificationService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@ControllerAdvice
public class GlobalAdvice {

    private final ChatService chat;
    private final NotificationService notifications;

    public GlobalAdvice(ChatService chat, NotificationService notifications) {
        this.chat = chat;
        this.notifications = notifications;
    }

    /** Непрочитанные уведомления — число на колокольчике в меню. */
    @ModelAttribute("notifUnread")
    public Long notifUnread(@AuthenticationPrincipal AppUserDetails user) {
        return user == null ? 0L : notifications.unread(user.getId());
    }

    /** Непрочитанные сообщения чата — значок в меню (только клиенту и тренеру). */
    @ModelAttribute("chatUnread")
    public Long chatUnread(@AuthenticationPrincipal AppUserDetails user) {
        if (user == null || user.getRole() == Role.ADMIN) {
            return 0L;
        }
        return chat.unreadTotal(user.getId());
    }

    /** Путь текущей страницы — для подсветки пункта меню. */
    @ModelAttribute("currentPath")
    public String currentPath(HttpServletRequest request) {
        return request.getRequestURI();
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public String tooLarge(RedirectAttributes ra) {
        ra.addFlashAttribute("flashKey", "flash.upload.toolarge");
        ra.addFlashAttribute("flashType", "danger");
        return "redirect:/register";
    }
}

package kg.abfit.web;

import kg.abfit.service.AppUserDetails;
import kg.abfit.service.NotificationService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Просмотр уведомлений (ТЗ 4.2): список постранично, фильтры «непрочитанные» и по виду, «прочитано», «прочитать все»,
 * открытие уведомления. Доступны любому вошедшему пользователю, каждый видит только свои.
 */
@Controller
public class NotificationController {

    private static final int PAGE_SIZE = 20;

    private final NotificationService notifications;

    public NotificationController(NotificationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping("/notifications")
    public String list(@AuthenticationPrincipal AppUserDetails user,
                       @RequestParam(required = false, defaultValue = "all") String filter,
                       @RequestParam(required = false, defaultValue = "") String kind,
                       @RequestParam(required = false, defaultValue = "0") int page, Model model) {
        boolean unreadOnly = "unread".equals(filter);
        var data = notifications.page(user.getId(), kind, unreadOnly, page, PAGE_SIZE);
        model.addAttribute("items", data.items());
        model.addAttribute("unreadCount", data.unread());
        model.addAttribute("totalCount", data.total());
        model.addAttribute("kinds", data.kinds());
        model.addAttribute("filter", unreadOnly ? "unread" : "all");
        model.addAttribute("kind", kind.trim());
        return "notifications";
    }

    @PostMapping("/notifications/read-all")
    public String readAll(@AuthenticationPrincipal AppUserDetails user) {
        notifications.markAllRead(user.getId());
        return "redirect:/notifications";
    }

    @PostMapping("/notifications/{id}/read")
    public String read(@PathVariable Long id, @RequestParam(required = false, defaultValue = "all") String filter,
                       @RequestParam(required = false, defaultValue = "") String kind,
                       @AuthenticationPrincipal AppUserDetails user) {
        notifications.markRead(user.getId(), id);
        return "redirect:/notifications" + query(filter, kind);
    }

    /** Открыть уведомление: оно отмечается прочитанным, пользователь попадает на связанную страницу. */
    @GetMapping("/notifications/{id}/open")
    public String open(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user) {
        return "redirect:" + notifications.open(user.getId(), id);
    }

    /** Сохраняет выбранные фильтры при возврате на список (значения проверяются, чтобы не подставить лишнее). */
    private static String query(String filter, String kind) {
        StringBuilder sb = new StringBuilder();
        if ("unread".equals(filter)) {
            sb.append("?filter=unread");
        }
        if (kind != null && kind.matches("[A-Z_]{1,40}")) {
            sb.append(sb.length() == 0 ? "?" : "&").append("kind=").append(kind);
        }
        return sb.toString();
    }
}

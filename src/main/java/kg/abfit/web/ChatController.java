package kg.abfit.web;

import kg.abfit.service.AppUserDetails;
import kg.abfit.service.BusinessException;
import kg.abfit.service.ChatService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Чат клиента с тренером (ТЗ 4.2, 4.3). Доступен клиентам и тренерам (SecurityConfig);
 * участие в диалоге проверяет ChatService — чужой диалог (в том числе администратору) не открывается.
 */
@Controller
public class ChatController {

    private final ChatService chat;

    public ChatController(ChatService chat) {
        this.chat = chat;
    }

    @GetMapping("/chat")
    public String list(@AuthenticationPrincipal AppUserDetails user, Model model) {
        model.addAttribute("conversations", chat.list(user));
        return "chat/list";
    }

    @GetMapping("/chat/{id}")
    public String open(@PathVariable Long id, @RequestParam(required = false, defaultValue = "0") int page,
                       @AuthenticationPrincipal AppUserDetails user, Model model) {
        model.addAttribute("chat", chat.open(user, id, page));
        // диалог только что отмечен прочитанным — обновляем значок в меню
        model.addAttribute("chatUnread", chat.unreadTotal(user.getId()));
        model.addAttribute("maxLength", kg.abfit.domain.ChatMessage.MAX_LENGTH);
        return "chat/conversation";
    }

    @PostMapping("/chat/{id}")
    public String send(@PathVariable Long id, @RequestParam(required = false, defaultValue = "") String text,
                       @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            chat.send(user, id, text);
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
            ra.addFlashAttribute("draft", text);
        }
        return "redirect:/chat/" + id + "#bottom";
    }

    /** Кнопка «Написать тренеру» на странице тренера. */
    @PostMapping("/chat/start/{trainerId}")
    public String start(@PathVariable Long trainerId, @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            return "redirect:/chat/" + chat.startWithTrainer(user, trainerId);
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
            return "redirect:/trainers/" + trainerId;
        }
    }

    /** Кнопка «Пожаловаться» на сообщение собеседника. */
    @PostMapping("/chat/messages/{id}/complain")
    public String complain(@PathVariable Long id, @RequestParam(required = false, defaultValue = "") String reason,
                           @RequestParam(required = false) Long chatId,
                           @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        try {
            Long conversationId = chat.complain(user, id, reason);
            Flash.success(ra, "flash.chat.complained");
            return "redirect:/chat/" + conversationId;
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
            return chatId == null ? "redirect:/chat" : "redirect:/chat/" + chatId;
        }
    }
}

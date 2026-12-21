package kg.abfit.web;

import kg.abfit.service.AppUserDetails;
import kg.abfit.service.BusinessException;
import kg.abfit.service.PaymentService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.math.BigDecimal;

/** Платежи клиента: история, страница результата и приём подписанных уведомлений платёжной системы. */
@Controller
public class PaymentController {

    private final PaymentService payments;

    public PaymentController(PaymentService payments) {
        this.payments = payments;
    }

    @GetMapping("/account/payments")
    public String history(@AuthenticationPrincipal AppUserDetails user,
                          @org.springframework.web.bind.annotation.RequestParam(required = false, defaultValue = "0") int page,
                          Model model) {
        model.addAttribute("payments", payments.history(user.getId(), page, 20));
        return "account-payments";
    }

    /** Страница результата: клиент возвращается сюда со страницы провайдера. */
    @GetMapping("/payments/{ref}")
    public String result(@PathVariable String ref, @AuthenticationPrincipal AppUserDetails user, Model model) {
        model.addAttribute("pay", payments.getOwned(ref, user.getId()));
        return "payment-result";
    }

    /**
     * Уведомление провайдера (server-to-server). Доступно без входа, но защищено подписью (CSRF-токен для
     * этого адреса не требуется). Повторное уведомление безопасно: возвращает 200 и ничего не меняет.
     */
    @PostMapping("/payments/callback")
    @ResponseBody
    public ResponseEntity<String> callback(@RequestParam String ref, @RequestParam String status,
                                           @RequestParam BigDecimal amount, @RequestParam String signature) {
        try {
            payments.handleCallback(ref, status, amount, signature);
            return ResponseEntity.ok("OK");
        } catch (BusinessException e) {
            return ResponseEntity.badRequest().body(e.getKey());
        }
    }
}

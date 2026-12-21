package kg.abfit.web;

import kg.abfit.domain.PaymentStatus;
import kg.abfit.service.AppUserDetails;
import kg.abfit.service.BusinessException;
import kg.abfit.service.PaymentService;
import kg.abfit.service.PaymentSignature;
import kg.abfit.service.Views.PaymentView;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Имитация страницы внешней платёжной системы (тестовый режим sandbox). Здесь клиент «вводит карту» на стороне
 * провайдера — приложение данных карты не видит. Нажатие кнопки формирует подписанное уведомление так же,
 * как это сделал бы настоящий провайдер, и передаёт его в {@link PaymentService#handleCallback}.
 */
@Controller
public class SandboxProviderController {

    private final PaymentService payments;
    private final PaymentSignature signature;

    public SandboxProviderController(PaymentService payments, PaymentSignature signature) {
        this.payments = payments;
        this.signature = signature;
    }

    @GetMapping("/sandbox-pay/{ref}")
    public String page(@PathVariable String ref, @AuthenticationPrincipal AppUserDetails user, Model model) {
        PaymentView pay = payments.getOwned(ref, user.getId());
        if (pay.status() != PaymentStatus.CREATED) {
            return "redirect:/payments/" + ref; // платёж уже обработан
        }
        model.addAttribute("pay", pay);
        return "sandbox-pay";
    }

    @PostMapping("/sandbox-pay/{ref}")
    public String submit(@PathVariable String ref, @RequestParam String outcome,
                         @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        PaymentView pay = payments.getOwned(ref, user.getId());
        String status = "PAID".equals(outcome) ? "PAID" : "FAILED";
        try {
            payments.handleCallback(ref, status, pay.amount(), signature.sign(ref, status, pay.amount()));
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/payments/" + ref;
    }
}

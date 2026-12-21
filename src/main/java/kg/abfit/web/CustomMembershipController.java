package kg.abfit.web;

import kg.abfit.service.AppUserDetails;
import kg.abfit.service.BusinessException;
import kg.abfit.service.CustomMembershipService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Запрос индивидуального абонемента (ТЗ 4.2): форма, список запросов и оплата согласованных условий. Только CLIENT. */
@Controller
public class CustomMembershipController {

    private final CustomMembershipService custom;

    public CustomMembershipController(CustomMembershipService custom) {
        this.custom = custom;
    }

    @GetMapping("/account/custom-membership")
    public String page(@AuthenticationPrincipal AppUserDetails user, Model model) {
        model.addAttribute("requests", custom.forClient(user.getId()));
        model.addAttribute("max", CustomMembershipService.DESCRIPTION_MAX);
        return "account-custom-membership";
    }

    @PostMapping("/account/custom-membership")
    public String submit(@AuthenticationPrincipal AppUserDetails user,
                         @RequestParam(required = false, defaultValue = "") String description, RedirectAttributes ra) {
        try {
            custom.submit(user, description);
            Flash.success(ra, "flash.custom.sent");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        }
        return "redirect:/account/custom-membership";
    }
}

package kg.abfit.web.admin;

import jakarta.validation.Valid;
import kg.abfit.domain.MembershipKind;
import kg.abfit.service.AdminMembershipService;
import kg.abfit.service.AppUserDetails;
import kg.abfit.service.BusinessException;
import kg.abfit.web.Flash;
import kg.abfit.web.forms.DiscountForm;
import kg.abfit.web.forms.MembershipTypeForm;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Админ-панель: типы абонементов, цены и скидки. */
@Controller
@RequestMapping("/admin")
public class AdminMembershipController {

    private final AdminMembershipService service;

    public AdminMembershipController(AdminMembershipService service) {
        this.service = service;
    }

    // ================= типы абонементов и цены =================

    @GetMapping("/memberships")
    public String memberships(@RequestParam(required = false) Long edit, Model model) {
        model.addAttribute("form", edit == null ? new MembershipTypeForm() : service.typeForm(edit));
        typeLists(model);
        return "admin/memberships";
    }

    @PostMapping("/memberships")
    public String saveType(@AuthenticationPrincipal AppUserDetails user,
                           @Valid @ModelAttribute("form") MembershipTypeForm form, BindingResult result,
                           Model model, RedirectAttributes ra) {
        if (!result.hasErrors()) {
            try {
                service.saveType(form, user);
            } catch (BusinessException e) {
                result.reject(e.getKey(), e.getArgs(), e.getKey());
            }
        }
        if (result.hasErrors()) {
            typeLists(model);
            return "admin/memberships";
        }
        Flash.success(ra, "flash.saved");
        return "redirect:/admin/memberships";
    }

    @PostMapping("/memberships/{id}/toggle")
    public String toggleType(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        service.toggleType(id, user);
        Flash.success(ra, "flash.saved");
        return "redirect:/admin/memberships";
    }

    private void typeLists(Model model) {
        model.addAttribute("types", service.types());
        model.addAttribute("kinds", MembershipKind.values());
    }

    // ================= скидки =================

    @GetMapping("/discounts")
    public String discounts(@RequestParam(required = false) Long edit, Model model) {
        model.addAttribute("form", edit == null ? new DiscountForm() : service.discountForm(edit));
        discountLists(model);
        return "admin/discounts";
    }

    @PostMapping("/discounts")
    public String saveDiscount(@AuthenticationPrincipal AppUserDetails user,
                               @Valid @ModelAttribute("form") DiscountForm form, BindingResult result,
                               Model model, RedirectAttributes ra) {
        if (!result.hasErrors()) {
            try {
                service.saveDiscount(form, user);
            } catch (BusinessException e) {
                result.reject(e.getKey(), e.getArgs(), e.getKey());
            }
        }
        if (result.hasErrors()) {
            discountLists(model);
            return "admin/discounts";
        }
        Flash.success(ra, "flash.saved");
        return "redirect:/admin/discounts";
    }

    @PostMapping("/discounts/{id}/toggle")
    public String toggleDiscount(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user,
                                 RedirectAttributes ra) {
        service.toggleDiscount(id, user);
        Flash.success(ra, "flash.saved");
        return "redirect:/admin/discounts";
    }

    @PostMapping("/discounts/{id}/delete")
    public String deleteDiscount(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user,
                                 RedirectAttributes ra) {
        service.deleteDiscount(id, user);
        Flash.success(ra, "flash.deleted");
        return "redirect:/admin/discounts";
    }

    private void discountLists(Model model) {
        model.addAttribute("discounts", service.discounts());
        model.addAttribute("types", service.types());
    }
}

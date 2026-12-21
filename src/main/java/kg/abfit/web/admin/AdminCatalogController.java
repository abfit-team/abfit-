package kg.abfit.web.admin;

import jakarta.validation.Valid;
import kg.abfit.service.AdminCatalogService;
import kg.abfit.service.AppUserDetails;
import kg.abfit.service.BusinessException;
import kg.abfit.web.Flash;
import kg.abfit.web.forms.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Админ-панель: залы, инвентарь, категории программ и типы тренировок.
 * На каждой странице список и форма вместе; «Изменить» открывает страницу с параметром ?edit=id.
 */
@Controller
@RequestMapping("/admin")
public class AdminCatalogController {

    private final AdminCatalogService catalog;

    public AdminCatalogController(AdminCatalogService catalog) {
        this.catalog = catalog;
    }

    // ================= залы =================

    @GetMapping("/halls")
    public String halls(@RequestParam(required = false) Long edit, Model model) {
        model.addAttribute("form", edit == null ? new HallForm() : catalog.hallForm(edit));
        model.addAttribute("halls", catalog.halls());
        return "admin/halls";
    }

    @PostMapping("/halls")
    public String saveHall(@AuthenticationPrincipal AppUserDetails user,
                           @Valid @ModelAttribute("form") HallForm form, BindingResult result,
                           Model model, RedirectAttributes ra) {
        if (!result.hasErrors()) {
            try {
                catalog.saveHall(form, user);
            } catch (BusinessException e) {
                result.reject(e.getKey(), e.getArgs(), e.getKey());
            }
        }
        if (result.hasErrors()) {
            model.addAttribute("halls", catalog.halls());
            return "admin/halls";
        }
        Flash.success(ra, "flash.saved");
        return "redirect:/admin/halls";
    }

    @PostMapping("/halls/{id}/delete")
    public String deleteHall(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        return delete(() -> catalog.deleteHall(id, user), ra, "redirect:/admin/halls");
    }

    // ================= инвентарь =================

    @GetMapping("/equipment")
    public String equipment(@RequestParam(required = false) Long edit, Model model) {
        model.addAttribute("form", edit == null ? new EquipmentForm() : catalog.equipmentForm(edit));
        equipmentLists(model);
        return "admin/equipment";
    }

    @PostMapping("/equipment")
    public String saveEquipment(@AuthenticationPrincipal AppUserDetails user,
                                @Valid @ModelAttribute("form") EquipmentForm form, BindingResult result,
                                Model model, RedirectAttributes ra) {
        if (!result.hasErrors()) {
            try {
                catalog.saveEquipment(form, user);
            } catch (BusinessException e) {
                result.reject(e.getKey(), e.getArgs(), e.getKey());
            }
        }
        if (result.hasErrors()) {
            equipmentLists(model);
            return "admin/equipment";
        }
        Flash.success(ra, "flash.saved");
        return "redirect:/admin/equipment";
    }

    @PostMapping("/equipment/{id}/delete")
    public String deleteEquipment(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user,
                                  RedirectAttributes ra) {
        return delete(() -> catalog.deleteEquipment(id, user), ra, "redirect:/admin/equipment");
    }

    private void equipmentLists(Model model) {
        model.addAttribute("items", catalog.equipment());
        model.addAttribute("halls", catalog.halls());
    }

    // ================= категории =================

    @GetMapping("/categories")
    public String categories(@RequestParam(required = false) Long edit, Model model) {
        model.addAttribute("form", edit == null ? new CategoryForm() : catalog.categoryForm(edit));
        model.addAttribute("categories", catalog.categories());
        return "admin/categories";
    }

    @PostMapping("/categories")
    public String saveCategory(@AuthenticationPrincipal AppUserDetails user,
                               @Valid @ModelAttribute("form") CategoryForm form, BindingResult result,
                               Model model, RedirectAttributes ra) {
        if (!result.hasErrors()) {
            try {
                catalog.saveCategory(form, user);
            } catch (BusinessException e) {
                result.reject(e.getKey(), e.getArgs(), e.getKey());
            }
        }
        if (result.hasErrors()) {
            model.addAttribute("categories", catalog.categories());
            return "admin/categories";
        }
        Flash.success(ra, "flash.saved");
        return "redirect:/admin/categories";
    }

    @PostMapping("/categories/{id}/delete")
    public String deleteCategory(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user,
                                 RedirectAttributes ra) {
        return delete(() -> catalog.deleteCategory(id, user), ra, "redirect:/admin/categories");
    }

    // ================= типы тренировок =================

    @GetMapping("/types")
    public String types(@RequestParam(required = false) Long edit, Model model) {
        model.addAttribute("form", edit == null ? new TypeForm() : catalog.typeForm(edit));
        typeLists(model);
        return "admin/types";
    }

    @PostMapping("/types")
    public String saveType(@AuthenticationPrincipal AppUserDetails user,
                           @Valid @ModelAttribute("form") TypeForm form, BindingResult result,
                           Model model, RedirectAttributes ra) {
        if (!result.hasErrors()) {
            try {
                catalog.saveType(form, user);
            } catch (BusinessException e) {
                result.reject(e.getKey(), e.getArgs(), e.getKey());
            }
        }
        if (result.hasErrors()) {
            typeLists(model);
            return "admin/types";
        }
        Flash.success(ra, "flash.saved");
        return "redirect:/admin/types";
    }

    @PostMapping("/types/{id}/delete")
    public String deleteType(@PathVariable Long id, @AuthenticationPrincipal AppUserDetails user, RedirectAttributes ra) {
        return delete(() -> catalog.deleteType(id, user), ra, "redirect:/admin/types");
    }

    private void typeLists(Model model) {
        model.addAttribute("types", catalog.types());
        model.addAttribute("categories", catalog.categories());
    }

    // ================= общее =================

    /** Удаление с понятным сообщением, если запись используется (в том числе при гонке на уровне базы). */
    private static String delete(Runnable action, RedirectAttributes ra, String redirect) {
        try {
            action.run();
            Flash.success(ra, "flash.deleted");
        } catch (BusinessException e) {
            Flash.error(ra, e.getKey());
        } catch (DataIntegrityViolationException e) {
            Flash.error(ra, "catalog.error.inUse");
        }
        return redirect;
    }
}

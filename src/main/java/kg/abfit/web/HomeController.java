package kg.abfit.web;

import kg.abfit.service.CatalogService;
import kg.abfit.service.ScheduleService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class HomeController {

    private final CatalogService catalog;
    private final ScheduleService schedule;

    public HomeController(CatalogService catalog, ScheduleService schedule) {
        this.catalog = catalog;
        this.schedule = schedule;
    }

    @GetMapping("/")
    public String home(Model model) {
        model.addAttribute("categories", catalog.categoriesWithTypes());
        model.addAttribute("sessions", schedule.upcoming(4));
        model.addAttribute("trainers", catalog.trainers().stream().limit(4).toList());
        model.addAttribute("memberships", catalog.memberships());
        return "index";
    }
}

package kg.abfit.web;

import kg.abfit.service.CatalogService;
import kg.abfit.service.ReviewService;
import kg.abfit.service.ScheduleService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/** Публичный каталог для гостя: направления, тренеры, залы и инвентарь, цены. */
@Controller
public class CatalogController {

    private final CatalogService catalog;
    private final ScheduleService schedule;
    private final ReviewService reviews;

    public CatalogController(CatalogService catalog, ScheduleService schedule, ReviewService reviews) {
        this.catalog = catalog;
        this.schedule = schedule;
        this.reviews = reviews;
    }

    @GetMapping("/trainings")
    public String trainings(Model model) {
        model.addAttribute("categories", catalog.categoriesWithTypes());
        return "trainings";
    }

    @GetMapping("/trainers")
    public String trainers(Model model) {
        model.addAttribute("trainers", catalog.trainers());
        return "trainers";
    }

    @GetMapping("/trainers/{id}")
    public String trainer(@PathVariable Long id, Model model) {
        model.addAttribute("trainer", catalog.trainer(id));
        model.addAttribute("sessions", schedule.upcomingForTrainer(id, 5));
        model.addAttribute("rating", reviews.stats(id));
        model.addAttribute("reviews", reviews.published(id, 0, ReviewService.PUBLIC_LIMIT));
        return "trainer";
    }

    @GetMapping("/halls")
    public String halls(Model model) {
        model.addAttribute("halls", catalog.hallsWithEquipment());
        return "halls";
    }

    @GetMapping("/prices")
    public String prices(Model model) {
        model.addAttribute("memberships", catalog.memberships());
        return "prices";
    }
}

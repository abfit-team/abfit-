package kg.abfit.web.admin;

import kg.abfit.domain.PaymentStatus;
import kg.abfit.service.AdminPaymentService;
import kg.abfit.service.Filters;
import kg.abfit.service.ReportService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.LocalDate;

/**
 * Админ-панель, этап 100% (Болотбекова А.Р.): таблица платежей с поиском и фильтрами и отчёты за период.
 * Весь префикс /admin/** доступен только администратору (SecurityConfig).
 */
@Controller
@RequestMapping("/admin")
public class AdminReportsController {

    private static final int PAGE_SIZE = 20;

    private final AdminPaymentService payments;
    private final ReportService reports;

    public AdminReportsController(AdminPaymentService payments, ReportService reports) {
        this.payments = payments;
        this.reports = reports;
    }

    // ---------- платежи ----------

    @GetMapping("/payments")
    public String payments(@RequestParam(required = false, defaultValue = "") String q,
                           @RequestParam(required = false, defaultValue = "") String status,
                           @RequestParam(required = false, defaultValue = "") String kind,
                           @RequestParam(required = false, defaultValue = "") String from,
                           @RequestParam(required = false, defaultValue = "") String to,
                           @RequestParam(required = false, defaultValue = "") String manual,
                           @RequestParam(required = false, defaultValue = "0") int page, Model model) {
        PaymentStatus st = Filters.enumOf(PaymentStatus.class, status);
        String k = "MEMBERSHIP".equals(kind) || "PERSONAL".equals(kind) ? kind : "";
        LocalDate fromDate = Filters.date(from);
        LocalDate toDate = Filters.date(to);
        boolean manualOnly = "1".equals(manual);
        model.addAttribute("items", payments.search(q, st, k, fromDate, toDate, manualOnly, page, PAGE_SIZE));
        model.addAttribute("q", q);
        model.addAttribute("status", st == null ? "" : st.name());
        model.addAttribute("kind", k);
        model.addAttribute("from", Filters.dateText(fromDate));
        model.addAttribute("to", Filters.dateText(toDate));
        model.addAttribute("manual", manualOnly ? "1" : "");
        model.addAttribute("statuses", PaymentStatus.values());
        return "admin/payments";
    }

    // ---------- отчёты ----------

    @GetMapping("/reports")
    public String reports(@RequestParam(required = false, defaultValue = "") String from,
                          @RequestParam(required = false, defaultValue = "") String to, Model model) {
        LocalDate fromDate = Filters.date(from);
        LocalDate toDate = Filters.date(to);
        ReportService.Report report = reports.build(fromDate, toDate);
        model.addAttribute("report", report);
        model.addAttribute("from", Filters.dateText(report.from()));
        model.addAttribute("to", Filters.dateText(report.to()));
        return "admin/reports";
    }
}

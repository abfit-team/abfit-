package kg.abfit.web;

import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Короткие сообщения после перенаправления; ключ — код из messages.properties. */
public final class Flash {
    private Flash() {}

    public static void success(RedirectAttributes ra, String key) {
        ra.addFlashAttribute("flashKey", key);
        ra.addFlashAttribute("flashType", "success");
    }

    public static void error(RedirectAttributes ra, String key) {
        ra.addFlashAttribute("flashKey", key);
        ra.addFlashAttribute("flashType", "danger");
    }
}

package kg.abfit.web;

import kg.abfit.service.TrainerService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.nio.file.Path;
import java.time.Duration;

/**
 * Публичное фото тренера (ТЗ 4.3: публичный профиль). Раздаётся только файл фото профиля; документы тренеров
 * по HTTP не отдаются. Адрес содержит версию файла, поэтому браузер может кэшировать фото надолго.
 */
@Controller
public class TrainerPhotoController {

    private final TrainerService trainers;

    public TrainerPhotoController(TrainerService trainers) {
        this.trainers = trainers;
    }

    @GetMapping("/trainers/{id}/photo")
    public ResponseEntity<Resource> photo(@PathVariable Long id) {
        Path path = trainers.photoPath(id);
        MediaType type = path.toString().endsWith(".png") ? MediaType.IMAGE_PNG : MediaType.IMAGE_JPEG;
        return ResponseEntity.ok().contentType(type)
                .cacheControl(CacheControl.maxAge(Duration.ofDays(30)).cachePublic())
                .header("X-Content-Type-Options", "nosniff")
                .body(new FileSystemResource(path));
    }
}

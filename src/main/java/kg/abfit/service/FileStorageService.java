package kg.abfit.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Хранение документов тренеров. Тип файла определяется по содержимому (PDF, JPEG, PNG),
 * а не по имени; на диск файл пишется под случайным именем и по HTTP не раздаётся.
 */
@Service
public class FileStorageService {

    public static final long MAX_SIZE = 5L * 1024 * 1024;

    private final Path root;

    public FileStorageService(@Value("${app.upload-dir}") String dir) {
        this.root = Path.of(dir).toAbsolutePath().normalize();
    }

    /** Допустимый файл: не пустой, до 5 МБ, PDF/JPEG/PNG по сигнатуре. */
    public boolean isAllowed(MultipartFile file) {
        return file != null && !file.isEmpty() && file.getSize() <= MAX_SIZE && detectExtension(file) != null;
    }

    /** Максимальный размер фото профиля. */
    public static final long MAX_PHOTO_SIZE = 2L * 1024 * 1024;

    /** Допустимое фото профиля: не пустое, до 2 МБ, только JPEG или PNG (PDF не подходит). */
    public boolean isPhotoAllowed(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > MAX_PHOTO_SIZE) {
            return false;
        }
        String ext = detectExtension(file);
        return "jpg".equals(ext) || "png".equals(ext);
    }

    /** Сохраняет файл и возвращает его имя на диске. */
    public String store(MultipartFile file) throws IOException {
        String ext = detectExtension(file);
        if (ext == null) {
            throw new IOException("Unsupported file type");
        }
        Files.createDirectories(root);
        String stored = UUID.randomUUID() + "." + ext;
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, root.resolve(stored));
        }
        return stored;
    }

    /** Файл заявки для скачивания администратором. Имя берётся из базы и дополнительно проверяется. */
    public Path resolveStored(String storedName) {
        if (storedName == null || !storedName.matches("^[0-9a-f-]{36}\\.(pdf|jpg|png)$")) {
            throw new IllegalArgumentException("Bad stored name");
        }
        Path p = root.resolve(storedName).normalize();
        if (!p.startsWith(root)) {
            throw new IllegalArgumentException("Bad path");
        }
        return p;
    }

    public void delete(String storedName) {
        try {
            Files.deleteIfExists(root.resolve(storedName).normalize());
        } catch (IOException ignored) {
            // файл-сирота не критичен
        }
    }

    private String detectExtension(MultipartFile file) {
        byte[] h = new byte[8];
        int n;
        try (InputStream in = file.getInputStream()) {
            n = in.readNBytes(h, 0, h.length);
        } catch (IOException e) {
            return null;
        }
        if (n >= 4 && h[0] == '%' && h[1] == 'P' && h[2] == 'D' && h[3] == 'F') {
            return "pdf";
        }
        if (n >= 3 && (h[0] & 0xFF) == 0xFF && (h[1] & 0xFF) == 0xD8 && (h[2] & 0xFF) == 0xFF) {
            return "jpg";
        }
        if (n >= 4 && (h[0] & 0xFF) == 0x89 && h[1] == 'P' && h[2] == 'N' && h[3] == 'G') {
            return "png";
        }
        return null;
    }
}

package org.example.file_compressor.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Borra del disco los ZIP cuya caducidad ya pasó.
 * El intervalo es {@code app.storage.cleanup-interval} (también como retraso inicial,
 * para no barrer en el arranque de cada test o reinicio inmediato).
 * En tests: {@code spring.task.scheduling.enabled=false}.
 */
@Component
public class ExpiredArchiveCleanupJob {

    private final StorageService storageService;

    public ExpiredArchiveCleanupJob(StorageService storageService) {
        this.storageService = storageService;
    }

    @Scheduled(
            initialDelayString = "${app.storage.cleanup-interval:15m}",
            fixedDelayString = "${app.storage.cleanup-interval:15m}")
    public void run() {
        storageService.deleteExpired();
    }
}

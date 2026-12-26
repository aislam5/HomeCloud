package com.homecloud.files;

import com.homecloud.storage.UploadStorage;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class UploadRecovery {
    private static final Logger LOG = LoggerFactory.getLogger(UploadRecovery.class);

    private final FileRepository files;
    private final FileService service;
    private final UploadStorage storage;

    UploadRecovery(FileRepository files, FileService service, UploadStorage storage) {
        this.files = files;
        this.service = service;
        this.storage = storage;
    }

    @Scheduled(initialDelayString = "${homecloud.storage.recovery-delay-ms:60000}",
            fixedDelayString = "${homecloud.storage.recovery-delay-ms:60000}")
    public void reconcile() {
        for (var reservation : files.dueForRecovery()) {
            try {
                var lease = storage.tryLock(reservation.key());
                if (lease.isEmpty()) {
                    files.deferRecovery(reservation);
                    continue;
                }
                try (var held = lease.get()) {
                    service.cleanup(reservation.owner(), reservation.key());
                }
            } catch (IOException | RuntimeException failure) {
                files.deferRecovery(reservation);
                LOG.warn("Upload recovery will be retried ({})", failure.getClass().getSimpleName());
            }
        }
    }
}

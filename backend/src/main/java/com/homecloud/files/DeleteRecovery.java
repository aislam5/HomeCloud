package com.homecloud.files;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class DeleteRecovery {
    private final DeleteRepository deletes;
    private final DeleteService service;

    DeleteRecovery(DeleteRepository deletes, DeleteService service) {
        this.deletes = deletes;
        this.service = service;
    }

    @Scheduled(initialDelayString = "${homecloud.storage.recovery-delay-ms:60000}",
            fixedDelayString = "${homecloud.storage.recovery-delay-ms:60000}")
    public void reconcile() {
        for (var deletion : deletes.due()) {
            service.complete(deletion);
        }
    }
}

package com.homecloud.dashboard;

import com.homecloud.auth.AccountPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class DashboardController {
    private final DashboardService dashboard;

    DashboardController(DashboardService dashboard) {
        this.dashboard = dashboard;
    }

    @GetMapping("/api/v1/dashboard/summary")
    DashboardService.Summary summary(@AuthenticationPrincipal AccountPrincipal account) {
        return dashboard.summary(account.id());
    }

    @GetMapping("/api/v1/storage/usage")
    DashboardService.Usage usage(@AuthenticationPrincipal AccountPrincipal account) {
        return dashboard.usage(account.id());
    }
}

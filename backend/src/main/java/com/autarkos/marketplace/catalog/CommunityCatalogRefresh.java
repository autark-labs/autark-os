package com.autarkos.marketplace.catalog;

import java.util.concurrent.atomic.AtomicBoolean;

import com.autarkos.apps.ApplicationStateService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
final class CommunityCatalogRefresh {
    private final MarketplaceCatalogService catalog;
    private final ApplicationStateService inventory;
    private final AtomicBoolean running = new AtomicBoolean();

    CommunityCatalogRefresh(MarketplaceCatalogService catalog, ApplicationStateService inventory) {
        this.catalog = catalog;
        this.inventory = inventory;
    }

    @Scheduled(initialDelay = 3000, fixedDelay = 3600000)
    void checkForUpdates() {
        String state = catalog.sourceStatus().state();
        if ("disabled".equals(state) || "manual".equals(state) || !running.compareAndSet(false, true)) return;
        // A slow publisher must never block the shared scheduler or owner actions.
        Thread.startVirtualThread(() -> {
            try {
                if (catalog.refreshHosted()) inventory.refreshNowExclusively();
            } finally {
                running.set(false);
            }
        });
    }
}

package com.autarkos.system;

import java.io.IOException;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import com.autarkos.apps.ApplicationStateService;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.marketplace.install.InstallationException;
import com.autarkos.marketplace.runtime.AppDriveStore;
import com.autarkos.marketplace.runtime.RuntimeLayout;

import static com.autarkos.backups.RecoveryOperationCoordinator.Operation.APP_DRIVE;

/**
 * Guard a separately mounted apps/ folder if present. Docker owns the named volumes
 * backing Compose apps. A bind mount or rsync of apps/ cannot move those volumes.
 */
@Service
public class AppDriveService {
    record Status(String current, boolean connected) {}

    private final AppDriveStore store;
    private final RecoveryOperationCoordinator operations;
    private final ApplicationStateService applications;

    AppDriveService(RuntimeLayout layout, RecoveryOperationCoordinator operations, ApplicationStateService applications) {
        this.store = layout.drives();
        this.operations = operations;
        this.applications = applications;
    }

    Status status() {
        var state = store.state();
        return new Status(state.active().label(), store.connected() && state.resume().isEmpty());
    }

    @EventListener(ApplicationReadyEvent.class)
    @org.springframework.core.annotation.Order(-100)
    void startup() {
        try {
            store.initializeAppDirectory();
            if (store.state().active().generation() != null) reconnect();
        } catch (IOException | RuntimeException unavailable) {
            // Storage stays available so the owner can reconnect the original drive.
        }
    }

    void reconnect() {
        operations.runExclusive(APP_DRIVE, () -> {
            try {
                // A mount journal cannot establish ownership of a Docker container.
                if (!store.state().resume().isEmpty()) {
                    throw new InstallationException("An interrupted drive move needs review. Check the original drive before starting apps.");
                }
                store.reconnect();
                store.requireConnected();
                applications.invalidate();
            } catch (IOException error) {
                throw new InstallationException("Reconnect the original drive and check it in Storage.");
            }
            return null;
        });
    }
}

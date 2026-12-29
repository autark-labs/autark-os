package com.autarkos.marketplace.install;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.stereotype.Component;

import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.marketplace.runtime.RuntimeLayout;

@Component
public class RuntimeDirectoryManager {

    private final RuntimeLayout runtimeLayout;

    public RuntimeDirectoryManager(RuntimeLayout runtimeLayout) {
        this.runtimeLayout = runtimeLayout;
    }

    public Path prepare(ApplicationManifest manifest) {
        return prepare(manifest, false);
    }

    Path prepare(ApplicationManifest manifest, boolean guided) {
        Path appRoot = runtimeLayout.appRoot(manifest.id());
        Path marker = appRoot.resolve(GuidedInstallV1.MARKER);
        if (guided ? !Files.isRegularFile(marker, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                : !Files.notExists(marker, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw new InstallationException("The saved setup does not match this installation. Review My Apps.");
        }
        try {
            if (manifest.externalRecipe() && !manifest.runtime().generatedSecrets().isEmpty()) {
                var mode = java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x");
                Files.createDirectories(appRoot, java.nio.file.attribute.PosixFilePermissions.asFileAttribute(mode));
            } else {
                Files.createDirectories(appRoot);
            }
            Files.createDirectories(appRoot.resolve("config"));
            Files.createDirectories(appRoot.resolve("logs"));
            for (String backupPath : manifest.runtime().backupPaths()) {
                Files.createDirectories(appRoot.resolve(backupPath));
            }
            return appRoot;
        } catch (IOException exception) {
            throw new InstallationException("Unable to create runtime directories for " + manifest.name(), exception);
        }
    }
}

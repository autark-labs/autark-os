package com.autarkos.marketplace.install;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static com.autarkos.marketplace.model.ApplicationManifest.RECIPE_USER_ID;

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
        if (guided ? !Files.isRegularFile(marker, NOFOLLOW_LINKS)
                : !Files.notExists(marker, NOFOLLOW_LINKS)) {
            throw new InstallationException("The saved setup does not match this installation. Review My Apps.");
        }
        try {
            boolean managedUser = manifest.usesManagedIdentity();
            if (managedUser || (manifest.externalRecipe() && !manifest.runtime().generatedSecrets().isEmpty())) {
                var mode = PosixFilePermissions.fromString("rwxr-xr-x");
                Files.createDirectories(appRoot, PosixFilePermissions.asFileAttribute(mode));
            } else {
                Files.createDirectories(appRoot);
            }
            if (managedUser && (!appRoot.toRealPath().equals(appRoot.toAbsolutePath().normalize())
                    || !Files.getOwner(appRoot, NOFOLLOW_LINKS).equals(Files.getOwner(appRoot.getParent(), NOFOLLOW_LINKS))
                    || ((int) Files.getAttribute(appRoot, "unix:mode", NOFOLLOW_LINKS) & 0022) != 0)) {
                throw new InstallationException("Check the managed app folder permissions before installing.");
            }
            Files.createDirectories(appRoot.resolve("config"));
            Files.createDirectories(appRoot.resolve("logs"));
            for (String backupPath : manifest.runtime().backupPaths()) {
                Path folder = appRoot.resolve(backupPath);
                if (managedUser) prepareRecipeFolder(folder);
                else Files.createDirectories(folder);
            }
            return appRoot;
        } catch (IOException exception) {
            throw new InstallationException("Unable to create runtime directories for " + manifest.name(), exception);
        }
    }

    private static void prepareRecipeFolder(Path folder) throws IOException {
        // Only fresh direct children of the reviewed root get the managed identity.
        // Never follow links or recursively change ownership of retained data.
        if (Files.notExists(folder, NOFOLLOW_LINKS)) {
            Files.createDirectory(folder, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            Files.setAttribute(folder, "unix:gid", RECIPE_USER_ID, NOFOLLOW_LINKS);
            Files.setAttribute(folder, "unix:uid", RECIPE_USER_ID, NOFOLLOW_LINKS);
        }
        if (!Files.isDirectory(folder, NOFOLLOW_LINKS)
                || (int) Files.getAttribute(folder, "unix:uid", NOFOLLOW_LINKS) != RECIPE_USER_ID) {
            throw new InstallationException("Check retained folder ownership before installing. This app needs user 1000.");
        }
    }
}

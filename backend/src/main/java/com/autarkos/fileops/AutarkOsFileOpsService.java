package com.autarkos.fileops;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.autarkos.marketplace.runtime.RuntimeLayout;

@Service
public class AutarkOsFileOpsService {

    private static final Pattern APP_ID_PATTERN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    private final RuntimeLayout runtimeLayout;
    private final LocalAutarkOsFileOperations localOperations;

    public AutarkOsFileOpsService(RuntimeLayout runtimeLayout, LocalAutarkOsFileOperations localOperations) {
        this.runtimeLayout = runtimeLayout;
        this.localOperations = localOperations;
    }

    public void clearAppRuntime(String appId) throws IOException {
        localOperations.clearDirectoryContents(appRoot(appId));
    }

    public long createManagedArchive(
            String appId,
            Map<String, Path> protectedPaths,
            Path destination,
            Path approvedBackupRoot) throws IOException {
        requireSafeAppId(appId);
        if (protectedPaths == null || protectedPaths.isEmpty()) {
            throw new IllegalArgumentException("At least one protected app-data path is required.");
        }
        Path root = appRoot(appId);
        Map<String, Path> sources = new LinkedHashMap<>();
        protectedPaths.forEach((relative, source) -> sources.put(
                requireManagedRelativePath(relative),
                requireInsideAppRoot(source, root)));
        return localOperations.createPrefixedArchive(sources, requireBackupPath(destination, approvedBackupRoot));
    }

    private Path appRoot(String appId) {
        requireSafeAppId(appId);
        Path root = runtimeLayout.appRoot(appId).toAbsolutePath().normalize();
        Path appsRoot = appsRoot();
        if (!root.startsWith(appsRoot)) {
            throw new IllegalArgumentException("App runtime path must stay under Autark-OS apps.");
        }
        return root;
    }

    private void requireSafeAppId(String appId) {
        if (appId == null || !APP_ID_PATTERN.matcher(appId).matches()) {
            throw new IllegalArgumentException("Invalid app id for Autark-OS file operation.");
        }
    }

    private String requireManagedRelativePath(String value) {
        if (value == null || !value.matches("[A-Za-z0-9][A-Za-z0-9._/-]*") || value.contains("..") || value.startsWith("/")) {
            throw new IllegalArgumentException("Invalid managed app-data path.");
        }
        return value;
    }

    private Path requireInsideAppRoot(Path value, Path appRoot) {
        Path source = value.toAbsolutePath().normalize();
        if (!source.startsWith(appRoot)) {
            throw new IllegalArgumentException("Protected app data must stay under its managed runtime folder.");
        }
        return source;
    }

    private Path requireBackupPath(Path path, Path approvedBackupRoot) {
        Path normalized = path.toAbsolutePath().normalize();
        Path root = approvedBackupRoot.toAbsolutePath().normalize();
        if (!normalized.startsWith(root)) {
            throw new IllegalArgumentException("File operation paths must stay under the approved Autark-OS backup destination.");
        }
        return normalized;
    }

    private Path appsRoot() {
        return runtimeLayout.runtimeRoot().resolve("apps").toAbsolutePath().normalize();
    }
}

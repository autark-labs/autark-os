package com.autarkos.system;

import java.io.IOException;
import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Fixed release scope shared with the browser; not a runtime feature-flag system. */
public final class BetaScope {

    public static final String PRO_UNAVAILABLE = "New Pro activation and extension installation are deferred during the Core beta. Existing Pro status and removal remain available.";
    public static final Scope CURRENT = load();

    private BetaScope() {
    }

    public static void requireProInstallation() {
        if (!CURRENT.proInstallationAvailable()) {
            throw new UnavailableException(PRO_UNAVAILABLE);
        }
    }

    private static Scope load() {
        try (var input = new ClassPathResource("beta-scope.json").getInputStream()) {
            var scope = new ObjectMapper().readValue(input, Scope.class);
            var available = scope.apps().stream()
                    .filter(app -> new ClassPathResource("projects/" + app.id() + "/compose.yaml").exists()).toList();
            return new Scope(available, scope.guidedApps(), scope.proInstallationAvailable(), scope.automaticRepairDefault());
        } catch (IOException exception) {
            throw new IllegalStateException("The release scope could not be loaded.", exception);
        }
    }

    public record App(String id, String label, String detail, boolean starter) {
    }

    public static final class UnavailableException extends ResponseStatusException {
        public UnavailableException(String message) {
            super(HttpStatus.CONFLICT, message);
        }
    }

    public record Scope(List<App> apps, List<String> guidedApps, boolean proInstallationAvailable,
            boolean automaticRepairDefault) {
        public Scope {
            apps = List.copyOf(apps);
            guidedApps = List.copyOf(guidedApps);
            if (!guidedApps.isEmpty()) {
                throw new IllegalArgumentException("Guided installation is unavailable in this release.");
            }
        }
    }
}

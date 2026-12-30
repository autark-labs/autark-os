package com.autarkos.marketplace.catalog;

import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.autarkos.apps.ApplicationStateService;
import com.autarkos.marketplace.catalog.CommunityDefinition.Folder;
import com.autarkos.marketplace.catalog.CommunityDefinition.Image;
import com.autarkos.marketplace.catalog.CommunityDefinition.Web;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Approval is for one server-resolved definition. Installation still requires the ordinary Discover review. */
@RestController
@RequestMapping("/api/discover/apps/catalog/custom")
class CustomRecipeController {
    private static final JsonMapper JSON = JsonMapper.builder()
            .serializationInclusion(JsonInclude.Include.NON_NULL)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();

    record Draft(String name, String image, String version, int port, String description, String source, String setup,
                 String probe, List<Folder> folders, List<String> settings, List<String> generatedSecrets) {
        CommunityDefinition definition(String id, Image resolved) {
            boolean ghcr = image != null && image.startsWith("ghcr.io/");
            String repo = image == null ? "" : image.replaceFirst("^(docker[.]io|ghcr[.]io)/", "");
            String link = ghcr ? "https://github.com/" + repo : repo.startsWith("library/")
                    ? "https://hub.docker.com/_/" + repo.substring(8) : "https://hub.docker.com/r/" + repo;
            String project = fallback(source, link);
            return new CommunityDefinition(1, id, name, fallback(description, "Private web app from " + repo + "."),
                    project, fallback(setup, project), null,
                    resolved == null ? new Image(repo, version, null, null, ghcr ? "ghcr.io" : null) : resolved,
                    new Web(port, "http"), folders == null ? List.of() : folders, settings == null ? List.of() : settings,
                    List.of(), fallback(probe, "/"), generatedSecrets);
        }

        private static String fallback(String value, String fallback) {
            return value == null || value.isBlank() ? fallback : value;
        }
    }
    record Library(boolean configurable, String architecture, List<CustomRecipeStore.Entry> entries) {}
    record Review(String reviewId, String architecture, CommunityDefinition definition) {}
    private record Pending(byte[] bytes, Instant expires) {}
    private final Map<String, Pending> pending = new LinkedHashMap<>();
    private final MarketplaceCatalogService catalog;
    private final ApplicationStateService inventory;
    private final CustomImageResolver resolver;

    CustomRecipeController(MarketplaceCatalogService catalog, ApplicationStateService inventory, CustomImageResolver resolver) {
        this.catalog = catalog;
        this.inventory = inventory;
        this.resolver = resolver;
    }

    @GetMapping
    Library library() throws IOException {
        var entries = catalog.customEntries();
        return new Library(entries != null, catalog.architecture(), entries == null ? List.of() : entries);
    }

    @PostMapping(value = "/preview", consumes = "application/json")
    Review preview(HttpServletRequest request) throws IOException {
        var library = library();
        if (!library.configurable()) throw new Invalid("Custom recipes are managed by the server configuration.");
        if (library.entries().size() >= 200) throw new Invalid("This server has reached the limit of 200 private recipes.");
        String id = "custom-app-" + UUID.randomUUID().toString().replace("-", "");
        Draft draft;
        CommunityDefinition candidate;
        try {
            byte[] bytes = request.getInputStream().readNBytes(CommunityDefinition.MAX_BYTES + 1);
            if (bytes.length > CommunityDefinition.MAX_BYTES) throw new IllegalArgumentException();
            draft = JSON.readValue(bytes, Draft.class);
            if (draft == null) throw new IllegalArgumentException();
            candidate = draft.definition(id, null);
        } catch (IOException | IllegalArgumentException | NullPointerException invalid) {
            throw new Invalid("Check the image, numbered tag, HTTP port and optional settings. Only supported managed folders and secret names are allowed.");
        }
        Image image;
        try {
            image = resolver.resolve(candidate);
        } catch (CommunityDefinition.InvalidInput invalid) {
            throw new Invalid(invalid.getMessage());
        } catch (IOException | IllegalArgumentException failure) {
            throw new Invalid("Could not resolve this public image. Check the repository, version tag and registry connection.");
        }
        if (!image.architectures().contains(library.architecture())) {
            throw new Invalid("This image has no supported Linux build for this server.");
        }
        var definition = draft.definition(id, image);
        byte[] bytes = JSON.writeValueAsBytes(definition);
        CommunityDefinition.parse(bytes);
        String reviewId = UUID.randomUUID().toString();
        synchronized (pending) {
            if (pending.size() >= 32) pending.remove(pending.keySet().iterator().next());
            pending.put(reviewId, new Pending(bytes, Instant.now().plusSeconds(900)));
        }
        return new Review(reviewId, library.architecture(), definition);
    }

    @PostMapping("/approve")
    CustomRecipeStore.Entry approve(@RequestBody Map<String, Object> request) throws IOException {
        if (request.size() != 2 || !(request.get("reviewId") instanceof String id)
                || !Boolean.TRUE.equals(request.get("approved"))) throw new Invalid("Review and approve the exact image first.");
        Pending review;
        synchronized (pending) {
            review = pending.remove(id);
        }
        if (review == null || !Instant.now().isBefore(review.expires)) throw new Invalid("Preview expired. Review the recipe again.");
        var entry = catalog.saveCustom(review.bytes);
        inventory.refreshNowExclusively();
        return entry;
    }

    @PostMapping("/{id}/approval")
    CustomRecipeStore.Entry change(@PathVariable String id, @RequestBody Map<String, Object> request) throws IOException {
        if (request.size() != 2 || !(request.get("pin") instanceof String pin)
                || !(request.get("approved") instanceof Boolean approved)) throw new IllegalArgumentException();
        var entry = catalog.changeCustom(id, pin, approved);
        inventory.refreshNowExclusively();
        return entry;
    }

    private static class Invalid extends IllegalArgumentException {
        Invalid(String message) { super(message); }
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<?> invalid(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("message", e instanceof Invalid
                ? e.getMessage() : "The recipe or approval changed. Reopen Custom apps and review again."));
    }

    @ExceptionHandler(IOException.class)
    ResponseEntity<?> unavailable() {
        return ResponseEntity.internalServerError().body(Map.of("message", "Check the private recipe files and available storage on the server."));
    }
}

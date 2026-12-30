package com.autarkos.marketplace.catalog;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import com.autarkos.apps.ApplicationStateService;
import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class CustomRecipeTests {
    private static final String ROOT = "/api/discover/apps/catalog/custom";
    private static final String DIGEST = "sha256:" + "a".repeat(64);
    private static final String DRAFT = """
            {"name":"Toolbox","image":"owner/toolbox","version":"2.4","port":8000,
             "folders":[{"name":"state","target":"/data"}],"generatedSecrets":["APP_SECRET"]}
            """;
    private final ObjectMapper json = new ObjectMapper();
    private final MockEnvironment env = new MockEnvironment();
    private final ApplicationStateService inventory = mock(ApplicationStateService.class);
    private final CustomImageResolver resolver = spy(new CustomImageResolver());
    @TempDir Path directory;
    private MockMvc mvc;
    private MarketplaceCatalogService catalog;

    @BeforeEach
    void start() throws Exception {
        var props = new AutarkOsRuntimeProperties();
        props.setRuntimeRoot(directory.toString());
        catalog = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator(), env, new RuntimeLayout(props));
        var metadata = Map.of("digest", DIGEST, "images", List.of(Map.of("architecture", catalog.architecture(), "os", "linux")));
        doReturn(json.valueToTree(metadata)).when(resolver).get("https://hub.docker.com/v2/repositories/owner/toolbox/tags/2.4", null);
        mvc = MockMvcBuilders.standaloneSetup(new CustomRecipeController(catalog, inventory, resolver)).build();
    }

    private JsonNode submit(String path, Object data) throws Exception {
        var response = mvc.perform(post(ROOT + path).contentType("application/json")
                .content(data instanceof String value ? value : json.writeValueAsString(data)))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray());
    }

    @Test
    void reviewIsOneUseAndCanOnlyApproveTheResolvedRecipe() throws Exception {
        var review = submit("/preview", DRAFT);
        String id = review.at("/definition/id").asText();
        String key = review.path("reviewId").asText();
        assertThat(id).startsWith("custom-");
        assertThat(review.at("/definition/image/digest").asText()).isEqualTo(DIGEST);
        assertThat(catalog.allowsInstall(id)).isFalse();
        verifyNoInteractions(inventory);
        for (var invalid : List.of(Map.of("reviewId", key, "approved", "true"),
                Map.of("reviewId", key, "approved", true, "image", "different/app"), Map.of("approved", false))) {
            mvc.perform(post(ROOT + "/approve").contentType("application/json").content(json.writeValueAsBytes(invalid)))
                    .andExpect(status().isBadRequest());
        }
        var approve = Map.of("reviewId", key, "approved", true);
        var entry = submit("/approve", approve);
        verify(inventory).refreshNowExclusively();
        assertThat(catalog.requireInstall(id).source()).isEqualTo("custom");
        assertThat(catalog.requireInstall(id).verified()).isFalse();
        assertThat(catalog.findById(id).orElseThrow().runtime().image()).isEqualTo("docker.io/owner/toolbox@" + DIGEST);
        mvc.perform(post(ROOT + "/approve").contentType("application/json").content(json.writeValueAsBytes(approve)))
                .andExpect(status().isBadRequest());
        String pin = entry.path("pin").asText();
        start();
        assertThat(catalog.allowsInstall(id)).isTrue();
        var saved = catalog.findById(id).orElseThrow();
        assertThatThrownBy(() -> catalog.changeCustom(id, "stale", false)).isInstanceOf(IllegalArgumentException.class);
        submit("/" + id + "/approval", Map.of("pin", pin, "approved", false));
        assertThatThrownBy(() -> catalog.communitySnapshot(saved)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.requireInstall(id)).isInstanceOf(RuntimeException.class);
        start();
        assertThat(catalog.allowsInstall(id)).isFalse();
        assertThat(catalog.allowsInstall("homepage")).isTrue();
        submit("/" + id + "/approval", Map.of("pin", pin, "approved", true));
        assertThat(catalog.requireInstall(id).definitionDigest()).isEqualTo(pin);
        Files.writeString(directory.resolve("config/custom-recipes/" + pin + ".approved"), "{}");
        assertThatThrownBy(() -> catalog.checkRecipe(id)).isInstanceOf(IllegalArgumentException.class);
        start();
        assertThat(catalog.allowsInstall(id)).isFalse();
        assertThat(catalog.allowsInstall("homepage")).isTrue();
    }

    @Test
    void rejectsHostAccessCredentialsAndUntrustedSourcesBeforeNetwork() throws Exception {
        for (String invalid : List.of(DRAFT.replace("/data", "/var/run/docker.sock"),
                DRAFT.replace("owner/toolbox", "localhost:5000/acme/thing"),
                DRAFT.replace("owner/toolbox", "owner/../toolbox"),
                DRAFT.replace("2.4", "latest"), DRAFT.replace("8000", "0"),
                DRAFT.replace("APP_SECRET", "APP_SECRET=private"),
                DRAFT.replace("\"name\":\"Toolbox\"", "\"command\":\"private\",\"name\":\"Toolbox\""),
                DRAFT.replace("8000", "8000,\"port\":81"))) {
            mvc.perform(post(ROOT + "/preview").contentType("application/json").content(invalid))
                    .andExpect(status().isBadRequest()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("private"))));
        }
        verify(resolver, never()).get(anyString(), nullable(String.class));
        verifyNoInteractions(inventory);
    }

    @Test
    void serverConfigurationLocksDashboardEvenIfManualSnapshotIsUnavailable() throws Exception {
        env.setProperty("AUTARK_CATALOG_CUSTOM_FILE", directory.resolve("absent").toString());
        start();
        mvc.perform(get(ROOT)).andExpect(status().isOk()).andExpect(jsonPath("$.configurable").value(false));
        mvc.perform(post(ROOT + "/preview").contentType("application/json").content(DRAFT)).andExpect(status().isBadRequest());
        verify(resolver, never()).get(anyString(), nullable(String.class));
    }

    @Test
    void rejectsMissingPlatformAndUnavailableRegistry() throws Exception {
        String url = "https://hub.docker.com/v2/repositories/owner/toolbox/tags/2.4";
        JsonNode tag = json.valueToTree(Map.of("digest", DIGEST, "images", List.of(Map.of("os", "windows", "architecture", "amd64"))));
        doReturn(tag).doThrow(new IOException()).when(resolver).get(url, null);
        for (String reason : List.of("Linux", "registry")) {
            mvc.perform(post(ROOT + "/preview").contentType("application/json").content(DRAFT))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString(reason)));
        }
    }
}

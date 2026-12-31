package com.autarkos.marketplace.install;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.springframework.stereotype.Component;

import com.autarkos.marketplace.install.models.AccessModels;

@Component
public class AppAccessChecker {

    static final Duration ACCESS_CHECK_TIMEOUT = Duration.ofMillis(850);

    private final HttpClient httpClient = HttpClient.newBuilder()
            // Local app servers need not support cleartext HTTP/2 upgrades (h2c).
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(ACCESS_CHECK_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    protected AccessModels.AppAccessCheck accessCheck(String appId, String accessUrl) {
        if (accessUrl == null || accessUrl.isBlank()) {
            return AccessModels.AppAccessCheck.notConfigured(appId);
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(accessUrl))
                    .timeout(ACCESS_CHECK_TIMEOUT)
                    .method("HEAD", HttpRequest.BodyPublishers.noBody())
                    .build();
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() >= 200 && response.statusCode() < 500) {
                return AccessModels.AppAccessCheck.reachable(appId, accessUrl);
            }
            return AccessModels.AppAccessCheck.unreachable(appId, accessUrl);
        } catch (IllegalArgumentException | IOException exception) {
            return AccessModels.AppAccessCheck.unreachable(appId, accessUrl);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return AccessModels.AppAccessCheck.unreachable(appId, accessUrl);
        }
    }
}

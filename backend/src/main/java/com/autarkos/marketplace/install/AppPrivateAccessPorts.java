package com.autarkos.marketplace.install;

import java.net.URI;

final class AppPrivateAccessPorts {
    private AppPrivateAccessPorts() {}

    static Integer portFromUrl(String accessUrl) {
        if (accessUrl == null || accessUrl.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(accessUrl);
            if (uri.getPort() > 0) {
                return uri.getPort();
            }
            if ("http".equalsIgnoreCase(uri.getScheme())) {
                return 80;
            }
            if ("https".equalsIgnoreCase(uri.getScheme())) {
                return 443;
            }
            return null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}

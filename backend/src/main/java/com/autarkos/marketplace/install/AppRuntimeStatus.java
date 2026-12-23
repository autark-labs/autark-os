package com.autarkos.marketplace.install;

import java.time.Instant;

record AppRuntimeStatus(String friendlyStatus, String technicalStatus, String healthCheck, Instant startedAt) {
    AppRuntimeStatus(String friendlyStatus, String technicalStatus, String healthCheck) {
        this(friendlyStatus, technicalStatus, healthCheck, null);
    }
}

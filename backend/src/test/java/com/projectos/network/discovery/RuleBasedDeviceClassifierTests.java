package com.projectos.network.discovery;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.projectos.network.discovery.classifier.RuleBasedDeviceClassifier;
import com.projectos.network.discovery.model.DeviceObservation;

class RuleBasedDeviceClassifierTests {

    private final RuleBasedDeviceClassifier classifier = new RuleBasedDeviceClassifier();

    @Test
    void ringHostnameAndAmazonVendorProduceLikelyRingDoorbell() {
        var hints = classifier.classify(List.of(observation(
                "NMAP_HOST",
                "192.168.1.20",
                "Amazon Technologies Inc.",
                "front-door-ring.local",
                null,
                null,
                null,
                null,
                null,
                "{}")));

        assertThat(hints).singleElement().satisfies(hint -> {
            assertThat(hint.brand()).isEqualTo("Ring");
            assertThat(hint.deviceType()).isEqualTo("DOORBELL");
            assertThat(hint.modelHint()).contains("Ring");
            assertThat(hint.confidence()).isGreaterThanOrEqualTo(0.7);
            assertThat(hint.reason()).contains("Hostname contains ring", "Amazon/Ring-family vendor");
        });
    }

    @Test
    void amazonVendorAloneDoesNotBecomeRing() {
        var hints = classifier.classify(List.of(observation(
                "NMAP_HOST",
                "192.168.1.21",
                "Amazon Technologies Inc.",
                "device.local",
                null,
                null,
                null,
                null,
                null,
                "{}")));

        assertThat(hints).singleElement().satisfies(hint -> {
            assertThat(hint.brand()).isEqualTo("Amazon-family");
            assertThat(hint.deviceType()).isEqualTo("SMART_HOME_DEVICE");
            assertThat(hint.confidence()).isLessThan(0.45);
        });
    }

    @Test
    void googleCastMdnsClassifiesMediaDeviceNotThermostat() {
        var hints = classifier.classify(List.of(observation(
                "MDNS",
                "192.168.1.30",
                null,
                "living-room.local",
                null,
                null,
                "_googlecast._tcp",
                "Living Room TV",
                null,
                "{\"txt\":\"md=Chromecast\"}")));

        assertThat(hints).singleElement().satisfies(hint -> {
            assertThat(hint.brand()).isEqualTo("Google");
            assertThat(hint.deviceType()).isEqualTo("MEDIA_DEVICE");
            assertThat(hint.modelHint()).contains("Google Cast");
            assertThat(hint.reason()).contains("_googlecast._tcp");
        });
    }

    @Test
    void nestThermostatRequiresThermostatEvidence() {
        var hints = classifier.classify(List.of(observation(
                "MDNS",
                "192.168.1.31",
                "Google LLC",
                "nest-thermostat.local",
                null,
                null,
                "_matter._tcp",
                "Nest Thermostat",
                null,
                "{}")));

        assertThat(hints).singleElement().satisfies(hint -> {
            assertThat(hint.brand()).isEqualTo("Google Nest");
            assertThat(hint.deviceType()).isEqualTo("THERMOSTAT");
            assertThat(hint.confidence()).isBetween(0.45, 0.69);
            assertThat(hint.reason()).contains("Hostname contains nest", "thermostat");
        });
    }

    @Test
    void matterServiceProducesBroadMatterHint() {
        var hints = classifier.classify(List.of(observation(
                "MDNS",
                "192.168.1.32",
                null,
                "matter-device.local",
                null,
                null,
                "_matter._tcp",
                "Matter Device",
                null,
                "{}")));

        assertThat(hints).singleElement().satisfies(hint -> {
            assertThat(hint.brand()).isEqualTo("Matter");
            assertThat(hint.deviceType()).isEqualTo("SMART_HOME_DEVICE");
            assertThat(hint.confidence()).isLessThan(0.45);
        });
    }

    private DeviceObservation observation(
            String source,
            String ip,
            String macVendor,
            String hostname,
            Integer port,
            String protocol,
            String serviceName,
            String serviceProduct,
            String serviceVersion,
            String rawEvidenceJson) {
        return new DeviceObservation(
                "obs-1",
                "device-1",
                "scan-1",
                source,
                ip,
                null,
                macVendor,
                hostname,
                "wlan0",
                "observed",
                port,
                protocol,
                serviceName,
                serviceProduct,
                serviceVersion,
                rawEvidenceJson,
                Instant.parse("2026-07-03T12:00:00Z"),
                0.7);
    }
}

package com.projectos.network.discovery.classifier;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.projectos.network.discovery.model.DeviceIdentityHint;
import com.projectos.network.discovery.model.DeviceObservation;

@Component
public class RuleBasedDeviceClassifier implements DeviceClassifier {

    @Override
    public List<DeviceIdentityHint> classify(List<DeviceObservation> observations) {
        Evidence evidence = Evidence.from(observations);
        List<DeviceIdentityHint> hints = new ArrayList<>();
        ringHint(evidence).ifPresent(hints::add);
        googleHint(evidence).ifPresent(hints::add);
        matterHint(evidence).ifPresent(hints::add);
        return strongestNonConflicting(hints);
    }

    private java.util.Optional<DeviceIdentityHint> ringHint(Evidence evidence) {
        int score = 0;
        List<String> reasons = new ArrayList<>();
        if (evidence.contains("ring")) {
            score += 3;
            reasons.add("Hostname contains ring");
        }
        if (evidence.contains("doorbell")) {
            score += 2;
            reasons.add("Hostname contains doorbell");
        }
        if (evidence.contains("front-door") || evidence.contains("front door")) {
            score += 2;
            reasons.add("Hostname suggests front door placement");
        }
        if (evidence.contains("stickup") || evidence.contains("floodlight") || evidence.contains("spotlight") || evidence.contains("chime")) {
            score += 2;
            reasons.add("Hostname contains Ring product language");
        }
        if (evidence.contains("amazon") || evidence.contains("ring llc")) {
            score += 1;
            reasons.add("Amazon/Ring-family vendor");
        }
        if (evidence.contains("rtsp") || evidence.contains("camera")) {
            score += 1;
            reasons.add("Camera-like service evidence");
        }
        if (score <= 0) {
            return java.util.Optional.empty();
        }
        if (score == 1 && reasons.contains("Amazon/Ring-family vendor")) {
            return java.util.Optional.of(hint("Amazon-family", "SMART_HOME_DEVICE", "Amazon-family smart-home device", 0.35, reasons));
        }
        if (score < 3) {
            return java.util.Optional.empty();
        }
        String type = evidence.contains("doorbell") || evidence.contains("front-door") || evidence.contains("front door") ? "DOORBELL" : evidence.contains("chime") ? "IOT_HUB" : "CAMERA";
        double confidence = score >= 5 ? 0.82 : 0.68;
        String label = confidence >= 0.7 ? "Likely Ring " + type.toLowerCase(Locale.ROOT) : "Possible Ring device";
        return java.util.Optional.of(hint("Ring", type, label, confidence, reasons));
    }

    private java.util.Optional<DeviceIdentityHint> googleHint(Evidence evidence) {
        List<String> reasons = new ArrayList<>();
        if (evidence.contains("_googlecast._tcp")) {
            reasons.add("mDNS advertised _googlecast._tcp");
            return java.util.Optional.of(hint("Google", "MEDIA_DEVICE", "Likely Google Cast device", 0.74, reasons));
        }
        boolean google = evidence.contains("google") || evidence.contains("nest");
        boolean thermostat = evidence.contains("thermostat");
        if (evidence.contains("nest")) {
            reasons.add("Hostname contains nest");
        }
        if (thermostat) {
            reasons.add("Evidence contains thermostat");
        }
        if (google && thermostat) {
            return java.util.Optional.of(hint("Google Nest", "THERMOSTAT", "Possible Nest thermostat", 0.58, reasons));
        }
        if (google) {
            reasons.add("Google/Nest-family evidence");
            return java.util.Optional.of(hint("Google", "SMART_HOME_DEVICE", "Google-family smart-home device", 0.42, reasons));
        }
        return java.util.Optional.empty();
    }

    private java.util.Optional<DeviceIdentityHint> matterHint(Evidence evidence) {
        if (!evidence.contains("_matter")) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(hint("Matter", "SMART_HOME_DEVICE", "Matter-capable smart-home device", 0.38, List.of("mDNS advertised Matter service")));
    }

    private List<DeviceIdentityHint> strongestNonConflicting(List<DeviceIdentityHint> hints) {
        if (hints.isEmpty()) {
            return List.of();
        }
        return hints.stream()
                .sorted((left, right) -> Double.compare(right.confidence(), left.confidence()))
                .limit(1)
                .toList();
    }

    private DeviceIdentityHint hint(String brand, String type, String modelHint, double confidence, List<String> reasons) {
        return new DeviceIdentityHint(
                "hint_" + UUID.randomUUID().toString().replace("-", ""),
                "",
                brand,
                type,
                modelHint,
                confidence,
                String.join("; ", reasons),
                Instant.now());
    }

    private record Evidence(String text) {
        static Evidence from(List<DeviceObservation> observations) {
            StringBuilder builder = new StringBuilder();
            for (DeviceObservation observation : observations) {
                append(builder, observation.macVendor());
                append(builder, observation.hostname());
                append(builder, observation.serviceName());
                append(builder, observation.serviceProduct());
                append(builder, observation.serviceVersion());
                append(builder, observation.rawEvidenceJson());
            }
            return new Evidence(builder.toString().toLowerCase(Locale.ROOT));
        }

        boolean contains(String value) {
            return text.contains(value.toLowerCase(Locale.ROOT));
        }

        private static void append(StringBuilder builder, String value) {
            if (value != null && !value.isBlank()) {
                builder.append(' ').append(value);
            }
        }
    }
}

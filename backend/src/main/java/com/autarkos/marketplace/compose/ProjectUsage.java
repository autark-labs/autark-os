package com.autarkos.marketplace.compose;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.autarkos.marketplace.install.models.RuntimeModels.ContainerTelemetry;

public record ProjectUsage(double cpuPercent, long memoryBytes) {
    private static final Pattern MEMORY = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)\\s*([KMGT]?)i?B", Pattern.CASE_INSENSITIVE);

    static Map<String, ProjectUsage> aggregate(Map<String, List<String>> projects, List<ContainerTelemetry> samples, int cores) {
        var readings = new HashMap<String, ProjectUsage>();
        for (var sample : samples) {
            if (sample.memoryUsage() == null || sample.cpuPercent() == null) continue;
            var memory = MEMORY.matcher(sample.memoryUsage().split("/", 2)[0].trim());
            if (!memory.matches() || !sample.cpuPercent().endsWith("%")) continue;
            try {
                double cpu = Double.parseDouble(sample.cpuPercent().replace("%", ""));
                if (!Double.isFinite(cpu) || cpu < 0) continue;
                int exponent = "KMGT".indexOf(memory.group(2).toUpperCase(java.util.Locale.ROOT)) + 1;
                long bytes = Math.round(Double.parseDouble(memory.group(1)) * Math.pow(1024, memory.group(2).isEmpty() ? 0 : exponent));
                // Docker reports percentages relative to one CPU. Cards show a share of the server.
                readings.put(sample.containerName(), new ProjectUsage(cpu / cores, bytes));
            } catch (NumberFormatException unavailable) {
                // Incomplete samples must not produce misleading totals.
            }
        }
        var results = new HashMap<String, ProjectUsage>();
        projects.forEach((id, names) -> {
            if (names.isEmpty() || !readings.keySet().containsAll(names)) return;
            double cpu = 0;
            long bytes = 0;
            for (String name : names) {
                cpu += readings.get(name).cpuPercent();
                bytes += readings.get(name).memoryBytes();
            }
            results.put(id, new ProjectUsage(cpu, bytes));
        });
        return results;
    }
}

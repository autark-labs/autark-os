package com.autarkos.system;

import java.util.List;

import com.autarkos.api.AutarkOsIssue;

@FunctionalInterface
public interface SystemSummaryProvider {
    SystemSummaryModels.SystemSummary summary();

    default List<AutarkOsIssue> issues(SystemSetupModels.SystemSetupStatus setup) {
        return summary().issues();
    }
}

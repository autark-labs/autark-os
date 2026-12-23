package com.autarkos.marketplace.install;

import java.nio.file.Path;

import com.autarkos.host.DockerInventorySnapshot;
import com.autarkos.marketplace.api.InstallOptionsRequest;
import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.marketplace.model.ApplicationManifest;

/** One authorized, in-process attempt from a trusted build. Never deserialize an adapter. */
interface GuidedInstallV1 {
    String MARKER = ".guided-install";
    InstallOptionsRequest OPTIONS = new InstallOptionsRequest(null,
            new InstallOptionsRequest.AccessOptions(false, "local"), null,
            new InstallOptionsRequest.BackupOptions(false, "daily", 7));

    ApplicationManifest manifest();
    boolean retry();
    RuntimeModels.ResolvedRuntimeConfiguration resolve(InstallCustomizationResolver resolver, DockerInventorySnapshot inventory);
    String reserve(DockerInventorySnapshot inventory, String accessUrl);
    void prepare(Path root);
    void configureCompose(Path compose);
    InstallModels.InstallStep verify(DockerInventorySnapshot inventory);
}

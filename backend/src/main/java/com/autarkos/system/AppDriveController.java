package com.autarkos.system;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/system/app-drive")
public class AppDriveController {
    private final AppDriveService drives;

    AppDriveController(AppDriveService drives) {
        this.drives = drives;
    }

    @GetMapping
    AppDriveService.Status status() { return drives.status(); }

    @PostMapping("/reconnect")
    AppDriveService.Status reconnect() {
        drives.reconnect();
        return status();
    }
}

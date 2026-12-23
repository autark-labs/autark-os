package com.autarkos.apps;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/application-state")
public class ApplicationStateController {

    private final ApplicationStateService service;

    private final ApplicationInventoryService inventory;

    public ApplicationStateController(ApplicationStateService service, ApplicationInventoryService inventory) {
        this.inventory = inventory;
        this.service = service;
    }

    @PutMapping("/{appId}/home")
    public ApplicationState home(@PathVariable String appId, @RequestParam String instanceId, @RequestParam boolean visible) {
        inventory.setHomeVisibility(appId, instanceId, visible);
        return service.refreshNowExclusively();
    }

    @GetMapping
    public ApplicationState state(@RequestParam(defaultValue = "false") boolean refresh) {
        return refresh ? service.refreshNow() : service.snapshot();
    }

    @PostMapping("/refresh")
    public ApplicationState refresh() {
        return service.refreshNow();
    }
}

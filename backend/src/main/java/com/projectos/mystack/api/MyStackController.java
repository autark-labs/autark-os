package com.projectos.mystack.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.projectos.host.ActionResult;
import com.projectos.mystack.model.MyStackItem;
import com.projectos.mystack.model.ReplacementStatus;
import com.projectos.mystack.repository.MyStackRepository;
import com.projectos.network.discovery.service.NetworkDeviceActionService;

@RestController
@RequestMapping("/api/my-stack/items")
public class MyStackController {

    private final MyStackRepository repository;
    private final NetworkDeviceActionService actionService;

    public MyStackController(MyStackRepository repository, NetworkDeviceActionService actionService) {
        this.repository = repository;
        this.actionService = actionService;
    }

    @GetMapping
    public List<MyStackItem> items() {
        return repository.findAll();
    }

    @PostMapping("/{itemId}/replacement-status")
    public ActionResult updateReplacementStatus(@PathVariable String itemId, @RequestBody ReplacementStatusRequest request) {
        return actionService.updateReplacementStatus(itemId, request.replacementStatus());
    }

    public record ReplacementStatusRequest(ReplacementStatus replacementStatus) {
    }
}

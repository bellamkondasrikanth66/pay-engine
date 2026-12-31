package com.payengine.account.demo;

import java.util.UUID;

import io.swagger.v3.oas.annotations.Hidden;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lets the API gateway, and nobody else, manage the workspaces of its visitors. Every request can
 * be repeated after a lost response.
 */
@Hidden
@RestController
@RequestMapping("/internal/v1/demo-workspaces")
class DemoWorkspaceController {

    private static final String HASH = "{key:[0-9a-f]{64}}";

    private final DemoWorkspaces workspaces;

    DemoWorkspaceController(DemoWorkspaces workspaces) {
        this.workspaces = workspaces;
    }

    /** Only looks, so that the gateway can tell a repeated launch from a new one. */
    @GetMapping("/launches/" + HASH)
    DemoWorkspace findLaunch(@PathVariable String key) {
        return workspaces.findLaunch(key).orElseThrow(DemoWorkspaceException::notFound);
    }

    @PutMapping("/launches/" + HASH)
    DemoWorkspace launch(@PathVariable String key) {
        return workspaces.launch(key);
    }

    @GetMapping("/{id}")
    DemoWorkspace get(@PathVariable UUID id) {
        return workspaces.get(id);
    }

    @PostMapping("/{id}/extension")
    DemoWorkspace extend(@PathVariable UUID id) {
        return workspaces.extend(id);
    }

    @PostMapping("/{id}/replacement")
    DemoWorkspace replace(@PathVariable UUID id) {
        return workspaces.replace(id);
    }

    @PostMapping("/{id}/retirement")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void retire(@PathVariable UUID id) {
        workspaces.retire(id);
    }
}

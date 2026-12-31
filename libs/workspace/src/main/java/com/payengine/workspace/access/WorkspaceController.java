package com.payengine.workspace.access;

import java.util.UUID;

import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import com.payengine.workspace.Workspaces.State;
import io.swagger.v3.oas.annotations.Hidden;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lets the account service, which manages the demo workspaces, prepare and remove them in every
 * other service. All of it can be repeated safely after a lost response.
 */
@Hidden
@RestController
@RequestMapping("/internal/v1/workspaces/{id}")
class WorkspaceController {

    private final Workspaces workspaces;

    WorkspaceController(Workspaces workspaces) {
        this.workspaces = workspaces;
    }

    /** Answers 410 if the ID was used before. */
    @PutMapping
    ResponseEntity<Void> register(@PathVariable UUID id) {
        boolean usable = !id.equals(WorkspaceContext.DEVELOPMENT) && workspaces.register(id);
        return ResponseEntity.status(usable ? HttpStatus.NO_CONTENT : HttpStatus.GONE).build();
    }

    @PostMapping("/retirement")
    ResponseEntity<Void> retire(@PathVariable UUID id) {
        workspaces.retire(id);
        return ResponseEntity.noContent().build();
    }

    /** Answers 409 as long as the workspace is in use or has unfinished work. */
    @DeleteMapping
    ResponseEntity<Void> purge(@PathVariable UUID id) {
        boolean gone = workspaces.purge(id);
        return ResponseEntity.status(gone ? HttpStatus.NO_CONTENT : HttpStatus.CONFLICT).build();
    }
}

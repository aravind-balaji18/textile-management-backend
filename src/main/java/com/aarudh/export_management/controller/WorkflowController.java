package com.aarudh.export_management.controller;

import com.aarudh.export_management.dto.Workflow.*;
import com.aarudh.export_management.service.PoDocumentService;
import com.aarudh.export_management.service.PurchaseOrderService;
import com.aarudh.export_management.service.WorkflowService;
import com.aarudh.export_management.service.WorkflowDepartmentService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;
import com.aarudh.export_management.model.enums.OrderType;

@RestController
@RequiredArgsConstructor
@RequestMapping("/windows/workflow")
public class WorkflowController {
    private final WorkflowService workflows;
    private final WorkflowDepartmentService departments;
    private final PoDocumentService documents;
    private final PurchaseOrderService orders;

    @GetMapping
    @PreAuthorize("hasAuthority('CONFIGURE_WORKFLOW')")
    public List<Config> list() {
        return workflows.configurations();
    }

    @GetMapping("/departments")
    @PreAuthorize("hasAuthority('CONFIGURE_WORKFLOW')")
    public List<String> departments() {
        return departments.list();
    }

    @PutMapping("/departments")
    @PreAuthorize("hasAuthority('CONFIGURE_WORKFLOW')")
    public List<String> saveDepartments(@RequestBody List<String> names) {
        return departments.replace(names);
    }

    @GetMapping("/active-orders")
    @PreAuthorize("hasAuthority('CONFIGURE_WORKFLOW')")
    public List<ActiveOrder> activeOrders(@RequestParam OrderType type) {
        return workflows.activeOrders(type);
    }

    @GetMapping("/templates")
    public List<TemplateName> templateNames() {
        return workflows.configurations().stream().map(c -> new TemplateName(c.type(), c.name())).toList();
    }

    @PostMapping
    @PreAuthorize("hasAuthority('CONFIGURE_WORKFLOW')")
    public Config save(@RequestBody Save request) {
        return workflows.save(request);
    }

    @PostMapping("/preview")
    @PreAuthorize("hasAuthority('CONFIGURE_WORKFLOW')")
    public Board preview(@RequestBody Preview request) {
        return workflows.preview(request);
    }

    @GetMapping("/{id}")
    public Board board(@PathVariable UUID id) {
        return orders.getPurchaseOrder(id).workflow();
    }

    @PostMapping("/{id}")
    public Board act(@PathVariable UUID id, @RequestBody Action action) {
        return workflows.action(id, action);
    }

    @PostMapping("/{id}/files")
    public Board upload(@PathVariable UUID id, @RequestParam String key, @RequestParam long sequence,
                        @RequestParam MultipartFile file) {
        return documents.uploadVersion(id, key, sequence, file);
    }

    @GetMapping("/{id}/files")
    public ResponseEntity<Resource> download(@PathVariable UUID id, @RequestParam String key, @RequestParam int version) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).body(documents.version(id, key, version));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<String> error(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(ex.getReason());
    }
}

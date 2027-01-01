package com.aarudh.export_management.service;

import com.aarudh.export_management.dto.Workflow.*;
import com.aarudh.export_management.model.PurchaseOrder;
import com.aarudh.export_management.model.WorkflowTemplate;
import com.aarudh.export_management.model.enums.OrderType;
import com.aarudh.export_management.model.enums.ProductionStage;
import com.aarudh.export_management.model.enums.PurchaseOrderStatus;
import com.aarudh.export_management.repository.PurchaseOrderRepository;
import com.aarudh.export_management.repository.WorkflowTemplateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

import static com.aarudh.export_management.service.WorkflowRules.require;

@Service
@RequiredArgsConstructor
@Transactional
public class WorkflowService {
    private final WorkflowTemplateRepository templates;
    private final PurchaseOrderRepository orders;
    private final ObjectMapper mapper;

    @Transactional(readOnly = true)
    public List<Config> configurations() {
        var configs = new ArrayList<Config>();
        for (var row : templates.latest()) configs.add(mapper.readValue(row.getDefinition(), Config.class));
        for (OrderType type : OrderType.values()) {
            if (configs.stream().noneMatch(c -> c.type() == type && c.name().equals("Standard"))) {
                configs.add(WorkflowRules.standard(type));
            }
        }
        return configs;
    }

    @Transactional(readOnly = true)
    public List<ActiveOrder> activeOrders(OrderType type) {
        require(type != null, "Choose an order type.");
        return orders.findAllById(orders.activeIds(type)).stream()
                .sorted(Comparator.comparing(PurchaseOrder::getPoNumber))
                .map(po -> new ActiveOrder(po.getId(), po.getPoNumber(), config(po).name()))
                .toList();
    }

    public Config save(Save request) {
        Config c = request.config();
        WorkflowRules.validate(c);
        require(request.scope() != null && (request.scope() != Scope.SELECTED
                || (request.selected() != null && !request.selected().isEmpty())), "Select active orders.");
        var previous = templates.findFirstByKindAndNameOrderByRevisionDesc(c.type(), c.name());
        if ((previous == null ? 0 : previous.getRevision()) != c.revision()) throw stale();
        Config next = new Config(c.type(), c.name(), c.revision() + 1, c.steps(), c.rules(), c.notifications());
        var row = new WorkflowTemplate();
        row.setKind(c.type());
        row.setName(c.name());
        row.setRevision(next.revision());
        row.setDefinition(mapper.writeValueAsString(next));
        try {
            templates.saveAndFlush(row);
        } catch (DataIntegrityViolationException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Template revision conflict. Reload configuration.", ex);
        }
        if (request.scope() != Scope.NEW_ONLY) {
            var ids = request.scope() == Scope.SELECTED ? request.selected() : orders.activeIds(c.type());
            for (UUID id : ids.stream().sorted().toList()) {
                PurchaseOrder po = lock(id);
                require(kind(po) == c.type() && !engine(po).closed(), "Select active POs of the same order type.");
                Config before = config(po);
                var progress = progress(po);
                for (Step old : before.steps()) {
                    if (progress.events().containsKey("start:" + old.name())) {
                        require(next.steps().stream().anyMatch(s -> s.active() && s.name().equals(old.name())),
                                po.getPoNumber() + ": cannot deactivate a started process: " + old.name());
                    }
                }
                for (Rule old : before.rules()) {
                    require(next.rules().stream().anyMatch(r -> r.key().equals(old.key())),
                            po.getPoNumber() + ": preserve existing document definitions or apply only to new POs.");
                }
                po.setWorkflowConfig(row.getDefinition());
                var updated = engine(po);
                updated.completeAutomatic();
                po.setWorkflowProgress(mapper.writeValueAsString(updated.changed()));
            }
        }
        return next;
    }

    private ResponseStatusException stale() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Template changed. Reload configuration.");
    }

    public Board preview(Preview request) {
        Config c = request.config();
        WorkflowRules.validate(c);
        require(request.created() != null && request.delivery() != null, "Choose preview dates.");
        var po = new PurchaseOrder();
        po.setCreatedAt(request.created().atZone(ZoneId.of(c.notifications().zone()))
                .withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime());
        po.setDeliveryDate(request.delivery());
        return new WorkflowEngine(c, po, new WorkflowEngine.Progress(), po.getCreatedAt()).board();
    }

    void assign(PurchaseOrder po, String name) {
        String template = name == null ? "Standard" : name;
        var row = templates.findFirstByKindAndNameOrderByRevisionDesc(kind(po), template);
        require(row != null || "Standard".equals(template), "Unknown workflow for this order type.");
        po.setWorkflowConfig(row == null ? mapper.writeValueAsString(WorkflowRules.standard(kind(po))) : row.getDefinition());
    }

    PurchaseOrder lock(UUID id) {
        return orders.lockById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "PO not found."));
    }

    private OrderType kind(PurchaseOrder po) {
        return po.getOrderType() == null ? OrderType.DOMESTIC : po.getOrderType();
    }

    private Config config(PurchaseOrder po) {
        return po.getWorkflowConfig() == null ? WorkflowRules.standard(kind(po))
                : mapper.readValue(po.getWorkflowConfig(), Config.class);
    }

    private WorkflowEngine.Progress progress(PurchaseOrder po) {
        return po.getWorkflowProgress() == null ? new WorkflowEngine.Progress()
                : mapper.readValue(po.getWorkflowProgress(), WorkflowEngine.Progress.class);
    }

    WorkflowEngine engine(PurchaseOrder po) {
        return new WorkflowEngine(config(po), po, progress(po), LocalDateTime.now());
    }

    void persist(PurchaseOrder po, WorkflowEngine engine) {
        engine.completeAutomatic();
        po.setWorkflowProgress(mapper.writeValueAsString(engine.changed()));
        if (po.getDispatchedAt() != null && !engine.closed() && engine.board().closureBlockers().isEmpty()) {
            po.setClosedAt(LocalDateTime.now());
            po.setStatus(PurchaseOrderStatus.COMPLETED);
        }
    }

    public Board action(UUID id, Action action) {
        var po = lock(id);
        var engine = engine(po);
        engine.act(action);
        persist(po, engine);
        return engine(po).board();
    }

    void productionEvent(PurchaseOrder po, ProductionStage stage, String status) {
        if (status == null) return;
        Operation op;
        if ("STARTED".equalsIgnoreCase(status.strip())) op = Operation.START;
        else if ("COMPLETED".equalsIgnoreCase(status.strip())) op = Operation.COMPLETE;
        else return;
        var engine = engine(po);
        Board board = engine.board();
        for (var p : board.processes()) {
            if (p.step().stage() != stage || p.completed() != null) continue;
            if (p.started() == null) engine.act(new Action(Operation.START, p.step().name(), "", board.sequence()));
            if (op == Operation.COMPLETE && !engine.completed(p.step().name())) {
                engine.act(new Action(op, p.step().name(), "", board.sequence()));
            }
            persist(po, engine);
        }
    }
}

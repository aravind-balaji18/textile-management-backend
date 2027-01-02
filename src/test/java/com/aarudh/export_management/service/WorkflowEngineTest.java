package com.aarudh.export_management.service;

import com.aarudh.export_management.dto.Workflow.*;
import com.aarudh.export_management.model.PurchaseOrder;
import com.aarudh.export_management.model.enums.OrderType;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class WorkflowEngineTest {
    private final LocalDateTime created = LocalDateTime.of(2027, 1, 1, 10, 0);
    private final PurchaseOrder po = new PurchaseOrder();
    private final WorkflowEngine.Progress progress = new WorkflowEngine.Progress();
    private final Config standard = WorkflowRules.standard(OrderType.DOMESTIC);

    WorkflowEngineTest() {
        po.setCreatedAt(created);
        po.setDeliveryDate(created.plusDays(45).toLocalDate());
    }

    private Config config(Trigger trigger, String source, String gate, Integer safety) {
        var rules = new ArrayList<>(standard.rules());
        rules.add(new Rule("certificate", "Certificate", "Accounts", "QA", true, true, Set.of(Format.PDF),
                gate, true, new Deadline(trigger, source, 4, Unit.HOURS, LocalTime.of(17, 0), safety),
                new Escalation(Importance.HIGH, 120, 30, "Manager", 60, false, true)));
        return new Config(OrderType.DOMESTIC, "Factory", 1, List.of(new Step("Manufacturing", "", "",
                null, List.of(), false, 45 * 24, true, false, true)), rules, standard.notifications());
    }

    private Task certificate(WorkflowEngine engine) {
        return engine.board().tasks().stream().filter(t -> t.rule().key().equals("certificate")).findFirst().orElseThrow();
    }

    @Test
    void actualCompletionStartsClockAndWarningBoundariesAreInclusive() {
        var config = config(Trigger.PROCESS_COMPLETED, "Manufacturing", "", null);
        WorkflowRules.validate(config);
        var initial = new WorkflowEngine(config, po, progress, created);
        initial.act(new Action(Operation.START, "Manufacturing", "", 0));
        assertNull(certificate(initial).due());
        var early = created.plusDays(30);
        var completed = new WorkflowEngine(config, po, progress, early);
        completed.act(new Action(Operation.COMPLETE, "Manufacturing", "", 0));
        assertEquals(early.plusHours(4), certificate(completed).due());
        assertEquals(Level.NORMAL, completed.board().level());
        assertEquals(Level.YELLOW, new WorkflowEngine(config, po, progress, early.plusHours(2)).board().level());
        assertEquals(Level.RED, new WorkflowEngine(config, po, progress, early.plusMinutes(210)).board().level());
        assertEquals(Level.OVERDUE, new WorkflowEngine(config, po, progress, early.plusHours(4)).board().level());
    }

    @Test
    void safetyDeadlineAppliesBeforeDelayedProcessEvenStarts() {
        var config = config(Trigger.PROCESS_COMPLETED, "Manufacturing", "", 2);
        var engine = new WorkflowEngine(config, po, progress, created.plusDays(44));
        Task task = certificate(engine);
        assertNull(task.triggered());
        assertEquals(created.plusDays(43).withHour(17), task.due());
        assertTrue(task.reason().contains("Waiting for"));
        assertEquals(Level.OVERDUE, engine.board().level());
        engine.act(new Action(Operation.WAIVE, "certificate", "Customer exemption", 0));
        assertEquals(Level.NORMAL, engine.board().level());
        assertThrows(ResponseStatusException.class,
                () -> engine.act(new Action(Operation.WAIVE, "E_WAY_BILL", "Exemption", 0)));
    }

    @Test
    void revisedFilesRetainHistoryButNeedFreshApproval() {
        var config = config(Trigger.PO_CREATED, "", "Manufacturing", null);
        var engine = new WorkflowEngine(config, po, progress, created.plusDays(1));
        engine.upload("certificate", new WorkflowEngine.Upload("first.pdf", "first", created));
        assertEquals(Status.AWAITING_APPROVAL, certificate(engine).status());
        assertThrows(ResponseStatusException.class,
                () -> engine.act(new Action(Operation.START, "Manufacturing", "", 0)));
        engine.act(new Action(Operation.APPROVE, "certificate", "", 0));
        engine.act(new Action(Operation.START, "Manufacturing", "", 0));
        assertFalse(engine.board().closureBlockers().contains("Certificate"));
        assertEquals(Level.NORMAL, engine.board().level());
        engine.upload("certificate", new WorkflowEngine.Upload("second.pdf", "second", created.plusDays(1)));
        assertEquals("first.pdf", engine.file("certificate", 1).name());
        assertEquals(2, certificate(engine).versions().size());
        assertTrue(engine.board().closureBlockers().contains("Certificate"));
        assertEquals(Level.OVERDUE, engine.board().level());
    }

    @Test
    void rejectsCircularProcessDocumentDependenciesAndStaleActions() {
        var circular = config(Trigger.PROCESS_COMPLETED, "Manufacturing", "Manufacturing", null);
        assertThrows(ResponseStatusException.class, () -> WorkflowRules.validate(circular));
        var engine = new WorkflowEngine(standard, po, progress, created);
        assertThrows(ResponseStatusException.class, () -> engine.act(new Action(Operation.REQUEST, "PO_SHEET", "", 5)));
        po.setClosedAt(created);
        assertThrows(ResponseStatusException.class, () -> engine.act(new Action(Operation.REQUEST, "PO_SHEET", "", 0)));
    }

    @Test
    void processMaximumStartsAtActualStartAndOverdueProcessesRaiseBoardAlert() {
        var config = processConfig(null, Trigger.PO_CREATED, "", null);
        var engine = new WorkflowEngine(config, po, progress, created);
        var yarn = process(engine, "Yarn Dispatch");
        assertNull(yarn.due());
        engine.act(new Action(Operation.START, "Yarn Dispatch", "", 0));

        var late = new WorkflowEngine(config, po, progress, created.plusHours(49));
        yarn = process(late, "Yarn Dispatch");
        assertEquals(created.plusHours(48), yarn.due());
        assertEquals(Level.OVERDUE, yarn.level());
        assertEquals(Level.OVERDUE, late.board().level());
    }

    @Test
    void earlyCompletionMovesDependentScheduleAndRequiredDocumentGate() {
        var config = processConfig("Weaving", Trigger.PROCESS_MAX, "Yarn Dispatch", 0);
        WorkflowRules.validate(config);
        var starting = new WorkflowEngine(config, po, progress, created);
        starting.act(new Action(Operation.START, "Yarn Dispatch", "", 0));
        var task = certificate(starting);
        assertEquals(created.plusHours(48), task.due());
        var engine = new WorkflowEngine(config, po, progress, created.plusHours(24));
        engine.act(new Action(Operation.COMPLETE, "Yarn Dispatch", "", 0));
        assertEquals(created.plusHours(24), certificate(engine).due());
        assertEquals(Level.OVERDUE, certificate(engine).level());
        assertEquals(Level.OVERDUE, engine.board().level());
        var weaving = process(engine, "Weaving");
        assertTrue(weaving.blockedBy().contains("Certificate"));
        assertThrows(ResponseStatusException.class,
                () -> engine.act(new Action(Operation.START, "Weaving", "", 0)));

        engine.upload("certificate", new WorkflowEngine.Upload("weaving.pdf", "weaving", created));
        engine.act(new Action(Operation.APPROVE, "certificate", "", 0));
        engine.act(new Action(Operation.START, "Weaving", "", 0));
        assertEquals(created.plusHours(48), process(engine, "Weaving").due());
    }

    @Test
    void projectedScheduleUsesEstimatedDurationsWithoutDeliveryDate() {
        var config = processConfig("Weaving", Trigger.PROCESS_COMPLETED, "Yarn Dispatch", 6);
        WorkflowRules.validate(config);
        var board = new WorkflowEngine(config, po, new WorkflowEngine.Progress(), created).projectedBoard();
        assertTrue(board.projected());
        assertEquals(created, process(board, "Yarn Dispatch").started());
        assertEquals(created.plusHours(48), process(board, "Yarn Dispatch").completed());
        assertEquals(created.plusHours(48), process(board, "Weaving").started());
        assertEquals(created.plusHours(72), process(board, "Weaving").due());
        assertEquals(created.plusHours(54), board.tasks().stream()
                .filter(task -> task.rule().key().equals("certificate")).findFirst().orElseThrow().due());
    }

    private Config processConfig(String documentFor, Trigger trigger, String source, Integer offset) {
        var rules = new ArrayList<>(standard.rules());
        if (documentFor != null) {
            rules.add(new Rule("certificate", "Certificate", "Accounts", "QA", true, true, Set.of(Format.PDF),
                    documentFor, false, new Deadline(trigger, source, offset, Unit.HOURS, LocalTime.of(17, 0), null),
                    new Escalation(Importance.HIGH, 120, 30, "Manager", 60, false, true)));
        }
        return new Config(OrderType.DOMESTIC, "Factory", 1, List.of(
                new Step("Yarn Dispatch", "", "", null, List.of(), false, 48, false, false, true),
                new Step("Weaving", "", "", null, List.of("Yarn Dispatch"), false, 24, false, false, true)),
                rules, standard.notifications());
    }

    private ProcessView process(WorkflowEngine engine, String name) {
        return process(engine.board(), name);
    }

    private ProcessView process(Board board, String name) {
        return board.processes().stream().filter(item -> item.step().name().equals(name)).findFirst().orElseThrow();
    }
}

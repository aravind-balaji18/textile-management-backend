package com.aarudh.export_management.service;

import com.aarudh.export_management.dto.Workflow;
import com.aarudh.export_management.dto.Workflow.*;
import com.aarudh.export_management.model.enums.OrderType;
import com.aarudh.export_management.model.enums.PoDocumentType;
import com.aarudh.export_management.model.enums.ProductionStage;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;

final class WorkflowRules {
    private WorkflowRules() {}

    static void require(boolean valid, String message) {
        if (!valid) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    static Config standard(OrderType type) {
        var names = new LinkedHashMap<PoDocumentType, String>();
        names.put(PoDocumentType.PO_SHEET, "Customer PO");
        names.put(PoDocumentType.DESIGN_SHEET, "Design");
        names.put(PoDocumentType.LABEL_ARTWORK, "Label artwork");
        names.put(PoDocumentType.PACKING_MATERIAL_ARTWORK, "Packing material artwork");
        Workflow.dispatch(type).forEach(key -> names.put(key, key.name().replace('_', ' ')));
        var rules = new ArrayList<Rule>();
        names.forEach((key, name) -> {
            boolean dispatch = Workflow.dispatch(type).contains(key);
            boolean required = dispatch || key == PoDocumentType.PO_SHEET || key == PoDocumentType.DESIGN_SHEET;
            rules.add(new Rule(key.name(), name, "", "", required, false, Set.of(Format.PDF),
                    "", dispatch, new Deadline(dispatch ? Trigger.DELIVERY_DATE : Trigger.PO_CREATED,
                    "", null, Unit.HOURS, LocalTime.of(17, 0), null),
                    new Escalation(Importance.MEDIUM, 1440, 0, "", null, true, true)));
        });
        var steps = Arrays.stream(ProductionStage.values()).map(stage ->
                new Step(stage.name().replace('_', ' '), "", "", stage, List.of(),
                        false, 0, false, false, true)).toList();
        return new Config(type, "Standard", 0, steps, rules, new Notifications(LocalTime.of(9, 0),
                null, null, true, true, true, true, LocalTime.MIN, LocalTime.of(23, 59),
                ZoneId.systemDefault().getId(), Set.of()));
    }

    static void validate(Config c) {
        require(c != null && c.type() != null && named(c.name()) && c.revision() >= 0
                && c.rules() != null && c.steps() != null, "Choose an order type and template name.");
        var n = c.notifications();
        require(n != null && n.morning() != null && n.from() != null && n.until() != null
                && n.from().isBefore(n.until()) && n.holidays() != null && n.zone() != null
                && (ZoneId.getAvailableZoneIds().contains(n.zone()) || ZoneId.systemDefault().getId().equals(n.zone()))
                && (n.repeatMinutes() == null || n.repeatMinutes() > 0), "Check notification hours, interval and time zone.");

        var steps = new HashMap<String, Step>();
        var stages = EnumSet.noneOf(ProductionStage.class);
        var documents = new HashMap<String, Rule>();
        var names = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        Map<String, List<String>> graph = new HashMap<>();
        for (Step s : c.steps()) {
            require(s != null && named(s.name()) && s.dependencies() != null && s.expectedHours() >= 0
                    && steps.put(s.name(), s) == null, "Invalid or duplicate process.");
            if (!s.active()) continue;
            require(s.stage() == null || stages.add(s.stage()), "Only one active process may use each production stage.");
            graph.put("start:" + s.name(), new ArrayList<>(s.dependencies().stream().map(d -> "end:" + d).toList()));
            graph.put("end:" + s.name(), new ArrayList<>(List.of("start:" + s.name())));
        }
        for (Rule r : c.rules()) {
            require(r != null && named(r.key()) && named(r.name()) && r.formats() != null && !r.formats().isEmpty()
                    && r.blocksProcess() != null && r.deadline() != null && r.escalation() != null
                    && documents.put(r.key(), r) == null && names.add(r.name()), "Invalid or duplicate document. Select formats.");
            require(r.required() || (!r.blocksClosure() && r.blocksProcess().isBlank()),
                    r.name() + ": optional documents cannot block work.");
            var d = r.deadline();
            var e = r.escalation();
            require(d.trigger() != null && d.unit() != null && d.cutoff() != null && d.source() != null
                    && range(d.offset(), 525600) && range(d.safetyDays(), 3650)
                    && (d.unit() == Unit.HOURS || d.unit() == Unit.MINUTES || range(d.offset(), 3650)),
                    r.name() + ": invalid deadline or missing trigger.");
            require(e.priority() != null && e.yellowMinutes() >= e.redMinutes() && e.redMinutes() >= 0
                    && range(e.escalateAfterMinutes(), 525600), r.name() + ": yellow lead must be >= red lead >= 0.");
            require(e.escalateAfterMinutes() == null || named(e.recipient()), r.name() + ": specify an escalation recipient.");
            require(Arrays.stream(PoDocumentType.values()).noneMatch(type -> type.name().equals(r.key())
                            && Workflow.dispatch(c.type() == OrderType.EXPORT ? OrderType.DOMESTIC : OrderType.EXPORT)
                            .contains(type) && !Workflow.dispatch(c.type()).contains(type)),
                    r.name() + ": dispatch document does not apply to this order type.");
            var dependencies = new ArrayList<String>();
            switch (d.trigger()) {
                case PROCESS_STARTED -> dependencies.add("start:" + d.source());
                case PROCESS_COMPLETED -> dependencies.add("end:" + d.source());
                case PROCESS_MAX -> dependencies.add("start:" + d.source());
                case DOCUMENT_APPROVED, DOCUMENT_UPLOADED -> dependencies.add("doc:" + d.source());
                default -> { }
            }
            graph.put("doc:" + r.key(), dependencies);
            if (!r.blocksProcess().isBlank()) {
                var gate = graph.get("start:" + r.blocksProcess());
                require(gate != null, "Missing or inactive process: " + r.blocksProcess());
                gate.add("doc:" + r.key());
            }
        }
        for (var builtin : standard(c.type()).rules()) {
            Rule rule = documents.get(builtin.key());
            require(rule != null && rule.formats().contains(Format.PDF), "Keep PDF enabled for " + builtin.name());
            if (builtin.blocksClosure()) {
                require(rule.required() && rule.blocksClosure(), builtin.name() + " must block dispatch.");
            }
        }
        for (Rule r : c.rules()) {
            if (r.deadline().trigger() == Trigger.DOCUMENT_APPROVED) {
                var source = documents.get(r.deadline().source());
                require(source != null && source.approval(), r.name() + ": select a document requiring approval.");
            }
        }
        for (Step s : c.steps()) {
            if (s.active() && s.automatic()) require(graph.get("start:" + s.name()).size() > s.dependencies().size(),
                    s.name() + ": automatic completion requires at least one blocking document.");
        }
        Set<String> done = new HashSet<>();
        for (String key : graph.keySet()) visit(key, graph, new HashSet<>(), done);
    }

    private static void visit(String key, Map<String, List<String>> graph, Set<String> visiting, Set<String> done) {
        if (done.contains(key)) return;
        require(graph.containsKey(key), "Unknown or inactive dependency: " + key);
        require(visiting.add(key), "Circular dependency involving " + key);
        for (String next : graph.get(key)) visit(next, graph, visiting, done);
        visiting.remove(key);
        done.add(key);
    }

    private static boolean named(String value) {
        return value != null && !value.isBlank() && value.equals(value.strip()) && value.length() <= 100;
    }

    private static boolean range(Integer value, int max) {
        return value == null || (value >= 0 && value <= max);
    }
}

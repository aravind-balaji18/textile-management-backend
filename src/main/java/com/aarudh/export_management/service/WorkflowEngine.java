package com.aarudh.export_management.service;

import com.aarudh.export_management.dto.Workflow;
import com.aarudh.export_management.dto.Workflow.*;
import com.aarudh.export_management.model.PurchaseOrder;
import com.aarudh.export_management.model.enums.PoDocumentStatus;
import com.aarudh.export_management.model.enums.PurchaseOrderStatus;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.util.*;

import static com.aarudh.export_management.service.WorkflowRules.require;

final class WorkflowEngine {
    record Upload(String name, String path, LocalDateTime at) {}
    record Progress(long sequence, Map<String, LocalDateTime> events, Map<String, String> waivers,
                    Map<String, List<Upload>> files) {
        Progress() {
            this(0, new HashMap<>(), new HashMap<>(), new HashMap<>());
        }
    }

    private final Config config;
    private final PurchaseOrder po;
    private final Progress progress;
    private final LocalDateTime now;
    private final Map<String, LocalDateTime> events;

    WorkflowEngine(Config config, PurchaseOrder po, Progress progress, LocalDateTime now) {
        this.config = config;
        this.po = po;
        this.progress = progress;
        this.now = now;
        this.events = progress.events();
        for (var doc : po.getDocuments()) {
            var key = doc.getDocumentType().name();
            if (doc.getStatus() == PoDocumentStatus.UPLOADED && doc.getFilePath() != null
                    && !progress.files().containsKey(key)) {
                var at = doc.getUploadedAt() == null ? po.getCreatedAt() : doc.getUploadedAt();
                upload(key, new Upload(doc.getFileName(), doc.getFilePath(), at));
            }
            if (doc.getStatus() == PoDocumentStatus.PENDING) events.putIfAbsent("request:" + key, doc.getCreatedAt());
        }
    }

    Progress changed() {
        return new Progress(progress.sequence() + 1, events, progress.waivers(), progress.files());
    }

    boolean closed() {
        return po.getClosedAt() != null || po.getStatus() == PurchaseOrderStatus.COMPLETED
                || po.getStatus() == PurchaseOrderStatus.CANCELLED;
    }

    void checkSequence(long sequence) {
        if (closed() || sequence != progress.sequence()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "PO closed or changed. Refresh the checklist.");
        }
    }

    Rule rule(String key) {
        return config.rules().stream().filter(r -> r.key().equals(key)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown document."));
    }

    void upload(String key, Upload file) {
        progress.files().computeIfAbsent(key, ignored -> new ArrayList<>()).add(file);
        events.put("upload:" + key, file.at());
        events.remove("approve:" + key);
        progress.waivers().remove(key);
    }

    Upload file(String key, int version) {
        var files = progress.files().getOrDefault(key, List.of());
        require(version > 0 && version <= files.size(), "Document version not found.");
        return files.get(version - 1);
    }

    void remove(String key) {
        events.remove("upload:" + key);
        events.remove("approve:" + key);
        events.put("request:" + key, now);
    }

    void act(Action action) {
        checkSequence(action.sequence());
        String key = action.key();
        require(action.operation() != null && key != null, "Select a checklist action.");
        if (action.operation() == Operation.START || action.operation() == Operation.COMPLETE) {
            ProcessView step = board().processes().stream().filter(p -> p.step().name().equals(key)).findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown process."));
            require(step.completed() == null && step.blockedBy().isBlank(), "Process closed or waiting for " + step.blockedBy());
            if (action.operation() == Operation.START) {
                require(step.started() == null, "Process already started.");
                events.put("start:" + key, now);
            } else {
                require(step.started() != null, "Start the process before completing it.");
                events.put("end:" + key, now);
            }
        } else {
            Rule rule = rule(key);
            switch (action.operation()) {
                case REQUEST -> {
                    require(!events.containsKey("upload:" + key), "Document already received.");
                    progress.waivers().remove(key);
                    events.put("request:" + key, now);
                }
                case APPROVE -> {
                    require(task(rule).status() == Status.AWAITING_APPROVAL, "Upload a document requiring approval first.");
                    events.put("approve:" + key, now);
                }
                case WAIVE -> {
                    require(Workflow.dispatch(config.type()).stream().noneMatch(t -> t.name().equals(key)),
                            "Mandatory dispatch documents cannot be waived.");
                    require(action.reason() != null && !action.reason().isBlank(), "Enter a reason for not requiring this document.");
                    progress.waivers().put(key, action.reason().strip());
                }
                case REINSTATE -> progress.waivers().remove(key);
                default -> throw new IllegalStateException("Unsupported checklist action");
            }
        }
    }

    boolean completed(String name) {
        return events.containsKey("end:" + name);
    }

    void completeAutomatic() {
        for (ProcessView p : board().processes()) {
            if (p.step().automatic() && p.started() != null && p.completed() == null && p.blockedBy().isEmpty()) {
                events.put("end:" + p.step().name(), now);
            }
        }
    }

    Board board() {
        return board(false);
    }

    Board projectedBoard() {
        boolean advanced;
        do {
            advanced = false;
            for (Step step : config.steps()) {
                if (!step.active()) continue;
                String start = "start:" + step.name();
                String end = "end:" + step.name();
                if (events.containsKey(end)) continue;
                if (!events.containsKey(start)) {
                    LocalDateTime ready = processReadyAt(step);
                    if (ready == null) continue;
                    events.put(start, ready);
                    advanced = true;
                }
                if (step.expectedHours() > 0) {
                    events.put(end, events.get(start).plusHours(step.expectedHours()));
                    advanced = true;
                }
            }
        } while (advanced);
        return board(true);
    }

    private LocalDateTime processReadyAt(Step step) {
        if (step.dependencies().isEmpty()) return po.getCreatedAt();
        var completions = step.dependencies().stream().map(name -> events.get("end:" + name))
                .filter(Objects::nonNull).toList();
        if (step.anyDependency()) return completions.stream().min(LocalDateTime::compareTo).orElse(null);
        return completions.size() == step.dependencies().size()
                ? completions.stream().max(LocalDateTime::compareTo).orElse(null) : null;
    }

    private Board board(boolean projected) {
        List<Task> tasks = config.rules().stream().map(this::task)
                .sorted(Comparator.comparing(Task::level).thenComparing(t -> t.rule().escalation().priority())
                        .reversed()).toList();
        var blockers = new ArrayList<String>();
        tasks.stream().filter(t -> !t.satisfied() && t.rule().blocksClosure()).forEach(t -> blockers.add(t.rule().name()));
        var processes = new ArrayList<ProcessView>();
        for (Step step : config.steps()) {
            if (!step.active()) continue;
            var started = events.get("start:" + step.name());
            var completed = events.get("end:" + step.name());
            var missing = step.dependencies().stream().filter(d -> !events.containsKey("end:" + d)).toList();
            var waiting = new ArrayList<String>();
            if (started == null && !missing.isEmpty() && (!step.anyDependency() || missing.size() == step.dependencies().size())) {
                waiting.add(String.join(step.anyDependency() ? " or " : ", ", missing));
            }
            if (!projected && (started == null || completed == null)) {
                tasks.stream().filter(t -> !t.satisfied() && step.name().equals(t.rule().blocksProcess()))
                        .map(t -> t.rule().name()).forEach(waiting::add);
            }
            String blocked = String.join(", ", waiting);
            LocalDateTime due = started == null || step.expectedHours() == 0 ? null
                    : local(started.plusHours(step.expectedHours()));
            Level processLevel = due != null && completed == null && !closed()
                    && !local(now).isBefore(due) ? Level.OVERDUE : Level.NORMAL;
            if (step.mandatory() && completed == null) blockers.add(step.name());
            processes.add(new ProcessView(step, local(started), local(completed), due, processLevel, blocked));
        }
        Level level = Level.NORMAL;
        if (!closed()) {
            for (Task task : tasks) level = moreUrgent(level, task.level());
            for (ProcessView process : processes) level = moreUrgent(level, process.level());
        }
        return new Board(config.name(), config.revision(), progress.sequence(), closed(), local(now),
                processes, tasks, level, config.notifications(), blockers, projected);
    }

    private static Level moreUrgent(Level first, Level second) {
        return first.ordinal() >= second.ordinal() ? first : second;
    }

    private Task task(Rule r) {
        var key = r.key();
        var d = r.deadline();
        var anchor = switch (d.trigger()) {
            case PO_CREATED -> local(po.getCreatedAt());
            case DELIVERY_DATE -> po.getDeliveryDate() == null ? null : po.getDeliveryDate().atTime(d.cutoff());
            case PROCESS_STARTED -> local(events.get("start:" + d.source()));
            case PROCESS_COMPLETED -> local(events.get("end:" + d.source()));
            case PROCESS_MAX -> processCompletionLimit(d.source());
            case DOCUMENT_UPLOADED -> local(events.get("upload:" + d.source()));
            case DOCUMENT_APPROVED -> local(events.get("approve:" + d.source()));
        };
        LocalDateTime due = deadline(d, anchor);
        String source = switch (d.trigger()) {
            case DOCUMENT_UPLOADED, DOCUMENT_APPROVED -> rule(d.source()).name();
            default -> d.source();
        };
        String reason = switch (d.trigger()) {
            case PROCESS_MAX -> (anchor == null ? "Waiting for " : "By maximum completion of ") + source;
            case PROCESS_COMPLETED -> (anchor == null ? "Waiting for " : "After completion of ") + source;
            case PO_CREATED -> "From PO creation";
            case DELIVERY_DATE -> "From delivery date";
            case PROCESS_STARTED -> (anchor == null ? "Waiting for " : "After start of ") + source;
            case DOCUMENT_UPLOADED -> (anchor == null ? "Waiting for " : "After upload of ") + source;
            case DOCUMENT_APPROVED -> (anchor == null ? "Waiting for " : "After approval of ") + source;
        };
        if (d.offset() != null) {
            reason += (d.trigger() == Trigger.DELIVERY_DATE ? " - " : " + ") + d.offset() + " " + d.unit();
        }
        if (d.safetyDays() != null && po.getDeliveryDate() != null) {
            LocalDateTime safety = po.getDeliveryDate().minusDays(d.safetyDays()).atTime(d.cutoff());
            if (due == null || safety.isBefore(due)) {
                due = safety;
                reason += " / delivery safety deadline";
            }
        }
        Status status;
        if (progress.waivers().containsKey(key)) {
            status = Status.NOT_REQUIRED;
            reason = progress.waivers().get(key);
        } else if (events.containsKey("upload:" + key)) {
            status = !r.approval() ? Status.RECEIVED :
                    events.containsKey("approve:" + key) ? Status.APPROVED : Status.AWAITING_APPROVAL;
        } else if (events.containsKey("request:" + key)) {
            status = Status.REQUESTED;
            for (var doc : po.getDocuments()) {
                if (doc.getDocumentType().name().equals(key) && doc.getPendingReason() != null) {
                    reason += " / " + doc.getPendingReason().name().replace('_', ' ');
                }
            }
        } else {
            status = Status.NOT_REQUESTED;
        }
        boolean satisfied = status == Status.APPROVED || status == Status.RECEIVED || status == Status.NOT_REQUIRED;
        Level level = Workflow.level(r, satisfied, closed(), local(now), due);
        var e = r.escalation();
        if (!closed() && !satisfied && r.required() && due != null) {
            var time = local(now);
            if (e.escalateAfterMinutes() != null && !time.isBefore(due.plusMinutes(e.escalateAfterMinutes()))) {
                reason += " / escalate to " + e.recipient();
            }
        }
        var versions = progress.files().getOrDefault(key, List.of()).stream()
                .map(f -> new FileVersion(f.name(), local(f.at()))).toList();
        return new Task(r, status, reason, anchor, due, level, satisfied, versions);
    }

    private LocalDateTime processCompletionLimit(String name) {
        Step step = config.steps().stream().filter(candidate -> candidate.name().equals(name)).findFirst().orElse(null);
        if (step == null) return null;
        LocalDateTime started = events.get("start:" + name);
        if (started == null) return null;
        LocalDateTime completion = events.get("end:" + name);
        LocalDateTime limit = step.expectedHours() == 0 ? null : started.plusHours(step.expectedHours());
        if (limit == null) return local(completion);
        return local(completion == null || limit.isBefore(completion) ? limit : completion);
    }

    private LocalDateTime local(LocalDateTime serverTime) {
        return serverTime == null ? null : serverTime.atZone(ZoneId.systemDefault())
                .withZoneSameInstant(ZoneId.of(config.notifications().zone())).toLocalDateTime();
    }

    private LocalDateTime deadline(Deadline d, LocalDateTime anchor) {
        if (anchor == null || d.offset() == null) return null;
        if (d.offset() == 0 && d.trigger() != Trigger.DELIVERY_DATE) return anchor;
        int sign = d.trigger() == Trigger.DELIVERY_DATE ? -1 : 1;
        int amount = sign * d.offset();
        return switch (d.unit()) {
            case MINUTES -> anchor.plusMinutes(amount);
            case HOURS -> anchor.plusHours(amount);
            case DAYS -> anchor.plusDays(amount).with(d.cutoff());
            case WORKING_DAYS -> {
                LocalDate day = anchor.toLocalDate();
                for (int left = d.offset(); left > 0;) {
                    day = day.plusDays(sign);
                    if ((config.notifications().weekends() || day.getDayOfWeek().getValue() <= 5)
                            && !config.notifications().holidays().contains(day)) left--;
                }
                yield day.atTime(d.cutoff());
            }
        };
    }
}

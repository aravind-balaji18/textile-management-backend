package com.aarudh.export_management.service;

import com.aarudh.export_management.dto.Workflow.*;
import com.aarudh.export_management.model.PoDocument;
import com.aarudh.export_management.model.PurchaseOrder;
import com.aarudh.export_management.model.enums.*;
import com.aarudh.export_management.repository.PoDocumentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.ZipFile;

import static com.aarudh.export_management.service.WorkflowRules.require;

@Service
@RequiredArgsConstructor
@Transactional
public class PoDocumentService {
    private final WorkflowService workflows;
    private final PoDocumentRepository documents;

    @Value("${file.storage.location}")
    private String storageLocation;

    public PoDocument uploadDocument(UUID poId, PoDocumentType type, MultipartFile file, PendingReason reason) {
        var po = workflows.lock(poId);
        ensureOpen(po);
        var engine = workflows.engine(po);
        if (file != null && !file.isEmpty()) {
            return store(po, engine, type.name(), file);
        }
        require(reason != null, "Either a file or a pending reason must be provided.");
        engine.rule(type.name());
        var doc = current(po, type);
        engine.remove(type.name());
        doc.setFileName(null);
        doc.setFilePath(null);
        doc.setUploadedAt(null);
        doc.setStatus(PoDocumentStatus.PENDING);
        doc.setPendingReason(reason);
        workflows.persist(po, engine);
        return documents.save(doc);
    }

    public Board uploadVersion(UUID id, String key, long sequence, MultipartFile file) {
        var po = workflows.lock(id);
        var engine = workflows.engine(po);
        engine.checkSequence(sequence);
        store(po, engine, key, file);
        return workflows.engine(po).board();
    }

    private PoDocument store(PurchaseOrder po, WorkflowEngine engine, String key, MultipartFile file) {
        var rule = engine.rule(key);
        String name = file.getOriginalFilename();
        require(name != null && name.matches("[^/\\\\\\p{Cntrl}]{1,240}") && !file.isEmpty(), "Invalid file name or empty file.");
        String suffix = name.substring(name.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT);
        if (suffix.equals("JPEG")) suffix = "JPG";
        String extension = suffix;
        var format = rule.formats().stream().filter(f -> f.name().equals(extension)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Allowed formats: " + rule.formats()));
        var relative = Path.of(po.getId().toString(), UUID.randomUUID() + "." + extension.toLowerCase(Locale.ROOT));
        Path target = resolve(relative.toString());
        try {
            Files.createDirectories(target.getParent());
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_ROLLED_BACK) {
                        try {
                            Files.deleteIfExists(target);
                        } catch (IOException ex) {
                            throw new java.io.UncheckedIOException("Could not clean up failed upload", ex);
                        }
                    }
                }
            });
            try (var in = file.getInputStream()) {
                Files.copy(in, target);
            }
            validateFormat(target, format);
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store document.", ex);
        }
        var upload = new WorkflowEngine.Upload(name, relative.toString(), LocalDateTime.now());
        engine.upload(key, upload);
        var type = Arrays.stream(PoDocumentType.values()).filter(t -> t.name().equals(key)).findFirst();
        PoDocument document = null;
        if (type.isPresent()) {
            document = current(po, type.get());
            document.setFileName(name);
            document.setFilePath(upload.path());
            document.setUploadedAt(upload.at());
            document.setStatus(PoDocumentStatus.UPLOADED);
            document.setPendingReason(null);
            document = documents.save(document);
            if (type.get() == PoDocumentType.PO_SHEET && po.getStatus() == PurchaseOrderStatus.INITIATED) {
                po.setStatus(PurchaseOrderStatus.PROCESSING);
            }
        }
        workflows.persist(po, engine);
        return document;
    }

    private void validateFormat(Path target, Format format) throws IOException {
        if (format == Format.XLSX) {
            try (var zip = new ZipFile(target.toFile())) {
                require(zip.getEntry("xl/workbook.xml") != null && zip.getEntry("xl/vbaProject.bin") == null,
                        "Select an XLSX workbook without macros.");
            } catch (java.util.zip.ZipException ex) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid workbook.", ex);
            }
            return;
        }
        String signature = switch (format) {
            case PDF -> "255044462d";
            case PNG -> "89504e470d0a1a0a";
            case JPG -> "ffd8ff";
            default -> throw new IllegalStateException("Unsupported format");
        };
        try (var in = Files.newInputStream(target)) {
            require(java.util.HexFormat.of().formatHex(in.readNBytes(signature.length() / 2)).equals(signature),
                    "The document content does not match its extension.");
        }
    }

    private PoDocument current(PurchaseOrder po, PoDocumentType type) {
        return po.getDocuments().stream().filter(d -> d.getDocumentType() == type).findFirst().orElseGet(() -> {
            var doc = new PoDocument();
            doc.setDocumentType(type);
            doc.setPurchaseOrder(po);
            po.getDocuments().add(doc);
            return doc;
        });
    }

    public PurchaseOrder startDispatch(UUID poId) {
        var po = workflows.lock(poId);
        ensureOpen(po);
        if (po.getDispatchedAt() == null) po.setDispatchedAt(LocalDateTime.now());
        workflows.persist(po, workflows.engine(po));
        return po;
    }

    public Resource getDocument(UUID poId, PoDocumentType type) {
        return resource(documents.findByPurchaseOrderIdAndDocumentType(poId, type).orElseThrow(this::missing));
    }

    public Resource getDocument(UUID id) {
        return resource(documents.findById(id).orElseThrow(this::missing));
    }

    public Resource version(UUID id, String key, int version) {
        return resource(workflows.engine(workflows.lock(id)).file(key, version).path());
    }

    private Resource resource(PoDocument doc) {
        if (doc.getStatus() != PoDocumentStatus.UPLOADED) throw missing();
        return resource(doc.getFilePath());
    }

    private Resource resource(String relative) {
        var file = resolve(relative);
        if (!Files.isRegularFile(file) || !Files.isReadable(file)) throw missing();
        return new FileSystemResource(file);
    }

    private Path resolve(String relative) {
        Path root = Path.of(storageLocation).toAbsolutePath().normalize();
        Path path = root.resolve(relative).normalize();
        if (!path.startsWith(root)) throw missing();
        return path;
    }

    private ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found.");
    }

    public void removeDocument(UUID poId, PoDocumentType type) {
        var po = workflows.lock(poId);
        ensureOpen(po);
        var engine = workflows.engine(po);
        var doc = po.getDocuments().stream().filter(d -> d.getDocumentType() == type
                && d.getStatus() == PoDocumentStatus.UPLOADED).findFirst().orElseThrow(this::missing);
        engine.remove(type.name());
        po.getDocuments().remove(doc);
        workflows.persist(po, engine);
    }

    public void removeDocument(UUID id) {
        var doc = documents.findById(id).orElseThrow(this::missing);
        removeDocument(doc.getPurchaseOrder().getId(), doc.getDocumentType());
    }

    private void ensureOpen(PurchaseOrder po) {
        if (workflows.engine(po).closed()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Closed purchase orders cannot be changed.");
        }
    }
}

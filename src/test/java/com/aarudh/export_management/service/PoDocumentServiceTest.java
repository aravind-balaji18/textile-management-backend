package com.aarudh.export_management.service;

import com.aarudh.export_management.model.PoDocument;
import com.aarudh.export_management.model.PurchaseOrder;
import com.aarudh.export_management.model.enums.OrderType;
import com.aarudh.export_management.model.enums.PoDocumentStatus;
import com.aarudh.export_management.model.enums.PoDocumentType;
import com.aarudh.export_management.model.enums.PurchaseOrderStatus;
import com.aarudh.export_management.repository.PoDocumentRepository;
import com.aarudh.export_management.repository.PurchaseOrderRepository;
import com.aarudh.export_management.repository.WorkflowTemplateRepository;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PoDocumentServiceTest {
    private final UUID poId = UUID.randomUUID();
    private final PurchaseOrderRepository purchaseOrderRepository = mock(PurchaseOrderRepository.class);
    private final PoDocumentRepository poDocumentRepository = mock(PoDocumentRepository.class);
    private final PurchaseOrder purchaseOrder = new PurchaseOrder();
    private PoDocumentService service;

    @BeforeEach
    void setUp() {
        purchaseOrder.setId(poId);
        purchaseOrder.setOrderType(OrderType.DOMESTIC);
        purchaseOrder.setStatus(PurchaseOrderStatus.PROCESSING);
        purchaseOrder.setCreatedAt(java.time.LocalDateTime.now());
        when(purchaseOrderRepository.lockById(poId)).thenReturn(Optional.of(purchaseOrder));
        service = new PoDocumentService(new WorkflowService(mock(WorkflowTemplateRepository.class),
                purchaseOrderRepository, new ObjectMapper()), poDocumentRepository);
    }

    @Test
    void domesticDispatchClosesOnlyAfterAllRequiredDocumentsAreUploaded() {
        service.startDispatch(poId);
        assertNotNull(purchaseOrder.getDispatchedAt());
        assertNull(purchaseOrder.getClosedAt());
        assertEquals(PurchaseOrderStatus.PROCESSING, purchaseOrder.getStatus());

        addUploaded(PoDocumentType.DOMESTIC_INVOICE);
        addUploaded(PoDocumentType.PACKING_LIST);
        service.startDispatch(poId);
        assertNull(purchaseOrder.getClosedAt());

        addUploaded(PoDocumentType.E_WAY_BILL);
        service.startDispatch(poId);
        assertNotNull(purchaseOrder.getClosedAt());
        assertEquals(PurchaseOrderStatus.COMPLETED, purchaseOrder.getStatus());
    }

    @Test
    void exportDispatchRequiresAllFiveExportDocuments() {
        purchaseOrder.setOrderType(OrderType.EXPORT);
        addUploaded(PoDocumentType.EXPORT_INVOICE);
        addUploaded(PoDocumentType.PACKING_LIST);
        addUploaded(PoDocumentType.SHIPPING_BILL);
        addUploaded(PoDocumentType.SEA_WAY_BILL);
        service.startDispatch(poId);
        assertNull(purchaseOrder.getClosedAt());

        addUploaded(PoDocumentType.BILL_OF_LADING);
        service.startDispatch(poId);
        assertNotNull(purchaseOrder.getClosedAt());
        assertEquals(PurchaseOrderStatus.COMPLETED, purchaseOrder.getStatus());
    }

    @Test
    void closedPurchaseOrderCannotBeDispatchedAgainOrChanged() {
        purchaseOrder.setClosedAt(java.time.LocalDateTime.now());
        assertThrows(ResponseStatusException.class, () -> service.uploadDocument(
                poId, PoDocumentType.PO_SHEET, null, null));
    }

    private void addUploaded(PoDocumentType type) {
        PoDocument document = new PoDocument();
        document.setStatus(PoDocumentStatus.UPLOADED);
        document.setDocumentType(type);
        document.setFileName(type + ".pdf");
        document.setFilePath(document.getFileName());
        purchaseOrder.getDocuments().add(document);
    }
}

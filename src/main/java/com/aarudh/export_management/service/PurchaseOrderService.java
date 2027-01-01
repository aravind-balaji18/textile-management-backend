package com.aarudh.export_management.service;

import com.aarudh.export_management.dto.CreatePurchaseOrderRequest;
import com.aarudh.export_management.dto.DocumentResponse;
import com.aarudh.export_management.dto.PurchaseOrderResponse;
import com.aarudh.export_management.dto.UpdatePurchaseOrderRequest;
import com.aarudh.export_management.model.Customer;
import com.aarudh.export_management.model.PurchaseOrder;
import com.aarudh.export_management.model.enums.OrderType;
import com.aarudh.export_management.model.enums.PurchaseOrderStatus;
import com.aarudh.export_management.repository.CustomerRepository;
import com.aarudh.export_management.repository.PurchaseOrderRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;
import java.math.BigDecimal;

@Service
public class PurchaseOrderService {
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final CustomerRepository customerRepository;
    private final WorkflowService workflows;

    public PurchaseOrderService(
            PurchaseOrderRepository purchaseOrderRepository,
            CustomerRepository customerRepository, WorkflowService workflows) {
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.customerRepository = customerRepository;
        this.workflows = workflows;
    }

    @Transactional(readOnly = true)
    public List<PurchaseOrderResponse> getAllPurchaseOrders() {
        return purchaseOrderRepository.trackingOrders()
                .stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public PurchaseOrderResponse getPurchaseOrder(UUID poId) {
        PurchaseOrder purchaseOrder = purchaseOrderRepository.findById(poId)
                .orElseThrow(() -> new IllegalArgumentException("PO not found: " + poId));
        return toResponse(purchaseOrder);
    }

    @Transactional
    public PurchaseOrderResponse createPurchaseOrder(CreatePurchaseOrderRequest request) {

        if (purchaseOrderRepository.existsByPoNumber(request.poNumber())) {
            throw new IllegalArgumentException(
                    "Purchase order already exists: " + request.poNumber()
            );
        }

        PurchaseOrder purchaseOrder = new PurchaseOrder();

        purchaseOrder.setPoNumber(request.poNumber());
        purchaseOrder.setCustomer(findCustomer(request.customerId()));
        purchaseOrder.setDeliveryDate(request.deliveryDate());
        purchaseOrder.setStatus(PurchaseOrderStatus.INITIATED);
        purchaseOrder.setOrderType(request.orderType() != null ? request.orderType() : OrderType.DOMESTIC);
        purchaseOrder.setAllocatedPurchaseAmount(request.allocatedPurchaseAmount() != null
                ? request.allocatedPurchaseAmount() : BigDecimal.ZERO);
        workflows.assign(purchaseOrder, request.workflowTemplate());

        return toResponse(purchaseOrderRepository.save(purchaseOrder));
    }

    @Transactional
    public PurchaseOrderResponse updatePurchaseOrder(UUID poId, UpdatePurchaseOrderRequest request) {

        PurchaseOrder purchaseOrder = workflows.lock(poId);
        if (workflows.engine(purchaseOrder).closed() || request.status() == PurchaseOrderStatus.COMPLETED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Use dispatch to close an open PO.");
        }
        if (request.poNumber() != null) {
            purchaseOrder.setPoNumber(request.poNumber());
        }
        if (request.customerId() != null) {
            purchaseOrder.setCustomer(findCustomer(request.customerId()));
        }
        if (request.deliveryDate() != null) {
            purchaseOrder.setDeliveryDate(request.deliveryDate());
        }
        if (request.status() != null) {
            purchaseOrder.setStatus(request.status());
        }
        if (request.orderType() != null && request.orderType() != purchaseOrder.getOrderType()) {
            if (purchaseOrder.getWorkflowProgress() != null || purchaseOrder.getDispatchedAt() != null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot switch order type after workflow activity.");
            }
            purchaseOrder.setOrderType(request.orderType());
            workflows.assign(purchaseOrder, null);
        }
        if (request.allocatedPurchaseAmount() != null) {
            purchaseOrder.setAllocatedPurchaseAmount(request.allocatedPurchaseAmount());
        }
        return toResponse(purchaseOrderRepository.save(purchaseOrder));
    }

    private PurchaseOrderResponse toResponse(PurchaseOrder purchaseOrder) {
        return new PurchaseOrderResponse(
                purchaseOrder.getId(),
                purchaseOrder.getPoNumber(),
                purchaseOrder.getDeliveryDate(),
                purchaseOrder.getStatus(),
                purchaseOrder.getDocuments().stream()
                        .map(document -> new DocumentResponse(document.getId(), document.getDocumentType(),
                                document.getFileName(), document.getStatus(), document.getPendingReason()))
                        .toList(),
                purchaseOrder.getOrderType() != null ? purchaseOrder.getOrderType() : OrderType.DOMESTIC,
                purchaseOrder.getAllocatedPurchaseAmount() != null
                        ? purchaseOrder.getAllocatedPurchaseAmount() : BigDecimal.ZERO,
                purchaseOrder.getDispatchedAt(),
                purchaseOrder.getClosedAt(),
                purchaseOrder.getCreatedAt(),
                purchaseOrder.getUpdatedAt(),
                purchaseOrder.getCustomer() == null ? null : purchaseOrder.getCustomer().getId(),
                purchaseOrder.getCustomer() == null ? null : purchaseOrder.getCustomer().getName(),
                workflows.engine(purchaseOrder).board()
        );
    }

    private Customer findCustomer(UUID customerId) {
        return customerRepository.findById(customerId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Customer not found: " + customerId));
    }
}

package com.aarudh.export_management.service;

import com.aarudh.export_management.dto.CreatePurchaseOrderRequest;
import com.aarudh.export_management.dto.PurchaseOrderResponse;
import com.aarudh.export_management.model.Customer;
import com.aarudh.export_management.repository.CustomerRepository;
import com.aarudh.export_management.repository.PurchaseOrderRepository;
import com.aarudh.export_management.model.enums.OrderType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import com.aarudh.export_management.model.PurchaseOrder;
import com.aarudh.export_management.repository.WorkflowTemplateRepository;
import tools.jackson.databind.ObjectMapper;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PurchaseOrderServiceTest {
    private final PurchaseOrderRepository purchaseOrderRepository = mock(PurchaseOrderRepository.class);
    private final CustomerRepository customerRepository = mock(CustomerRepository.class);
    private final PurchaseOrderService service =
            new PurchaseOrderService(purchaseOrderRepository, customerRepository,
                    new WorkflowService(mock(WorkflowTemplateRepository.class), purchaseOrderRepository, new ObjectMapper()));

    @Test
    void newPurchaseOrderIsLinkedToSelectedCustomer() {
        UUID customerId = UUID.randomUUID();
        Customer customer = new Customer();
        customer.setId(customerId);
        customer.setName("Customer Ltd");
        when(purchaseOrderRepository.existsByPoNumber("PO-1001")).thenReturn(false);
        when(customerRepository.findById(customerId)).thenReturn(Optional.of(customer));
        when(purchaseOrderRepository.save(any(PurchaseOrder.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        PurchaseOrderResponse response = service.createPurchaseOrder(new CreatePurchaseOrderRequest(
                "PO-1001", customerId, LocalDate.of(2027, 2, 1),
                OrderType.DOMESTIC, BigDecimal.ZERO));

        assertEquals(customerId, response.customerId());
        assertEquals("Customer Ltd", response.customerName());
    }

    @Test
    void newPurchaseOrderRejectsUnknownCustomer() {
        UUID customerId = UUID.randomUUID();
        when(purchaseOrderRepository.existsByPoNumber("PO-1001")).thenReturn(false);
        when(customerRepository.findById(customerId)).thenReturn(Optional.empty());

        assertThrows(ResponseStatusException.class, () -> service.createPurchaseOrder(
                new CreatePurchaseOrderRequest("PO-1001", customerId,
                        LocalDate.of(2027, 2, 1), OrderType.DOMESTIC, BigDecimal.ZERO)));
    }
}

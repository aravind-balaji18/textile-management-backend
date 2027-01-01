package com.aarudh.export_management.service;

import com.aarudh.export_management.dto.CreateCustomerRequest;
import com.aarudh.export_management.dto.CustomerResponse;
import com.aarudh.export_management.dto.UpdateCustomerRequest;
import com.aarudh.export_management.model.Customer;
import com.aarudh.export_management.repository.CustomerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerServiceTest {
    private final CustomerRepository customerRepository = mock(CustomerRepository.class);
    private final CustomerService service = new CustomerService(customerRepository);

    @BeforeEach
    void setUp() {
        when(customerRepository.save(any(Customer.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void createCustomerRequiresEmailOrPhone() {
        CreateCustomerRequest request = new CreateCustomerRequest(
                "Customer", null, " ", null, null, null);

        assertThrows(ResponseStatusException.class, () -> service.createCustomer(request));
        verify(customerRepository, never()).save(any(Customer.class));
    }

    @Test
    void createCustomerTrimsAndPersistsDetails() {
        CreateCustomerRequest request = new CreateCustomerRequest(
                " Customer Ltd ", " contact@example.com ", null,
                " Office address ", " Shipping address ", " GST-123 ");

        CustomerResponse response = service.createCustomer(request);

        assertEquals("Customer Ltd", response.name());
        assertEquals("contact@example.com", response.email());
        assertEquals("Office address", response.officeAddress());
        assertEquals("Shipping address", response.shippingAddress());
        assertEquals("GST-123", response.gstNumber());
    }

    @Test
    void updateCustomerCannotRemoveBothContactMethods() {
        UUID customerId = UUID.randomUUID();
        when(customerRepository.findById(customerId)).thenReturn(Optional.of(new Customer()));

        UpdateCustomerRequest request = new UpdateCustomerRequest(
                "Customer", null, " ", null, null, null);

        assertThrows(ResponseStatusException.class, () -> service.updateCustomer(customerId, request));
        verify(customerRepository, never()).save(any(Customer.class));
    }
}

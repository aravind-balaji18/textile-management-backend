package com.aarudh.export_management.service;

import com.aarudh.export_management.dto.CreateCustomerRequest;
import com.aarudh.export_management.dto.CustomerResponse;
import com.aarudh.export_management.dto.UpdateCustomerRequest;
import com.aarudh.export_management.model.Customer;
import com.aarudh.export_management.repository.CustomerRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@Service
public class CustomerService {
    private final CustomerRepository customerRepository;

    public CustomerService(CustomerRepository customerRepository) {
        this.customerRepository = customerRepository;
    }

    @Transactional(readOnly = true)
    public List<CustomerResponse> getAllCustomers() {
        return customerRepository.findAllByOrderByNameAsc().stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public CustomerResponse createCustomer(CreateCustomerRequest request) {
        requireContactMethod(request.email(), request.phone());
        Customer customer = new Customer();
        applyDetails(customer, request.name(), request.email(), request.phone(),
                request.officeAddress(), request.shippingAddress(), request.gstNumber());
        return toResponse(customerRepository.save(customer));
    }

    @Transactional
    public CustomerResponse updateCustomer(UUID customerId, UpdateCustomerRequest request) {
        Customer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Customer not found: " + customerId));
        requireContactMethod(request.email(), request.phone());
        applyDetails(customer, request.name(), request.email(), request.phone(),
                request.officeAddress(), request.shippingAddress(), request.gstNumber());
        return toResponse(customerRepository.save(customer));
    }

    private void requireContactMethod(String email, String phone) {
        if (isBlank(email) && isBlank(phone)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Provide an email address or phone number");
        }
    }

    private void applyDetails(
            Customer customer,
            String name,
            String email,
            String phone,
            String officeAddress,
            String shippingAddress,
            String gstNumber) {
        customer.setName(name.trim());
        customer.setEmail(blankToNull(email));
        customer.setPhone(blankToNull(phone));
        customer.setOfficeAddress(blankToNull(officeAddress));
        customer.setShippingAddress(blankToNull(shippingAddress));
        customer.setGstNumber(blankToNull(gstNumber));
    }

    private CustomerResponse toResponse(Customer customer) {
        return new CustomerResponse(customer.getId(), customer.getName(), customer.getEmail(),
                customer.getPhone(), customer.getOfficeAddress(), customer.getShippingAddress(),
                customer.getGstNumber(), customer.getCreatedAt(), customer.getUpdatedAt());
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private String blankToNull(String value) {
        return isBlank(value) ? null : value.trim();
    }
}

package com.aarudh.export_management.repository;

import com.aarudh.export_management.model.PurchaseOrder;
import com.aarudh.export_management.model.enums.OrderType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PurchaseOrderRepository extends JpaRepository<PurchaseOrder, UUID> {

    boolean existsByPoNumber(String poNumber);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PurchaseOrder p where p.id = :id")
    Optional<PurchaseOrder> lockById(UUID id);

    @Query("select distinct p from PurchaseOrder p left join fetch p.documents left join fetch p.customer")
    List<PurchaseOrder> trackingOrders();

    @Query("""
            select p.id from PurchaseOrder p where p.closedAt is null
            and p.status not in (com.aarudh.export_management.model.enums.PurchaseOrderStatus.COMPLETED,
                                 com.aarudh.export_management.model.enums.PurchaseOrderStatus.CANCELLED)
            and coalesce(p.orderType, com.aarudh.export_management.model.enums.OrderType.DOMESTIC) = :type
            """)
    List<UUID> activeIds(OrderType type);
}

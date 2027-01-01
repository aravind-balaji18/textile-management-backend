package com.aarudh.export_management.repository;

import com.aarudh.export_management.model.WorkflowTemplate;
import com.aarudh.export_management.model.enums.OrderType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface WorkflowTemplateRepository extends JpaRepository<WorkflowTemplate, UUID> {
    @Query("""
            select t from WorkflowTemplate t where t.revision = (select max(v.revision)
            from WorkflowTemplate v where v.kind = t.kind and v.name = t.name) order by t.name
            """)
    List<WorkflowTemplate> latest();

    WorkflowTemplate findFirstByKindAndNameOrderByRevisionDesc(OrderType kind, String name);
}

package com.aarudh.export_management.model;

import com.aarudh.export_management.model.enums.OrderType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

@Entity
@Table(name = "workflow_templates", uniqueConstraints = @UniqueConstraint(columnNames = {"kind", "name", "revision"}))
@Getter
@Setter
public class WorkflowTemplate {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderType kind;

    @Column(nullable = false)
    private String name;

    private int revision;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String definition;
}

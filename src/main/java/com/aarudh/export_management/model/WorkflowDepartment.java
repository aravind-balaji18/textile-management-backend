package com.aarudh.export_management.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

@Entity
@Table(name = "workflow_departments")
@Getter
public class WorkflowDepartment {
    @Id
    @Column(length = 100)
    private String name;

    protected WorkflowDepartment() {}

    public WorkflowDepartment(String name) {
        this.name = name;
    }
}

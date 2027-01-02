package com.aarudh.export_management.service;

import com.aarudh.export_management.model.WorkflowDepartment;
import com.aarudh.export_management.repository.WorkflowDepartmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

@Service
@RequiredArgsConstructor
@Transactional
public class WorkflowDepartmentService {
    private final WorkflowDepartmentRepository departments;

    @Transactional(readOnly = true)
    public List<String> list() {
        return departments.findAll(Sort.by("name")).stream().map(WorkflowDepartment::getName).toList();
    }

    public List<String> replace(List<String> names) {
        if (names == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide a department list.");
        var normalized = new ArrayList<String>();
        var unique = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (String value : names) {
            if (value == null || value.isBlank() || value.length() > 100 || !value.equals(value.strip())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Department names must be nonblank, trimmed and at most 100 characters.");
            }
            if (!unique.add(value)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Department names must be unique (ignoring capitalization).");
            }
            normalized.add(value);
        }
        departments.deleteAllInBatch();
        departments.saveAll(normalized.stream().map(WorkflowDepartment::new).toList());
        departments.flush();
        return list();
    }
}

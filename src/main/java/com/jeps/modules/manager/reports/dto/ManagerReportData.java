package com.jeps.modules.manager.reports.dto;

import java.util.List;
import org.springframework.data.domain.Page;

public record ManagerReportData(
        String type,
        String title,
        List<String> headers,
        Page<List<Object>> page
) {
    public List<List<Object>> rows() {
        return page.getContent();
    }
}

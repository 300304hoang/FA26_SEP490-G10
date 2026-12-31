package com.jeps.modules.dashboard.controller;

import com.jeps.common.util.PageLinks;
import com.jeps.modules.manager.reports.dto.ManagerReportData;
import com.jeps.modules.manager.reports.dto.ManagerReportType;
import com.jeps.modules.manager.reports.service.ManagerReportService;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Manager dashboard and report pages. Feature pages live in their module controllers.
 */
@Controller
@RequestMapping("/manager")
public class ManagerController {

    private static final Logger log = LoggerFactory.getLogger(ManagerController.class);
    private final ManagerReportService reportService;

    public ManagerController(ManagerReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping
    public String managerHome() {
        return "redirect:/manager/dashboard";
    }

    @GetMapping("/reports")
    public String reports(@RequestParam(required = false) String type,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                          @RequestParam(defaultValue = "0") int page,
                          Model model) {
        ManagerReportType selectedType;
        try {
            selectedType = ManagerReportType.from(type);
        } catch (IllegalArgumentException exception) {
            selectedType = ManagerReportType.EXAM_RESULTS;
            model.addAttribute("reportError", exception.getMessage());
        }
        model.addAttribute("reportTypes", ManagerReportType.values());
        model.addAttribute("selectedType", selectedType.value());
        model.addAttribute("from", from == null ? "" : from);
        model.addAttribute("to", to == null ? "" : to);

        if (from != null && to != null && from.isAfter(to)) {
            model.addAttribute("reportError", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.");
            model.addAttribute("report", emptyReport(selectedType));
            return "pages/manager/report/manager-reports";
        }
        try {
            var report = reportService.getReport(selectedType.value(), from, to, PageRequest.of(Math.max(0, page), 20));
            model.addAttribute("report", report);
            model.addAttribute("reportPage", report.page());
            model.addAttribute("pageUrl", PageLinks.of("/manager/reports", "type", selectedType.value(),
                    "from", from == null ? null : from.toString(), "to", to == null ? null : to.toString()));
        } catch (DataAccessException exception) {
            log.error("Could not load manager report type {}", selectedType.value(), exception);
            model.addAttribute("reportError", "Không thể tải báo cáo. Vui lòng thử lại sau.");
            model.addAttribute("report", emptyReport(selectedType));
        }
        return "pages/manager/report/manager-reports";
    }

    @GetMapping("/reports/export")
    public ResponseEntity<byte[]> exportReport(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        ManagerReportType selectedType;
        try {
            selectedType = ManagerReportType.from(type);
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().contentType(MediaType.TEXT_PLAIN)
                    .body(exception.getMessage().getBytes(StandardCharsets.UTF_8));
        }
        if (from != null && to != null && from.isAfter(to)) {
            return ResponseEntity.badRequest().contentType(MediaType.TEXT_PLAIN)
                    .body("Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.".getBytes(StandardCharsets.UTF_8));
        }
        try {
            ManagerReportData report = reportService.getReport(selectedType.value(), from, to, Pageable.unpaged());
            String filename = "manager-report-" + selectedType.value() + ".xlsx";
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                    .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .body(toExcel(report));
        } catch (DataAccessException | IOException exception) {
            log.error("Could not export manager report type {}", selectedType.value(), exception);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.TEXT_PLAIN)
                    .body("Không thể xuất báo cáo. Vui lòng thử lại sau.".getBytes(StandardCharsets.UTF_8));
        }
    }

    private ManagerReportData emptyReport(ManagerReportType type) {
        return new ManagerReportData(type.value(), type.label(), type.headers(), Page.empty());
    }

    private byte[] toExcel(ManagerReportData report) throws IOException {
        try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Báo cáo");
            sheet.createFreezePane(0, 1);
            var bold = workbook.createFont();
            bold.setBold(true);
            var heading = workbook.createCellStyle();
            heading.setFont(bold);
            var dateStyle = workbook.createCellStyle();
            dateStyle.setDataFormat(workbook.createDataFormat().getFormat("dd/MM/yyyy HH:mm"));
            var header = sheet.createRow(0);
            for (int i = 0; i < report.headers().size(); i++) {
                var cell = header.createCell(i);
                cell.setCellValue(report.headers().get(i));
                cell.setCellStyle(heading);
                int width = i == 1 ? 40 : i == 2 ? 56 : i == report.headers().size() - 1 ? 26 : 18;
                sheet.setColumnWidth(i, width * 256);
            }
            int index = 1;
            for (var values : report.rows()) {
                var row = sheet.createRow(index++);
                for (int i = 0; i < values.size(); i++) {
                    var cell = row.createCell(i);
                    Object value = values.get(i);
                    if (value instanceof LocalDateTime date) {
                        cell.setCellValue(date);
                        cell.setCellStyle(dateStyle);
                    } else if (value instanceof Number number) {
                        cell.setCellValue(number.doubleValue());
                    } else {
                        cell.setCellValue(value.toString());
                    }
                }
            }
            workbook.write(output);
            return output.toByteArray();
        }
    }
}

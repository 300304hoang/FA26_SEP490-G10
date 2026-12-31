package com.jeps.unittest;

import com.jeps.modules.dashboard.controller.ManagerController;
import com.jeps.modules.manager.reports.repository.ManagerReportRepository;
import com.jeps.modules.manager.reports.service.ManagerReportService;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.ui.ExtendedModelMap;

import java.io.ByteArrayInputStream;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ManagerReportExportTest {
    private final LocalDate day = LocalDate.of(2026, 12, 31);
    private ManagerController controller;

    @BeforeEach
    void setUp() {
        var db = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1"));
        db.execute("create table users(user_id bigint, full_name varchar, username varchar, email varchar)");
        db.execute("create table exams(exam_id bigint, exam_title varchar, jlpt_level varchar)");
        db.execute("create table exam_results(result_id bigint, user_id bigint, exam_id bigint, total_score int, "
                + "percentage decimal(5,2), passed_status boolean, end_time timestamp with time zone)");
        db.execute("insert into users values (1, '=1+2', null, null)");
        db.execute("insert into exams values (1, 'Đề thi', 'N5')");
        for (int i = 1; i <= 21; i++) {
            db.update("insert into exam_results values (?, 1, 1, ?, 80.5, true, ?)", i, i,
                    Timestamp.from(Instant.parse("2026-12-30T17:05:00Z")));
        }
        for (String instant : new String[]{"2026-12-30T16:59:59Z", "2026-12-31T17:00:00Z"}) {
            db.update("insert into exam_results values (22, 1, 1, 99, 99, true, ?)", Timestamp.from(Instant.parse(instant)));
        }
        db.execute("create table courses(course_id bigint, title varchar, level varchar)");
        db.execute("create table course_registrations(user_id bigint, course_id bigint, progress_percent decimal(5,2), "
                + "status varchar, registered_at timestamp with time zone)");
        db.execute("insert into courses values (1, 'Tiếng Nhật', 'N5')");
        db.update("insert into course_registrations values (1, 1, 42.5, 'ACTIVE', ?)",
                Timestamp.from(Instant.parse("2026-12-31T16:59:00Z")));
        controller = new ManagerController(new ManagerReportService(new ManagerReportRepository(db)));
    }

    @Test
    void lastPageAndExportUseSameVietnameseDayAndStableOrder() throws Exception {
        var model = new ExtendedModelMap();
        controller.reports("exam-results", day, day, 999, model);
        var page = (Page<?>) model.get("reportPage");
        assertThat(page.getTotalElements()).isEqualTo(21);
        assertThat(page.getNumber()).isEqualTo(1);
        assertThat(page.getContent()).hasSize(1);
        assertThat(((Number) ((java.util.List<?>) page.getContent().get(0)).get(4)).intValue()).isOne();
        assertThat(model.get("pageUrl").toString()).contains("type=exam-results", "from=" + day, "to=" + day);

        var response = controller.exportReport("exam-results", day, day);
        assertThat(response.getHeaders().getContentDisposition().getFilename()).endsWith(".xlsx");
        assertThat(response.getHeaders().getContentType().toString()).endsWith("spreadsheetml.sheet");
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(response.getBody()))) {
            var sheet = workbook.getSheetAt(0);
            assertThat(sheet.getLastRowNum()).isEqualTo(21);
            assertThat(sheet.getPaneInformation().isFreezePane()).isTrue();
            assertThat(sheet.getRow(0).getCell(0).getCellStyle().getFont().getBold()).isTrue();
            assertThat(sheet.getColumnWidth(7)).isGreaterThanOrEqualTo(22 * 256);
            assertThat(sheet.getColumnWidth(1)).isGreaterThanOrEqualTo(32 * 256);
            var row = sheet.getRow(1);
            assertThat(row.getCell(1).getCellType()).isEqualTo(CellType.STRING);
            assertThat(row.getCell(1).getStringCellValue()).isEqualTo("=1+2");
            assertThat(row.getCell(4).getNumericCellValue()).isEqualTo(21);
            assertThat(row.getCell(5).getNumericCellValue()).isEqualTo(80.5);
            var date = row.getCell(7);
            assertThat(date.getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(DateUtil.isCellDateFormatted(date)).isTrue();
            assertThat(date.getCellStyle().getDataFormatString()).isEqualTo("dd/MM/yyyy HH:mm");
            assertThat(date.getLocalDateTimeCellValue()).isEqualTo(day.atTime(0, 5));
        }
    }

    @Test
    void exportsCourseProgressAndRegistrationDate() throws Exception {
        var response = controller.exportReport("course-enrollments", day, day);
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(response.getBody()))) {
            var row = workbook.getSheetAt(0).getRow(1);
            assertThat(row.getCell(4).getNumericCellValue()).isEqualTo(42.5);
            assertThat(row.getCell(6).getLocalDateTimeCellValue()).isEqualTo(day.atTime(23, 59));
        }
    }
}

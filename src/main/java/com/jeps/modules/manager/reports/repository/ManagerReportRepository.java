package com.jeps.modules.manager.reports.repository;

import com.jeps.modules.manager.reports.dto.ManagerReportType;
import com.jeps.common.util.PageLinks;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

@Repository
public class ManagerReportRepository {

    private static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private final JdbcTemplate jdbcTemplate;

    public ManagerReportRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Page<List<Object>> findReportRows(ManagerReportType type, LocalDate from, LocalDate to, Pageable pageable) {
        String dateColumn = type == ManagerReportType.EXAM_RESULTS ? "r.end_time" : "r.registered_at";
        StringBuilder sql = new StringBuilder(type == ManagerReportType.EXAM_RESULTS
                ? """
                    SELECT r.user_id, COALESCE(u.full_name, u.username, u.email, 'Học viên') AS learner_name,
                           e.exam_title AS report_name, e.jlpt_level AS level,
                           r.total_score, r.percentage, r.passed_status, r.end_time AS report_date
                    FROM exam_results r
                    JOIN exams e ON e.exam_id = r.exam_id
                    LEFT JOIN users u ON u.user_id = r.user_id
                    """
                : """
                    SELECT r.user_id, COALESCE(u.full_name, u.username, u.email, 'Học viên') AS learner_name,
                           c.title AS report_name, c.level AS level,
                           r.progress_percent, r.status, r.registered_at AS report_date
                    FROM course_registrations r
                    JOIN courses c ON c.course_id = r.course_id
                    LEFT JOIN users u ON u.user_id = r.user_id
                    """);

        List<Object> parameters = new ArrayList<>();
        List<String> conditions = new ArrayList<>();
        if (from != null) {
            conditions.add(dateColumn + " >= ?");
            parameters.add(Timestamp.from(from.atStartOfDay(VIETNAM_ZONE).toInstant()));
        }
        if (to != null) {
            conditions.add(dateColumn + " < ?");
            parameters.add(Timestamp.from(to.plusDays(1).atStartOfDay(VIETNAM_ZONE).toInstant()));
        }
        if (!conditions.isEmpty()) {
            sql.append(" WHERE ").append(String.join(" AND ", conditions));
        }
        long total = 0;
        if (pageable.isPaged()) {
            total = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM (" + sql + ") filtered",
                    Long.class, parameters.toArray());
            int size = pageable.getPageSize();
            pageable = PageRequest.of(PageLinks.clamp(pageable.getPageNumber(), size, total), size);
        }
        sql.append(" ORDER BY ").append(dateColumn).append(" DESC NULLS LAST")
                .append(type == ManagerReportType.EXAM_RESULTS ? ", r.result_id DESC" : ", r.user_id, r.course_id");
        if (pageable.isPaged()) {
            sql.append(" LIMIT ? OFFSET ?");
            parameters.add(pageable.getPageSize());
            parameters.add(pageable.getOffset());
        }

        RowMapper<List<Object>> rowMapper = type == ManagerReportType.EXAM_RESULTS
                ? (rs, rowNum) -> List.of(
                        value(rs.getString("user_id")),
                        value(rs.getString("learner_name")),
                        value(rs.getString("report_name")),
                        value(rs.getString("level")),
                        value(rs.getBigDecimal("total_score")),
                        value(rs.getBigDecimal("percentage")),
                        rs.getBoolean("passed_status") ? "Đạt" : "Chưa đạt",
                        localDate(rs.getTimestamp("report_date")))
                : (rs, rowNum) -> List.of(
                        value(rs.getString("user_id")),
                        value(rs.getString("learner_name")),
                        value(rs.getString("report_name")),
                        value(rs.getString("level")),
                        value(rs.getBigDecimal("progress_percent")),
                        value(rs.getString("status")),
                        localDate(rs.getTimestamp("report_date")));

        var rows = jdbcTemplate.query(sql.toString(), rowMapper, parameters.toArray());
        return pageable.isPaged() ? new PageImpl<>(rows, pageable, total) : new PageImpl<>(rows);
    }

    private Object value(Object value) {
        return value == null ? "" : value;
    }

    private Object localDate(Timestamp value) {
        return value == null ? "" : LocalDateTime.ofInstant(value.toInstant(), VIETNAM_ZONE);
    }
}

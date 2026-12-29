package com.jeps.modules.course.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jeps.modules.aisupplementary.service.LessonProgressService;
import com.jeps.modules.course.dto.CourseVersionDiff.CourseUpgradePreview;
import com.jeps.modules.course.dto.CourseVersionDiff;
import com.jeps.modules.course.dto.CourseVersionDiff.LessonPair;
import com.jeps.modules.course.dto.CourseVersionDiff.LessonContentDiff;
import com.jeps.modules.course.entity.CourseRegistration;
import com.jeps.modules.course.repository.CourseRegistrationRepository;
import com.jeps.modules.course.repository.CourseUpgradeRepository;
import com.jeps.modules.course.repository.CourseUpgradeRepository.Candidate;
import com.jeps.modules.course.repository.LessonRepository;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Học viên tự nguyện chuyển từ phiên bản đã mua sang phiên bản đang bán, miễn phí và một chiều.
 * Bài học được sao chép qua các phiên bản giữ nguyên trạng thái hoàn thành; riêng bài thi chỉ giữ khi vẫn là đề cũ.
 */
@Service
public class CourseUpgradeService {

    private final CourseUpgradeRepository upgrades;
    private final CourseRegistrationRepository registrations;
    private final LessonRepository lessons;
    private final LessonProgressService progress;
    private final ObjectMapper json;
    private final EntityManager entityManager;
    private final LessonContentDiffService lessonDiffs;

    public CourseUpgradeService(CourseUpgradeRepository upgrades, CourseRegistrationRepository registrations, LessonRepository lessons,
                                LessonProgressService progress, ObjectMapper json, EntityManager entityManager,
                                LessonContentDiffService lessonDiffs) {
        this.upgrades = upgrades;
        this.registrations = registrations;
        this.lessons = lessons;
        this.progress = progress;
        this.json = json;
        this.entityManager = entityManager;
        this.lessonDiffs = lessonDiffs;
    }

    /** Số phiên bản mới hơn mà học viên có thể nâng lên. */
    @Transactional(readOnly = true)
    public Optional<Integer> findNewerVersionNo(Long userId, Long courseId) {
        if (userId == null || courseId == null) return Optional.empty();
        return upgrades.findCandidate(userId, courseId).filter(c -> !c.maintenance()).map(Candidate::toVersionNo);
    }

    @Transactional(readOnly = true)
    public Optional<CourseUpgradePreview> preview(long userId, long courseId) {
        return upgrades.findCandidate(userId, courseId).map(c -> {
            CourseVersionDiff diff = lessonDiffs.compareVersions(c.fromVersionId(), c.toVersionId());
            Map<Long, Long> kept = keptCompleted(diff.pairs(), completedLessons(c));
            return new CourseUpgradePreview(c.fromVersionNo(), c.toVersionNo(), c.toVersionId(), diff, kept.size(),
                    c.progress(), newProgress(c, diff.pairs(), kept), blockedReason(c));
        });
    }

    /** Khác biệt chi tiết của một bài; chỉ xem được bài thuộc hai phiên bản mà học viên đang so sánh. */
    @Transactional(readOnly = true)
    public Optional<LessonContentDiff> compareLesson(long userId, long courseId, long lessonId) {
        return upgrades.findCandidate(userId, courseId)
                .flatMap(c -> upgrades.compare(c.fromVersionId(), c.toVersionId()).pairs().stream()
                        .filter(pair -> Objects.equals(pair.newId(), lessonId) || Objects.equals(pair.oldId(), lessonId)).findFirst())
                .map(pair -> lessonDiffs.compare(pair.oldVisible() ? pair.oldId() : null, pair.newVisible() ? pair.newId() : null));
    }

    /** @param toVersionId phiên bản học viên đã xem trước; nếu Manager vừa xuất bản bản khác thì phải xem lại */
    @Transactional
    public int upgrade(long userId, long courseId, long toVersionId) {
        entityManager.flush();
        Candidate c = upgrades.lockCandidate(userId, courseId)
                .orElseThrow(() -> new IllegalArgumentException("Bạn đang học phiên bản mới nhất của khóa học."));
        if (c.toVersionId() != toVersionId) {
            throw new IllegalArgumentException("Khóa học vừa có phiên bản mới hơn. Vui lòng xem lại thay đổi trước khi nâng cấp.");
        }
        String blocked = blockedReason(c);
        if (blocked != null) throw new IllegalArgumentException(blocked);

        List<LessonPair> pairs = upgrades.compare(c.fromVersionId(), c.toVersionId()).pairs();
        Map<Long, Long> kept = keptCompleted(pairs, completedLessons(c));
        int newProgress = newProgress(c, pairs, kept);
        Map<String, Object> path = upgrades.findLatestPath(c).orElse(null);
        String oldProgress = path == null ? null : (String) path.get("progress");
        String mapped = write(mapProgress(read(oldProgress), kept));
        if (path != null) {
            Map<Long, Long> lessonIds = new HashMap<>();
            pairs.forEach(p -> { if (p.oldId() != null && p.newId() != null) lessonIds.put(p.oldId(), p.newId()); });
            upgrades.updatePath(((Number) path.get("id")).longValue(), mapped, mapPlan((String) path.get("plan"), lessonIds));
        } else if (!kept.isEmpty()) {
            upgrades.insertPath(c, mapped);
        }
        upgrades.moveQuizHistory(c);
        upgrades.moveFlashcardProgress(c);
        upgrades.movePersonalContent(c);
        upgrades.switchVersion(c, kept.size(), newProgress, oldProgress);
        // Các thay đổi trên đi thẳng vào database nên bỏ dữ liệu cũ đang giữ trong bộ nhớ.
        entityManager.clear();
        return c.toVersionNo();
    }

    private String blockedReason(Candidate c) {
        if (c.maintenance()) return "Khóa học đang bảo trì. Vui lòng nâng cấp sau.";
        if (upgrades.hasOpenAttempt(c)) return "Bạn đang làm dở một bài thi của khóa học. Hãy nộp bài trước khi nâng cấp.";
        return null;
    }

    private Set<Long> completedLessons(Candidate c) {
        CourseRegistration registration = registrations.findByUserIdAndCourseId(c.userId(), c.courseId()).orElseThrow();
        return progress.getCompletedLessonIds(c.userId(), c.courseId(),
                lessons.findByVersionIdOrderByOrderIndexAsc(c.fromVersionId()), registration);
    }

    /** Bài đã hoàn thành được giữ lại: ID ở phiên bản mới theo ID ở phiên bản cũ. */
    private static Map<Long, Long> keptCompleted(List<LessonPair> pairs, Set<Long> completed) {
        Map<Long, Long> kept = new HashMap<>();
        for (LessonPair pair : pairs) {
            if (pair.oldId() != null && pair.newId() != null && pair.sameExam() && completed.contains(pair.oldId())) {
                kept.put(pair.oldId(), pair.newId());
            }
        }
        return kept;
    }

    private static int newProgress(Candidate c, List<LessonPair> pairs, Map<Long, Long> kept) {
        if (CourseRegistration.STATUS_COMPLETED.equals(c.status())) return 100;
        long total = pairs.stream().filter(p -> p.newId() != null && p.newVisible()).count();
        long done = pairs.stream().filter(p -> p.newVisible() && p.oldId() != null && kept.containsKey(p.oldId())).count();
        return total == 0 ? 0 : (int) Math.min(99, Math.round(done * 100.0 / total));
    }

    private ObjectNode mapProgress(JsonNode old, Map<Long, Long> kept) {
        ObjectNode result = json.createObjectNode();
        result.put("version", 1);
        // Bài suy ra từ dữ liệu cũ đã được ghi thành từng bài bên dưới.
        result.put("legacyInferredCount", 0);
        ObjectNode items = result.putObject("lessons");
        String now = Instant.now().toString();
        kept.forEach((oldId, newId) -> {
            JsonNode item = old.path("lessons").path(String.valueOf(oldId));
            ObjectNode copy = items.putObject(String.valueOf(newId));
            copy.put("status", "COMPLETED");
            copy.put("startedAt", item.path("startedAt").asText(now));
            copy.put("completedAt", item.path("completedAt").asText(now));
        });
        return result;
    }

    /** Gợi ý ôn tập của AI trỏ tới bài học theo ID: đổi sang bài mới, bỏ gợi ý của bài không còn. */
    private String mapPlan(String plan, Map<Long, Long> lessonIds) {
        if (plan == null || !(read(plan) instanceof ObjectNode root)) return plan;
        if (root.hasNonNull("firstLessonId")) {
            Long id = lessonIds.get(root.get("firstLessonId").asLong());
            if (id == null) root.putNull("firstLessonId");
            else root.put("firstLessonId", id);
        }
        mapItems(root.get("recommendedLessons"), "id", lessonIds, true);
        mapItems(root.get("wrongQuestions"), "lessonId", lessonIds, false);
        return write(root);
    }

    private static void mapItems(JsonNode items, String field, Map<Long, Long> lessonIds, boolean dropMissing) {
        if (!(items instanceof ArrayNode array)) return;
        for (int i = array.size() - 1; i >= 0; i--) {
            if (!(array.get(i) instanceof ObjectNode item) || !item.hasNonNull(field)) continue;
            Long id = lessonIds.get(item.get(field).asLong());
            if (id != null) item.put(field, id);
            else if (dropMissing) array.remove(i);
            else item.putNull(field);
        }
    }

    private JsonNode read(String text) {
        try {
            JsonNode node = text == null ? json.createObjectNode() : json.readTree(text);
            // Cột jsonb có thể chứa cả đối tượng lẫn chuỗi JSON lồng trong chuỗi.
            return node.isTextual() ? json.readTree(node.asText()) : node;
        } catch (JsonProcessingException exception) {
            return json.createObjectNode();
        }
    }

    private String write(JsonNode node) {
        try {
            return json.writeValueAsString(node);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(exception);
        }
    }
}

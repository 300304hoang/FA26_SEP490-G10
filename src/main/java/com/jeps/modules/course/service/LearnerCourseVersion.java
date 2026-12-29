package com.jeps.modules.course.service;

import com.jeps.modules.course.entity.CourseRegistration;
import com.jeps.modules.course.entity.Lesson;
import com.jeps.modules.course.repository.CourseRegistrationRepository;
import com.jeps.modules.course.repository.LessonRepository;

import java.util.List;

/**
 * Chọn đúng phiên bản khóa học cho từng học viên: người đã đăng ký học phiên bản mình mua,
 * người chưa đăng ký chỉ thấy phiên bản đang bán.
 */
public final class LearnerCourseVersion {

    private LearnerCourseVersion() {}

    /** Phiên bản học viên đã mua; null nếu chưa có quyền học (khi đó dùng phiên bản đang bán). */
    public static Long purchasedVersionId(CourseRegistration registration) {
        if (registration == null || registration.getStatus() == null) return null;
        String status = registration.getStatus().trim();
        boolean eligible = CourseRegistration.STATUS_ACTIVE.equalsIgnoreCase(status)
                || CourseRegistration.STATUS_COMPLETED.equalsIgnoreCase(status);
        return eligible ? registration.getVersionId() : null;
    }

    public static List<Lesson> lessons(LessonRepository repository, Long courseId, CourseRegistration registration) {
        Long versionId = purchasedVersionId(registration);
        return versionId == null
                ? repository.findByCourseIdOrderByOrderIndexAsc(courseId)
                : repository.findByVersionIdOrderByOrderIndexAsc(versionId);
    }

    public static List<Lesson> lessons(LessonRepository repository, CourseRegistrationRepository registrations,
                                       Long userId, Long courseId) {
        return lessons(repository, courseId, registration(registrations, userId, courseId));
    }

    public static CourseRegistration registration(CourseRegistrationRepository registrations, Long userId, Long courseId) {
        if (registrations == null || userId == null || courseId == null) return null;
        var found = registrations.findByUserIdAndCourseId(userId, courseId);
        return found == null ? null : found.orElse(null);
    }

    /** Bài học không thuộc phiên bản mà người này được xem. */
    public static boolean isForeign(LessonRepository repository, Lesson lesson, CourseRegistration registration) {
        if (lesson == null || lesson.getVersionId() == null) return false;
        Long versionId = purchasedVersionId(registration);
        return versionId != null
                ? !versionId.equals(lesson.getVersionId())
                : repository.isOutsideLiveVersion(lesson.getId());
    }
}

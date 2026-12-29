package com.jeps.modules.course.service;

import com.jeps.modules.course.dto.CourseRegistrationRequest;
import com.jeps.modules.course.entity.CourseRegistration;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface CourseRegistrationService {
    CourseRegistration registerCourse(Long userId, CourseRegistrationRequest request);
    CourseRegistration createPendingRegistration(Long userId, CourseRegistrationRequest request);
    CourseRegistration getRegistrationById(Long userId, Long registrationId);
    CourseRegistration getPendingRegistrationForUpdate(Long userId, Long registrationId);
    CourseRegistration completePaidRegistration(
            Long userId, Long courseId, Long registrationId, BigDecimal paidAmount, String paymentMethod);
    Optional<CourseRegistration> ensureFreeRegistrationForAccess(Long userId, Long courseId);
    /** Đưa đăng ký chờ thanh toán về phiên bản đang bán và trả về phiên bản đó. */
    default Long syncPendingVersion(Long registrationId) { return null; }
    /** Gán phiên bản của giao dịch đã trả tiền cho đăng ký sắp được kích hoạt. */
    default void usePaidVersion(Long registrationId, Long versionId) {}
    boolean isUserEnrolled(Long userId, Long courseId);
    List<CourseRegistration> getUserRegistrations(Long userId);
    CourseRegistration getRegistration(Long userId, Long courseId);
}

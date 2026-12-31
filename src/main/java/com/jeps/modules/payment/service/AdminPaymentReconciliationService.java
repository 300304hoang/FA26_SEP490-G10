package com.jeps.modules.payment.service;

import com.jeps.modules.admin.entity.AdminSystemLog;
import com.jeps.modules.admin.repository.AdminSystemLogRepository;
import com.jeps.modules.coin.service.CoinService;
import com.jeps.modules.course.entity.CourseRegistration;
import com.jeps.modules.course.repository.CourseRegistrationRepository;
import com.jeps.modules.course.service.CourseRegistrationService;
import com.jeps.modules.notification.service.NotificationService;
import com.jeps.modules.payment.dto.ReconciliationRow;
import com.jeps.modules.payment.entity.Payment;
import com.jeps.modules.payment.repository.PaymentRepository;
import com.jeps.modules.payment.repository.PaymentTransactionRepository;
import com.jeps.modules.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class AdminPaymentReconciliationService {
    private final UserRepository users;
    private final PaymentRepository payments;
    private final PaymentTransactionRepository transactions;
    private final CourseRegistrationRepository registrations;
    private final CourseRegistrationService courses;
    private final CoinService coins;
    private final AdminSystemLogRepository logs;
    private final NotificationService notifications;

    @Transactional(readOnly = true)
    public Page<ReconciliationRow> list(int page) {
        var result = payments.reconciliationPage(PageRequest.of(Math.max(0, page), 15));
        if (result.isEmpty() && result.getTotalPages() > 0) {
            return payments.reconciliationPage(PageRequest.of(result.getTotalPages() - 1, 15));
        }
        return result;
    }

    @Transactional
    public BigDecimal decide(Long adminId, Long id, boolean confirm, String reason) {
        if (adminId == null) throw new IllegalArgumentException("Không xác định được quản trị viên.");
        Long userId = payments.findUserIdForPayment(id)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đơn thanh toán."));
        users.findByIdForUpdate(userId).orElseThrow();
        Payment payment = payments.lockPayment(id, userId).orElseThrow();
        if (!"RECONCILIATION_REQUIRED".equals(payment.getStatus())) {
            throw new IllegalStateException("Giao dịch đã được xử lý");
        }
        String note = reason == null ? "" : reason.strip();
        if (!confirm && note.isEmpty()) throw new IllegalArgumentException("Vui lòng nhập lý do từ chối.");
        BigDecimal received = transactions.totalReceived(id);
        if (confirm) {
            if (received.compareTo(payment.getAmount()) < 0) {
                throw new IllegalStateException("Chưa nhận đủ số tiền cần trả.");
            }
            confirm(payment, userId);
        } else {
            transactions.markRejectedTransfers(id);
            coins.releasePaymentReservation(id);
            payment.setStatus("CANCELLED");
        }

        BigDecimal refund = confirm ? received.subtract(payment.getAmount()) : received;
        var log = new AdminSystemLog();
        log.setUserId(adminId);
        log.setTimestamp(Instant.now());
        log.setLogType("ADMIN");
        log.setActionPerformed(confirm ? "PAYMENT_CONFIRMED" : "PAYMENT_REJECTED");
        log.setDetails("Đơn " + payment.getOrderCode() + " (#" + id + "), cần hoàn " + refund.toPlainString()
                + " VND. " + (note.isEmpty() ? "Đã nhận đủ tiền." : note));
        logs.save(log);
        notifications.createUserNotification(userId, confirm ? "Thanh toán thành công" : "Thanh toán bị từ chối",
                "Đơn " + payment.getOrderCode() + (confirm ? " đã được xác nhận. Bạn có thể vào học." : ". " + note),
                "PAYMENT", "bi-credit-card", confirm ? "text-success" : "text-warning", "/payment/" + id);
        return refund;
    }

    private void confirm(Payment payment, Long userId) {
        Long courseId = payment.getCourse().getId();
        var registration = registrations.findForUpdateByUserIdAndCourseId(userId, courseId)
                .filter(r -> CourseRegistration.STATUS_PENDING_PAYMENT.equals(r.getStatus()))
                .orElseThrow(() -> new IllegalStateException("Đăng ký không còn chờ thanh toán."));
        if (payments.existsByUser_IdAndCourse_IdAndStatus(userId, courseId, "PAID")) {
            throw new IllegalStateException("Khóa học đã được thanh toán bằng đơn khác.");
        }
        var others = payments.findByUser_IdAndCourse_IdAndStatusInOrderByCreatedAtDesc(
                userId, courseId, List.of("PENDING", "EXPIRED"));
        var ids = new java.util.ArrayList<Long>();
        ids.add(payment.getId());
        others.forEach(other -> ids.add(other.getId()));
        coins.lockPaymentReservations(ids);
        for (var other : others) {
            other.setStatus("SUPERSEDED");
            coins.releasePaymentReservation(other.getId());
        }
        coins.commitReconciledPayment(payment.getId());
        courses.completePaidRegistration(userId, courseId, registration.getId(),
                payment.getAmount(), payment.getPaymentMethod());
        payment.setStatus("PAID");
        payment.setPaidAt(LocalDateTime.now());
    }
}

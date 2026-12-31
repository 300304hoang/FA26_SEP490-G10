package com.jeps.modules.payment.repository;

import com.jeps.modules.payment.dto.ReconciliationRow;
import com.jeps.modules.payment.entity.Payment;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;
import java.time.LocalDateTime;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, Long> {

    Optional<Payment> findByOrderCode(String orderCode);

    Optional<Payment> findByTransferContent(String transferContent);

    boolean existsByOrderCode(String orderCode);

    boolean existsByTransferContent(String transferContent);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<Payment> findByUser_IdAndCourse_IdAndStatusOrderByCreatedAtDesc(
            Long userId, Long courseId, String status);

    Optional<Payment> findFirstByUser_IdAndCourse_IdAndStatusOrderByCreatedAtDesc(
            Long userId, Long courseId, String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<Payment> findByUser_IdAndCourse_IdAndStatusInOrderByCreatedAtDesc(
            Long userId, Long courseId, List<String> statuses);

    boolean existsByUser_IdAndCourse_IdAndStatus(Long userId, Long courseId, String status);

    @Query("SELECT p.user.id FROM Payment p WHERE p.transferContent = :transferContent")
    Optional<Long> findUserIdByTransferContent(@Param("transferContent") String transferContent);

    @Query("SELECT p.user.id FROM Payment p WHERE p.orderCode = :orderCode")
    Optional<Long> findUserIdByOrderCode(@Param("orderCode") String orderCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.transferContent = :transferContent")
    Optional<Payment> findByTransferContentForUpdate(@Param("transferContent") String transferContent);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.orderCode = :orderCode")
    Optional<Payment> findByOrderCodeForUpdate(@Param("orderCode") String orderCode);

    @Query("SELECT p FROM Payment p JOIN FETCH p.user u JOIN FETCH p.course c WHERE p.id = :paymentId")
    Optional<Payment> findByIdWithUserAndCourse(@Param("paymentId") Long paymentId);

    @Query("SELECT p FROM Payment p JOIN FETCH p.user u JOIN FETCH p.course c WHERE p.id = :paymentId AND u.id = :userId")
    Optional<Payment> findByIdAndUserIdWithCourse(@Param("paymentId") Long paymentId, @Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p JOIN FETCH p.user u JOIN FETCH p.course c WHERE p.id = :paymentId AND u.id = :userId")
    Optional<Payment> findByIdAndUserIdWithCourseForUpdate(
            @Param("paymentId") Long paymentId, @Param("userId") Long userId);

    @Query("""
            SELECT COALESCE(SUM(p.coinAmountUsed), 0) FROM Payment p
            WHERE p.user.id = :userId AND p.course.id = :courseId
              AND p.status = 'PENDING' AND p.coinReservationStatus = 'RESERVED'
            """)
    long heldCoins(@Param("userId") Long userId, @Param("courseId") Long courseId);

    @Query("SELECT p.user.id FROM Payment p WHERE p.id = :id")
    Optional<Long> findUserIdForPayment(@Param("id") Long id);

    @Query(value = """
            SELECT new com.jeps.modules.payment.dto.ReconciliationRow(
                p.id, p.orderCode, coalesce(u.fullName, u.username, u.email), c.title,
                p.amount, coalesce(sum(t.amountIn - coalesce(t.amountOut, 0BD)), 0BD), p.coinAmountUsed, p.coinReservationStatus,
                max(t.transactionDate))
            FROM Payment p JOIN p.user u JOIN p.course c LEFT JOIN PaymentTransaction t ON t.payment = p
            WHERE p.status = 'RECONCILIATION_REQUIRED'
            GROUP BY p.id, p.orderCode, u.fullName, u.username, u.email, c.title,
                     p.amount, p.coinAmountUsed, p.coinReservationStatus
            ORDER BY max(t.transactionDate) DESC, p.id DESC
            """, countQuery = "SELECT count(p) FROM Payment p WHERE p.status = 'RECONCILIATION_REQUIRED'")
    Page<ReconciliationRow> reconciliationPage(Pageable pageable);

    interface DuePayment {
        Long getId();
        Long getUserId();
    }

    @Query("""
            SELECT p.id AS id, p.user.id AS userId FROM Payment p
            WHERE p.status = 'PENDING' AND (p.expiresAt IS NULL OR p.expiresAt <= :cutoff)
            ORDER BY p.id
            """)
    List<DuePayment> findDuePayments(@Param("cutoff") LocalDateTime cutoff);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.id = :id AND p.user.id = :userId")
    Optional<Payment> lockPayment(@Param("id") Long id, @Param("userId") Long userId);
}

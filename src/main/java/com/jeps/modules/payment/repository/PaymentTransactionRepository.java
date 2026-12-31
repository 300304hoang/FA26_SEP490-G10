package com.jeps.modules.payment.repository;

import com.jeps.modules.payment.entity.PaymentTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

@Repository
public interface PaymentTransactionRepository extends JpaRepository<PaymentTransaction, Long> {

    boolean existsByGatewayTransactionId(String gatewayTransactionId);

    Optional<PaymentTransaction> findByGatewayTransactionId(String gatewayTransactionId);

    @Query("""
            SELECT t FROM PaymentTransaction t
            WHERE t.payment.id = :paymentId AND t.amountIn = :amount
            ORDER BY t.createdAt ASC
            """)
    List<PaymentTransaction> findByPaidAmount(
            @Param("paymentId") Long paymentId, @Param("amount") BigDecimal amount);

    Optional<PaymentTransaction> findFirstByPayment_IdOrderByCreatedAtAsc(Long paymentId);

    Optional<PaymentTransaction> findFirstByPayment_IdOrderByCreatedAtDesc(Long paymentId);

    @Query("SELECT coalesce(sum(t.amountIn - coalesce(t.amountOut, 0BD)), 0BD) FROM PaymentTransaction t WHERE t.payment.id = :id")
    BigDecimal totalReceived(@Param("id") Long id);

    @Modifying
    @Query("UPDATE PaymentTransaction t SET t.amountOut = t.amountIn WHERE t.payment.id = :id")
    void markRejectedTransfers(@Param("id") Long id);

    long countByPayment_Id(Long paymentId);
}

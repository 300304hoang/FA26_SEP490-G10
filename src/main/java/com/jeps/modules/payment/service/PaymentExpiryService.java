package com.jeps.modules.payment.service;

import com.jeps.modules.payment.repository.PaymentRepository;
import com.jeps.modules.coin.service.CoinService;
import com.jeps.modules.user.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentExpiryService {

    private final PaymentRepository paymentRepository;
    private final CoinService coinService;
    private final UserRepository users;
    private final PlatformTransactionManager transactions;

    @Scheduled(fixedDelayString = "${payment.expiry-sweep-interval-ms:30000}")
    public void expirePendingPayments() {
        expirePendingPaymentsBefore(LocalDateTime.now());
    }

    public int expirePendingPaymentsBefore(LocalDateTime cutoff) {
        var transaction = new TransactionTemplate(transactions);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        int count = 0;
        for (var due : paymentRepository.findDuePayments(cutoff)) {
            try {
                boolean expired = transaction.execute(status -> {
                    users.findByIdForUpdate(due.getUserId()).orElseThrow();
                    var payment = paymentRepository.lockPayment(due.getId(), due.getUserId()).orElseThrow();
                    if (!"PENDING".equals(payment.getStatus())
                            || (payment.getExpiresAt() != null && payment.getExpiresAt().isAfter(cutoff))) {
                        return false;
                    }
                    payment.setStatus("EXPIRED");
                    coinService.expirePaymentReservation(payment.getId());
                    return true;
                });
                if (expired) count++;
            } catch (RuntimeException ex) {
                log.error("Could not expire payment {}", due.getId(), ex);
            }
        }
        return count;
    }
}

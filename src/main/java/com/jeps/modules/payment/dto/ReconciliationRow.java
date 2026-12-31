package com.jeps.modules.payment.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record ReconciliationRow(Long id, String orderCode, String learner, String course,
                                BigDecimal amount, BigDecimal received, Long coins, String coinStatus,
                                LocalDateTime lastTransfer) {
    public BigDecimal difference() {
        return received.subtract(amount);
    }

    public String coinLabel() {
        return switch (coinStatus) {
            case "RESERVED" -> "Đang giữ";
            case "RELEASED", "EXPIRED" -> "Đã trả";
            case "COMMITTED" -> "Đã trừ";
            default -> "Không dùng";
        };
    }
}

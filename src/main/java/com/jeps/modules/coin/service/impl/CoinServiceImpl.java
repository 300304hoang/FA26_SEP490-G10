package com.jeps.modules.coin.service.impl;

import com.jeps.modules.coin.dto.CoinConfigDto;
import com.jeps.modules.coin.dto.CoinRewardRuleDto;
import com.jeps.modules.coin.dto.CoinTransactionDto;
import com.jeps.modules.coin.dto.CoinWalletDto;
import com.jeps.modules.coin.entity.CoinRedemption;
import com.jeps.modules.coin.entity.CoinReservation;
import com.jeps.modules.coin.entity.CoinRewardEvent;
import com.jeps.modules.coin.entity.CoinRewardRule;
import com.jeps.modules.coin.entity.CoinSystemConfig;
import com.jeps.modules.coin.entity.CoinTransaction;
import com.jeps.modules.coin.entity.CoinWallet;
import com.jeps.modules.coin.exception.CoinException;
import com.jeps.modules.coin.service.CoinRecordStore;
import com.jeps.modules.coin.service.CoinService;
import com.jeps.modules.notification.service.NotificationService;
import com.jeps.modules.payment.entity.Payment;
import com.jeps.modules.payment.repository.PaymentRepository;
import com.jeps.modules.user.entity.User;
import com.jeps.modules.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class CoinServiceImpl implements CoinService {
    private static final long CONFIG_ID = 1L;
    private static final RoundingMode VND_ROUNDING = RoundingMode.HALF_UP;
    private static final ZoneId DISPLAY_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final CoinRecordStore coinRecords;
    private final UserRepository userRepository;
    private final PaymentRepository paymentRepository;
    private final NotificationService notificationService;

    @Override
    @Transactional
    public CoinWalletDto getWallet(Long userId) {
        return toWalletDto(getOrCreateWallet(userId));
    }

    @Override
    @Transactional(readOnly = true)
    public CoinConfigDto getConfig() {
        CoinSystemConfig config = loadConfig();
        return CoinConfigDto.builder()
                .configId(config.getConfigId())
                .coinToVndRate(config.getCoinToVndRate())
                .maxDiscountPercent(config.getMaxDiscountPercent())
                .learningRewardBudgetPercent(config.getLearningRewardBudgetPercent())
                .battleRewardBudgetPercent(config.getBattleRewardBudgetPercent())
                .isEnabled(config.getIsEnabled())
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public List<CoinRewardRuleDto> getActiveRewardRules() {
        return coinRecords.findAll("REWARD_RULE", CoinRewardRule.class).stream()
                .filter(rule -> Boolean.TRUE.equals(rule.getIsActive()))
                .filter(rule -> !"FLASHCARD".equalsIgnoreCase(rule.getActivityType()))
                .sorted(Comparator.comparing(CoinRewardRule::getRuleId))
                .map(rule -> CoinRewardRuleDto.builder()
                        .ruleId(rule.getRuleId())
                        .ruleCode(rule.getRuleCode())
                        .activityType(rule.getActivityType())
                        .displayName(rule.getDisplayName())
                        .rewardAmount(rule.getRewardAmount())
                        .minimumScore(rule.getMinimumScore())
                        .firstCompletionOnly(rule.getFirstCompletionOnly())
                        .dailyLimit(rule.getDailyLimit())
                        .isActive(rule.getIsActive())
                        .description(rule.getDescription())
                        .build())
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Page<CoinTransactionDto> getTransactions(Long userId, Pageable pageable) {
        List<CoinTransactionDto> transactions = coinRecords
                .findAllByUser("TRANSACTION", userId, CoinTransaction.class).stream()
                .sorted(Comparator.comparing(
                        CoinTransaction::getCreatedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .map(transaction -> CoinTransactionDto.builder()
                        .transactionId(transaction.getTransactionId())
                        .transactionType(transaction.getTransactionType())
                        .availableDelta(transaction.getAvailableDelta())
                        .reservedDelta(transaction.getReservedDelta())
                        .availableBalanceAfter(transaction.getAvailableBalanceAfter())
                        .reservedBalanceAfter(transaction.getReservedBalanceAfter())
                        .referenceType(transaction.getReferenceType())
                        .referenceId(transaction.getReferenceId())
                        .description(transactionDescription(transaction))
                        .createdAt(transaction.getCreatedAt() == null
                                ? null
                                : transaction.getCreatedAt().atZoneSameInstant(DISPLAY_ZONE).toOffsetDateTime())
                        .build())
                .toList();
        int start = (int) Math.min(pageable.getOffset(), transactions.size());
        int end = Math.min(start + pageable.getPageSize(), transactions.size());
        return new PageImpl<>(transactions.subList(start, end), pageable, transactions.size());
    }

    @Override
    @Transactional(readOnly = true)
    public CheckoutPreview previewCheckout(Long userId, Long courseId, BigDecimal amount, Long requested) {
        var config = loadConfig();
        long held = paymentRepository.heldCoins(userId, courseId);
        long available = held + coinRecords.findAllByUser("WALLET", userId, CoinWallet.class).stream()
                .mapToLong(CoinWallet::getAvailableBalance).findFirst().orElse(0L);
        var maximum = calculate(amount, Long.MAX_VALUE, config, available);
        return new CheckoutPreview(calculate(amount, requested, config, available), available, held,
                maximum.coinAmountUsed(), config.getMaxDiscountPercent());
    }

    @Override
    @Transactional
    public CheckoutCoinCalculation calculateCheckout(
            Long userId, BigDecimal originalAmount, Long requestedCoinAmount) {
        if (originalAmount == null || originalAmount.signum() < 0) {
            throw new CoinException("Số tiền khóa học không hợp lệ.");
        }
        CoinSystemConfig config = loadConfig();
        long available = Boolean.TRUE.equals(config.getIsEnabled()) ? getOrCreateWallet(userId).getAvailableBalance() : 0;
        return calculate(originalAmount, requestedCoinAmount, config, available);
    }

    private CheckoutCoinCalculation calculate(BigDecimal originalAmount, Long requestedCoinAmount,
                                               CoinSystemConfig config, long available) {
        if (!Boolean.TRUE.equals(config.getIsEnabled())) {
            return new CheckoutCoinCalculation(normalizeVnd(originalAmount), BigDecimal.ZERO,
                    normalizeVnd(originalAmount), 0L, config.getCoinToVndRate());
        }

        BigDecimal rate = config.getCoinToVndRate();
        if (rate == null || rate.signum() <= 0) {
            throw new CoinException("Tỷ giá Coin không hợp lệ.");
        }

        BigDecimal maxDiscount = normalizeVnd(originalAmount)
                .multiply(config.getMaxDiscountPercent())
                .divide(BigDecimal.valueOf(100), 2, VND_ROUNDING);
        long maxCoinByDiscount = maxDiscount.divide(rate, 0, RoundingMode.DOWN).longValue();
        long requested = requestedCoinAmount == null ? 0L : Math.max(0L, requestedCoinAmount);
        long coinUsed = Math.min(requested, Math.min(maxCoinByDiscount, available));

        BigDecimal discount = normalizeVnd(BigDecimal.valueOf(coinUsed).multiply(rate));
        if (discount.compareTo(maxDiscount) > 0) {
            coinUsed = maxDiscount.divide(rate, 0, RoundingMode.DOWN).longValue();
            discount = normalizeVnd(BigDecimal.valueOf(coinUsed).multiply(rate));
        }
        BigDecimal finalAmount = normalizeVnd(originalAmount.subtract(discount));
        if (finalAmount.signum() < 0) {
            finalAmount = BigDecimal.ZERO;
        }
        return new CheckoutCoinCalculation(normalizeVnd(originalAmount), discount, finalAmount,
                coinUsed, rate);
    }

    @Override
    @Transactional
    public CoinReservationResult reserveForPayment(
            Long userId, Long paymentId, CheckoutCoinCalculation calculation, OffsetDateTime expiresAt) {
        if (calculation == null || calculation.coinAmountUsed() == null
                || calculation.coinAmountUsed() == 0L) {
            return new CoinReservationResult(null, 0L);
        }
        if (paymentId == null || userId == null) {
            throw new CoinException("Thông tin reservation không hợp lệ.");
        }

        Optional<CoinReservation> existing = coinRecords.findByPaymentForUpdate(
                "RESERVATION", paymentId, CoinReservation.class);
        if (existing.isPresent()) {
            return reuseReservation(existing.get(), userId);
        }

        CoinWallet wallet = coinRecords.findByUserForUpdate("WALLET", userId, CoinWallet.class)
                .orElseThrow(() -> new CoinException(HttpStatus.NOT_FOUND, "Không tìm thấy ví Coin."));
        existing = coinRecords.findByPaymentForUpdate("RESERVATION", paymentId, CoinReservation.class);
        if (existing.isPresent()) {
            return reuseReservation(existing.get(), userId);
        }

        long coinAmount = calculation.coinAmountUsed();
        if (coinAmount < 0 || coinAmount > wallet.getAvailableBalance()) {
            throw new CoinException("Số Coin khả dụng không đủ.");
        }

        wallet.setAvailableBalance(wallet.getAvailableBalance() - coinAmount);
        wallet.setReservedBalance(wallet.getReservedBalance() + coinAmount);
        wallet.setUpdatedAt(now());
        coinRecords.saveAndFlush("WALLET", wallet.getWalletId(), userId, null, wallet);

        appendTransaction(wallet, userId, "RESERVE", -coinAmount, coinAmount,
                "PAYMENT", String.valueOf(paymentId), "reserve-payment-" + paymentId);

        CoinReservation reservation = CoinReservation.builder()
                .reservationId(coinRecords.nextBusinessId("RESERVATION"))
                .paymentId(paymentId)
                .userId(userId)
                .coinAmount(coinAmount)
                .coinToVndRate(calculation.coinToVndRate())
                .discountAmount(calculation.discountAmount())
                .status("RESERVED")
                .expiresAt(expiresAt)
                .createdAt(now())
                .updatedAt(now())
                .build();
        CoinReservation saved = coinRecords.saveAndFlush(
                "RESERVATION", reservation.getReservationId(), userId, paymentId, reservation);
        log.debug("Reserved {} Coin for payment {}", coinAmount, paymentId);
        return new CoinReservationResult(saved.getReservationId(), coinAmount);
    }

    @Override
    @Transactional
    public void lockPaymentReservations(List<Long> paymentIds) {
        if (paymentIds.size() > 1) {
            paymentIds.stream().distinct().sorted().forEach(id ->
                    coinRecords.findByPaymentForUpdate("RESERVATION", id, CoinReservation.class));
        }
    }

    @Override
    @Transactional
    public void commitPaymentReservation(Long paymentId) {
        commit(paymentId, false);
    }

    @Override
    @Transactional
    public void commitReconciledPayment(Long paymentId) {
        commit(paymentId, true);
    }

    private void commit(Long paymentId, boolean reconciling) {
        CoinReservation reservation = coinRecords.findByPaymentForUpdate(
                "RESERVATION", paymentId, CoinReservation.class).orElse(null);
        Optional<Payment> paymentOpt = paymentRepository.findById(paymentId);
        if (reservation == null) {
            Payment payment = paymentOpt.orElse(null);
            if (payment != null && payment.getCoinAmountUsed() != null
                    && payment.getCoinAmountUsed() > 0) {
                throw new CoinException(HttpStatus.CONFLICT,
                        "Không tìm thấy khoản Coin đã giữ cho đơn thanh toán.");
            }
            return;
        }
        if (reconciling && (paymentOpt.isEmpty()
                || !paymentOpt.get().getUser().getId().equals(reservation.getUserId())
                || !paymentOpt.get().getCoinAmountUsed().equals(reservation.getCoinAmount()))) {
            throw new CoinException("Thông tin Coin không khớp với đơn thanh toán.");
        }
        if ("COMMITTED".equalsIgnoreCase(reservation.getStatus())) {
            return;
        }
        boolean returned = reconciling && ("RELEASED".equals(reservation.getStatus())
                || "EXPIRED".equals(reservation.getStatus()));
        if (!returned && !"RESERVED".equalsIgnoreCase(reservation.getStatus())) {
            throw new CoinException("Khoản Coin không còn ở trạng thái đang giữ.");
        }

        CoinWallet wallet = coinRecords.findByUserForUpdate(
                        "WALLET", reservation.getUserId(), CoinWallet.class)
                .orElseThrow(() -> new CoinException(HttpStatus.NOT_FOUND, "Không tìm thấy ví Coin."));
        long coinAmount = reservation.getCoinAmount();
        if (returned) {
            if (coinAmount > wallet.getAvailableBalance()) {
                throw new CoinException("Ví học viên còn thiếu " + (coinAmount - wallet.getAvailableBalance()) + " Coin.");
            }
            wallet.setAvailableBalance(wallet.getAvailableBalance() - coinAmount);
        } else {
            if (coinAmount > wallet.getReservedBalance()) {
                throw new CoinException("Số Coin đang giữ không đủ để thanh toán.");
            }
            wallet.setReservedBalance(wallet.getReservedBalance() - coinAmount);
        }
        wallet.setLifetimeSpent(wallet.getLifetimeSpent() + coinAmount);
        wallet.setUpdatedAt(now());
        coinRecords.saveAndFlush("WALLET", wallet.getWalletId(), reservation.getUserId(), null, wallet);

        appendTransaction(wallet, reservation.getUserId(), "SPEND",
                returned ? -coinAmount : 0L, returned ? 0L : -coinAmount,
                "PAYMENT", String.valueOf(paymentId), "spend-payment-" + paymentId);

        reservation.setStatus("COMMITTED");
        reservation.setCommittedAt(now());
        reservation.setUpdatedAt(now());
        coinRecords.save("RESERVATION", reservation.getReservationId(),
                reservation.getUserId(), paymentId, reservation);

        if (paymentOpt.isPresent()) {
            Payment payment = paymentOpt.get();
            if (coinRecords.findAllByPayment("REDEMPTION", paymentId, CoinRedemption.class).isEmpty()) {
                BigDecimal original = payment.getOriginalAmount() != null
                        ? payment.getOriginalAmount() : payment.getAmount();
                BigDecimal discount = payment.getDiscountAmount() != null
                        ? payment.getDiscountAmount() : BigDecimal.ZERO;
                CoinRedemption redemption = CoinRedemption.builder()
                        .redemptionId(coinRecords.nextBusinessId("REDEMPTION"))
                        .paymentId(paymentId)
                        .reservationId(reservation.getReservationId())
                        .userId(reservation.getUserId())
                        .originalAmount(original)
                        .coinAmountUsed(coinAmount)
                        .coinToVndRate(reservation.getCoinToVndRate())
                        .discountAmount(discount)
                        .finalAmount(payment.getAmount())
                        .createdAt(now())
                        .build();
                coinRecords.save("REDEMPTION", redemption.getRedemptionId(),
                        reservation.getUserId(), paymentId, redemption);
            }
            payment.setCoinAmountUsed(coinAmount);
            payment.setCoinReservationStatus("COMMITTED");
            paymentRepository.save(payment);
        }
    }

    @Override
    @Transactional
    public void releasePaymentReservation(Long paymentId) {
        release(paymentId, "RELEASED");
    }

    @Override
    @Transactional
    public void expirePaymentReservation(Long paymentId) {
        release(paymentId, "EXPIRED");
    }

    @Override
    @Transactional
    public boolean processVerifiedReward(
            Long userId, String ruleCode, String sourceType, String sourceId, BigDecimal score) {
        if (userId == null || ruleCode == null || ruleCode.isBlank()
                || sourceType == null || sourceType.isBlank()
                || sourceId == null || sourceId.isBlank()) {
            throw new CoinException("Thông tin sự kiện thưởng không hợp lệ.");
        }

        CoinRewardRule rule = coinRecords.findAll("REWARD_RULE", CoinRewardRule.class).stream()
                .filter(item -> Boolean.TRUE.equals(item.getIsActive()))
                .filter(item -> ruleCode.equalsIgnoreCase(item.getRuleCode()))
                .findFirst()
                .orElse(null);
        if (rule == null) {
            return false;
        }

        CoinWallet wallet = getOrCreateWallet(userId);
        List<CoinRewardEvent> events = rewardEventsForUser(userId);
        if (events.stream().anyMatch(event -> sourceType.equals(event.getSourceType())
                && sourceId.equals(event.getSourceId()))) {
            return false;
        }

        if (rule.getMinimumScore() != null
                && (score == null || score.compareTo(rule.getMinimumScore()) < 0)) {
            CoinRewardEvent rejected = newRewardEvent(
                    userId, rule, sourceType, sourceId, "REJECTED", null);
            coinRecords.save("REWARD_EVENT", rejected.getRewardEventId(), userId, null, rejected);
            return false;
        }

        if (Boolean.TRUE.equals(rule.getFirstCompletionOnly())
                && events.stream().anyMatch(event -> rule.getRuleId().equals(event.getRuleId())
                && "GRANTED".equalsIgnoreCase(event.getEventStatus()))) {
            return false;
        }

        if (rule.getDailyLimit() != null) {
            OffsetDateTime startOfDay = now().withHour(0).withMinute(0).withSecond(0).withNano(0);
            long todayCount = events.stream()
                    .filter(event -> rule.getRuleId().equals(event.getRuleId()))
                    .filter(event -> "GRANTED".equalsIgnoreCase(event.getEventStatus()))
                    .filter(event -> event.getOccurredAt() != null
                            && !event.getOccurredAt().isBefore(startOfDay))
                    .count();
            if (todayCount >= rule.getDailyLimit()) {
                return false;
            }
        }

        long rewardAmount = rule.getRewardAmount();
        String rewardReason = rewardReason(rule, sourceType);
        wallet.setAvailableBalance(wallet.getAvailableBalance() + rewardAmount);
        wallet.setLifetimeEarned(wallet.getLifetimeEarned() + rewardAmount);
        wallet.setUpdatedAt(now());
        coinRecords.saveAndFlush("WALLET", wallet.getWalletId(), userId, null, wallet);

        String idempotencyKey = "reward-" + userId + "-" + sourceType + "-" + sourceId;
        CoinTransaction transaction = appendTransaction(
                wallet, userId, "REWARD", rewardAmount, 0L,
                sourceType, sourceId, idempotencyKey, rewardReason);
        CoinRewardEvent event = newRewardEvent(
                userId, rule, sourceType, sourceId, "GRANTED", transaction.getTransactionId());
        coinRecords.saveAndFlush("REWARD_EVENT", event.getRewardEventId(), userId, null, event);
        notificationService.createUserNotification(
                userId,
                "Đã cộng " + rewardAmount + " JEPS Coin vào ví",
                "Phần thưởng được cộng do: " + rewardReason + ".",
                "COIN",
                "bi-coin",
                "text-warning",
                "/coins");
        return true;
    }

    @Override
    @Transactional
    public boolean processVerifiedRewardByActivity(
            Long userId, String activityType, String sourceType, String sourceId, BigDecimal score) {
        if (userId == null || activityType == null || sourceType == null || sourceId == null) {
            return false;
        }
        List<CoinRewardRule> activeRules = coinRecords.findAll("REWARD_RULE", CoinRewardRule.class).stream()
                .filter(rule -> Boolean.TRUE.equals(rule.getIsActive()))
                .filter(rule -> activityType.equalsIgnoreCase(rule.getActivityType()))
                .sorted(Comparator.comparing(CoinRewardRule::getRuleId))
                .toList();
        Optional<CoinRewardRule> rule = activeRules.stream()
                .filter(item -> (activityType.trim() + "_" + sourceType.trim())
                        .equalsIgnoreCase(item.getRuleCode()))
                .findFirst();
        if (rule.isEmpty() && activeRules.size() == 1) {
            CoinRewardRule onlyRule = activeRules.get(0);
            String activityCodePrefix = activityType.trim() + "_";
            String onlyRuleCode = onlyRule.getRuleCode();
            boolean scopedToActivity = onlyRuleCode != null
                    && onlyRuleCode.regionMatches(
                    true, 0, activityCodePrefix, 0, activityCodePrefix.length());
            if (!scopedToActivity) {
                rule = Optional.of(onlyRule);
            }
        }
        return rule.isPresent()
                && processVerifiedReward(userId, rule.get().getRuleCode(), sourceType, sourceId, score);
    }

    private CoinRewardEvent newRewardEvent(
            Long userId, CoinRewardRule rule, String sourceType, String sourceId,
            String status, Long transactionId) {
        return CoinRewardEvent.builder()
                .rewardEventId(coinRecords.nextBusinessId("REWARD_EVENT"))
                .userId(userId)
                .ruleId(rule.getRuleId())
                .activityType(rule.getActivityType())
                .sourceType(sourceType)
                .sourceId(sourceId)
                .rewardAmount(rule.getRewardAmount())
                .transactionId(transactionId)
                .eventStatus(status)
                .metadata(Map.of())
                .occurredAt(now())
                .createdAt(now())
                .build();
    }

    private void release(Long paymentId, String targetStatus) {
        CoinReservation reservation = coinRecords.findByPaymentForUpdate(
                "RESERVATION", paymentId, CoinReservation.class).orElse(null);
        if (reservation == null) {
            return;
        }
        if ("RELEASED".equalsIgnoreCase(reservation.getStatus())
                || "EXPIRED".equalsIgnoreCase(reservation.getStatus())
                || "COMMITTED".equalsIgnoreCase(reservation.getStatus())) {
            return;
        }

        CoinWallet wallet = coinRecords.findByUserForUpdate(
                        "WALLET", reservation.getUserId(), CoinWallet.class)
                .orElseThrow(() -> new CoinException(HttpStatus.NOT_FOUND, "Không tìm thấy ví Coin."));
        long coinAmount = reservation.getCoinAmount();
        if (coinAmount > wallet.getReservedBalance()) {
            throw new CoinException("Số Coin đang giữ không đủ để hoàn lại.");
        }

        wallet.setReservedBalance(wallet.getReservedBalance() - coinAmount);
        wallet.setAvailableBalance(wallet.getAvailableBalance() + coinAmount);
        wallet.setUpdatedAt(now());
        coinRecords.saveAndFlush("WALLET", wallet.getWalletId(), reservation.getUserId(), null, wallet);

        String transactionType = "EXPIRED".equals(targetStatus) ? "EXPIRE" : "RELEASE";
        String idempotencyPrefix = "EXPIRED".equals(targetStatus) ? "expire-payment-" : "release-payment-";
        appendTransaction(wallet, reservation.getUserId(), transactionType,
                coinAmount, -coinAmount, "PAYMENT", String.valueOf(paymentId),
                idempotencyPrefix + paymentId);

        reservation.setStatus(targetStatus);
        reservation.setReleasedAt(now());
        reservation.setUpdatedAt(now());
        coinRecords.save("RESERVATION", reservation.getReservationId(),
                reservation.getUserId(), paymentId, reservation);

        paymentRepository.findById(paymentId).ifPresent(payment -> {
            payment.setCoinReservationStatus(targetStatus);
            paymentRepository.save(payment);
        });
    }

    private CoinTransaction appendTransaction(
            CoinWallet wallet, Long userId, String type, long availableDelta, long reservedDelta,
            String referenceType, String referenceId, String idempotencyKey) {
        return appendTransaction(
                wallet, userId, type, availableDelta, reservedDelta,
                referenceType, referenceId, idempotencyKey, null);
    }

    private CoinTransaction appendTransaction(
            CoinWallet wallet, Long userId, String type, long availableDelta, long reservedDelta,
            String referenceType, String referenceId, String idempotencyKey, String description) {
        Optional<CoinTransaction> existing = coinRecords.findTransactionByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return existing.get();
        }
        CoinTransaction transaction = CoinTransaction.builder()
                .transactionId(coinRecords.nextBusinessId("TRANSACTION"))
                .walletId(wallet.getWalletId())
                .userId(userId)
                .transactionType(type)
                .availableDelta(availableDelta)
                .reservedDelta(reservedDelta)
                .availableBalanceAfter(wallet.getAvailableBalance())
                .reservedBalanceAfter(wallet.getReservedBalance())
                .referenceType(referenceType)
                .referenceId(referenceId)
                .idempotencyKey(idempotencyKey)
                .description(description)
                .metadata(Map.of())
                .createdAt(now())
                .build();
        return coinRecords.saveAndFlush(
                "TRANSACTION", transaction.getTransactionId(), userId, null, transaction);
    }

    private String transactionDescription(CoinTransaction transaction) {
        if (transaction.getDescription() != null && !transaction.getDescription().isBlank()) {
            return transaction.getDescription();
        }
        if ("REWARD".equalsIgnoreCase(transaction.getTransactionType())) {
            return defaultRewardReason(transaction.getReferenceType());
        }
        return null;
    }

    private String rewardReason(CoinRewardRule rule, String sourceType) {
        if (rule.getDisplayName() != null && !rule.getDisplayName().isBlank()) {
            return rule.getDisplayName().trim();
        }
        return defaultRewardReason(sourceType);
    }

    private String defaultRewardReason(String sourceType) {
        if (sourceType == null || sourceType.isBlank()) {
            return "Hoàn thành hoạt động học tập";
        }
        return switch (sourceType.trim().toUpperCase(Locale.ROOT)) {
            case "LESSON_COMPLETION" -> "Hoàn thành bài học";
            case "COURSE_COMPLETION" -> "Hoàn thành khóa học";
            case "QUIZ_RESULT" -> "Hoàn thành bài luyện tập";
            case "EXAM_RESULT" -> "Hoàn thành bài kiểm tra";
            case "BATTLE_WIN" -> "Thắng trận Battle";
            default -> "Hoàn thành hoạt động: " + sourceType.trim();
        };
    }

    private CoinWallet getOrCreateWallet(Long userId) {
        if (userId == null) {
            throw new CoinException(HttpStatus.UNAUTHORIZED, "Bạn cần đăng nhập.");
        }
        CoinWallet existing = coinRecords.findByUserForUpdate("WALLET", userId, CoinWallet.class)
                .orElse(null);
        if (existing != null) {
            return existing;
        }
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new CoinException(HttpStatus.NOT_FOUND, "Không tìm thấy người dùng."));
        existing = coinRecords.findByUserForUpdate("WALLET", userId, CoinWallet.class).orElse(null);
        if (existing != null) {
            return existing;
        }

        OffsetDateTime currentTime = now();
        CoinWallet wallet = CoinWallet.builder()
                .walletId(coinRecords.nextBusinessId("WALLET"))
                .userId(user.getId())
                .availableBalance(0L)
                .reservedBalance(0L)
                .lifetimeEarned(0L)
                .lifetimeSpent(0L)
                .version(0L)
                .createdAt(currentTime)
                .updatedAt(currentTime)
                .build();
        return coinRecords.saveAndFlush("WALLET", wallet.getWalletId(), userId, null, wallet);
    }

    private CoinSystemConfig loadConfig() {
        return coinRecords.find("SYSTEM_CONFIG", CONFIG_ID, CoinSystemConfig.class)
                .orElseThrow(() -> new CoinException(HttpStatus.CONFLICT,
                        "Chưa cấu hình JEPS Coin."));
    }

    private List<CoinRewardEvent> rewardEventsForUser(Long userId) {
        return coinRecords.findAllByUser("REWARD_EVENT", userId, CoinRewardEvent.class);
    }

    private CoinReservationResult reuseReservation(CoinReservation reservation, Long userId) {
        if (!userId.equals(reservation.getUserId())) {
            throw new CoinException(HttpStatus.CONFLICT, "Reservation không thuộc ví người dùng.");
        }
        if (!"RESERVED".equalsIgnoreCase(reservation.getStatus())
                && !"COMMITTED".equalsIgnoreCase(reservation.getStatus())) {
            throw new CoinException(HttpStatus.CONFLICT,
                    "Reservation này đã được giải phóng hoặc hết hạn.");
        }
        return new CoinReservationResult(reservation.getReservationId(), reservation.getCoinAmount());
    }

    private CoinWalletDto toWalletDto(CoinWallet wallet) {
        return CoinWalletDto.builder()
                .walletId(wallet.getWalletId())
                .userId(wallet.getUserId())
                .availableBalance(wallet.getAvailableBalance())
                .reservedBalance(wallet.getReservedBalance())
                .lifetimeEarned(wallet.getLifetimeEarned())
                .lifetimeSpent(wallet.getLifetimeSpent())
                .build();
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    private BigDecimal normalizeVnd(BigDecimal amount) {
        if (amount == null) {
            return BigDecimal.ZERO.setScale(2, VND_ROUNDING);
        }
        return amount.setScale(2, VND_ROUNDING);
    }
}

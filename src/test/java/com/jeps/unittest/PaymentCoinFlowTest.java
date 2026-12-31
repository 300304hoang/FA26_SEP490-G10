package com.jeps.unittest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jeps.modules.admin.repository.AdminSystemLogRepository;
import com.jeps.modules.coin.entity.*;
import com.jeps.modules.coin.exception.CoinException;
import com.jeps.modules.coin.repository.JepsCoinRecordRepository;
import com.jeps.modules.coin.service.CoinRecordStore;
import com.jeps.modules.coin.service.CoinService;
import com.jeps.modules.coin.service.impl.CoinServiceImpl;
import com.jeps.modules.course.entity.Course;
import com.jeps.modules.course.entity.CourseRegistration;
import com.jeps.modules.course.repository.CourseRegistrationRepository;
import com.jeps.modules.course.repository.CourseRepository;
import com.jeps.modules.course.service.CoursePriceCalculator;
import com.jeps.modules.course.service.impl.CourseRegistrationServiceImpl;
import com.jeps.modules.notification.service.NotificationService;
import com.jeps.modules.order.service.OrderService;
import com.jeps.modules.payment.dto.PaymentRequestDTO;
import com.jeps.modules.payment.dto.PaymentResponseDTO;
import com.jeps.modules.payment.dto.SePayWebhookResult.Outcome;
import com.jeps.modules.payment.entity.Payment;
import com.jeps.modules.payment.repository.PaymentRepository;
import com.jeps.modules.payment.repository.PaymentTransactionRepository;
import com.jeps.modules.payment.security.SepayAccountNumberCryptoService;
import com.jeps.modules.payment.security.SepayWebhookSignatureVerifier;
import com.jeps.modules.payment.service.*;
import com.jeps.modules.payment.service.impl.PaymentServiceImpl;
import com.jeps.modules.user.entity.User;
import com.jeps.modules.user.repository.UserRepository;
import com.jeps.unittest.support.SecurityRules;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DataJpaTest(showSql = false, properties = {
        "spring.sql.init.mode=never", "BANK_ACCOUNT_NUMBER=12345678", "BANK_CODE=TEST", "BANK_ACCOUNT_NAME=TEST",
        "spring.datasource.url=jdbc:h2:mem:coin_flow;DB_CLOSE_DELAY=-1;MODE=PostgreSQL"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class PaymentCoinFlowTest {
    @Configuration
    @EntityScan(basePackageClasses = {User.class, Course.class, Payment.class, JepsCoinRecord.class})
    @EnableJpaRepositories(basePackageClasses = {UserRepository.class, CourseRepository.class,
            PaymentRepository.class, JepsCoinRecordRepository.class})
    @Import({PaymentServiceImpl.class, CoinServiceImpl.class, CoinRecordStore.class, CourseRegistrationServiceImpl.class,
            CoursePriceCalculator.class, PaymentOrderCodeGenerator.class, PaymentExpiryService.class,
            AdminPaymentReconciliationService.class})
    static class Config {
        @Bean ObjectMapper mapper() { return new ObjectMapper().findAndRegisterModules(); }
    }

    @MockBean SepayWebhookSignatureVerifier verifier;
    @MockBean SepayAccountNumberCryptoService crypto;
    @MockBean OrderService orders;
    @MockBean AdminSystemLogRepository logs;
    @MockBean NotificationService notifications;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    @Autowired PaymentService service;
    @Autowired AdminPaymentReconciliationService review;
    @Autowired PaymentExpiryService expiry;
    @Autowired PaymentRepository payments;
    @Autowired PaymentTransactionRepository transfers;
    @Autowired UserRepository users;
    @Autowired CourseRepository courses;
    @Autowired CourseRegistrationRepository registrations;
    @Autowired CoinRecordStore records;
    @Autowired CoinService coins;

    static final AtomicInteger ids = new AtomicInteger(1000);
    Long uid;
    CourseRegistration registration;

    @BeforeEach
    void setup() {
        when(verifier.isConfigured()).thenReturn(true);
        when(crypto.encrypt(anyString())).thenReturn("masked");
        records.save("SYSTEM_CONFIG", 1L, null, null, CoinSystemConfig.builder().configId((short) 1)
                .coinToVndRate(BigDecimal.valueOf(100)).maxDiscountPercent(BigDecimal.valueOf(20))
                .isEnabled(true).build());
        var user = users.save(User.builder().email(UUID.randomUUID() + "@example.test").password("unused").build());
        uid = user.getId();
        registration = register(user);
        records.save("WALLET", uid, uid, null, CoinWallet.builder().walletId(uid).userId(uid)
                .availableBalance(100L).reservedBalance(0L).lifetimeEarned(100L).lifetimeSpent(0L).build());
    }

    CourseRegistration register(User user) {
        var course = courses.save(Course.builder().title("JLPT").level("N5").price(100000d).build());
        return registrations.save(CourseRegistration.builder().course(course).user(user).status("PENDING_PAYMENT").build());
    }

    PaymentResponseDTO create(Long amount) {
        return service.createPayment(uid, PaymentRequestDTO.builder()
                .registrationId(registration.getId()).coinAmountUsed(amount).build());
    }

    Payment read(Long id) {
        return payments.findById(id).orElseThrow();
    }

    void overdue(Long id, LocalDateTime deadline) {
        Payment payment = read(id);
        payment.setExpiresAt(deadline);
        payments.save(payment);
    }

    void receive(PaymentResponseDTO order, int amount) {
        var result = service.processSePayWebhook(Map.of("id", ids.incrementAndGet(), "content", order.getTransferContent(),
                "accountNumber", "12345678", "transferType", "in", "transferAmount", amount,
                "transactionDate", "2026-12-31 10:00:00"));
        assertThat(result.outcome()).isEqualTo(Outcome.RECONCILIATION_REQUIRED);
        assertThat(read(order.getId()).getStatus()).isEqualTo("RECONCILIATION_REQUIRED");
    }

    void balances(long available, long reserved, long spent, String... types) {
        var wallet = records.find("WALLET", uid, CoinWallet.class).orElseThrow();
        assertThat(wallet.getAvailableBalance()).isEqualTo(available);
        assertThat(wallet.getReservedBalance()).isEqualTo(reserved);
        assertThat(wallet.getLifetimeSpent()).isEqualTo(spent);
        var history = records.findAllByUser("TRANSACTION", uid, CoinTransaction.class);
        assertThat(history).extracting(CoinTransaction::getTransactionType).containsExactly(types);
        long a = 100, r = 0;
        for (var entry : history) {
            a += entry.getAvailableDelta();
            r += entry.getReservedDelta();
            assertThat(entry.getAvailableBalanceAfter()).isEqualTo(a);
            assertThat(entry.getReservedBalanceAfter()).isEqualTo(r);
        }
        assertThat(a).isEqualTo(available);
        assertThat(r).isEqualTo(reserved);
    }

    @Test
    void reusedOrderAndSmallerReplacementUseHeldCoinsOnlyForSameCourse() {
        var order = create(100L);
        var preview = coins.previewCheckout(uid, registration.getCourse().getId(), BigDecimal.valueOf(100000), 100L);
        assertThat(preview.maximum()).isEqualTo(100);
        assertThat(preview.available()).isEqualTo(100);
        assertThat(preview.held()).isEqualTo(100);
        assertThat(preview.calculation().finalAmount()).isEqualByComparingTo("90000");
        assertThat(coins.previewCheckout(uid, -1L, BigDecimal.valueOf(100000), 100L).maximum()).isZero();
        assertThat(create(100L).getId()).isEqualTo(order.getId());
        balances(0, 100, 0, "RESERVE");
        var next = create(60L);
        assertThat(next.getAmount()).isEqualByComparingTo("94000");
        assertThat(read(order.getId()).getStatus()).isEqualTo("SUPERSEDED");
        balances(40, 60, 0, "RESERVE", "RELEASE", "RESERVE");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void changedBalanceRollsBackReplacementAndExpiry(boolean expired) {
        var old = create(40L);
        if (expired) overdue(old.getId(), null);
        var original = registration;
        registration = register(original.getUser());
        create(30L);
        registration = original;
        assertThatThrownBy(() -> create(100L)).isInstanceOf(CoinException.class)
                .hasMessage("Số Coin dùng được đã thay đổi, hiện còn tối đa 70 Coin. Vui lòng kiểm tra lại tổng tiền.");
        assertThat(read(old.getId()).getStatus()).isEqualTo("PENDING");
        assertThat(read(old.getId()).getCoinReservationStatus()).isEqualTo("RESERVED");
        balances(30, 70, 0, "RESERVE", "RESERVE");
    }

    @Test
    void negativeIsRejectedAndNullMeansZero() {
        assertThatThrownBy(() -> create(-1L)).isInstanceOf(CoinException.class);
        assertThat(create(null).getCoinAmountUsed()).isZero();
        balances(100, 0, 0);
    }

    @Test
    void threeExpiredOrdersIsolateTheBrokenReservation() {
        var first = create(10L);
        registration = register(registration.getUser());
        var middle = create(10L);
        registration = register(registration.getUser());
        var last = create(10L);
        var cutoff = LocalDateTime.of(2000, 1, 1, 0, 0);
        overdue(first.getId(), null);
        overdue(middle.getId(), cutoff);
        overdue(last.getId(), cutoff.minusDays(1));
        var invalid = records.findAllByPayment("RESERVATION", middle.getId(), CoinReservation.class).get(0);
        invalid.setCoinAmount(999L);
        records.save("RESERVATION", invalid.getReservationId(), uid, middle.getId(), invalid);
        expiry.expirePendingPaymentsBefore(cutoff);
        assertThat(read(first.getId()).getStatus()).isEqualTo("EXPIRED");
        assertThat(read(last.getId()).getStatus()).isEqualTo("EXPIRED");
        assertThat(read(middle.getId()).getStatus()).isEqualTo("PENDING");
        assertThat(read(middle.getId()).getCoinReservationStatus()).isEqualTo("RESERVED");
        balances(90, 10, 0, "RESERVE", "RESERVE", "RESERVE", "EXPIRE", "EXPIRE");
    }

    @Test
    void shortThenToppedUpAndDoubleClick() {
        var order = create(100L);
        Long id = order.getId();
        receive(order, 80000);
        assertThatThrownBy(() -> review.decide(7L, id, true, null)).hasMessageContaining("Chưa nhận đủ");
        balances(0, 100, 0, "RESERVE");
        receive(order, 10000);
        assertThat(transfers.totalReceived(id)).isEqualByComparingTo("90000");
        assertThat(review.list(0).getContent()).anyMatch(r -> r.id().equals(id) && r.difference().signum() == 0);
        assertThat(review.decide(7L, id, true, null)).isZero();
        assertThat(read(id).getStatus()).isEqualTo("PAID");
        assertThat(read(id).getPaidAt()).isNotNull();
        assertThat(registrations.findById(registration.getId()).orElseThrow().getStatus()).isEqualTo("ACTIVE");
        assertThatThrownBy(() -> review.decide(8L, id, false, "Lặp")).hasMessage("Giao dịch đã được xử lý");
        verify(logs).save(argThat(log -> log.getUserId().equals(7L) && log.getActionPerformed().equals("PAYMENT_CONFIRMED")
                && log.getDetails().contains(order.getOrderCode())));
        verify(notifications).createUserNotification(eq(uid), anyString(), anyString(), eq("PAYMENT"),
                anyString(), anyString(), eq("/payment/" + id));
        balances(0, 0, 100, "RESERVE", "SPEND");
    }

    @Test
    void rejectedFundsDoNotCountTowardLaterTransfers() {
        var order = create(0L);
        Long id = order.getId();
        receive(order, 60000);
        assertThat(review.decide(7L, id, false, "Thiếu tiền")).isEqualByComparingTo("60000");
        receive(order, 50000);
        assertThat(review.list(0).getContent()).anyMatch(row -> row.id().equals(id)
                && row.received().compareTo(BigDecimal.valueOf(50000)) == 0);
        assertThat(transfers.totalReceived(id)).isEqualByComparingTo("50000");
        assertThatThrownBy(() -> review.decide(7L, id, true, null)).hasMessageContaining("Chưa nhận đủ");
        assertThat(registrations.findById(registration.getId()).orElseThrow().getStatus()).isEqualTo("PENDING_PAYMENT");
        assertThat(review.decide(7L, id, false, "Vẫn thiếu tiền")).isEqualByComparingTo("50000");
        assertThat(transfers.totalReceived(id)).isZero();

        receive(order, 100000);
        assertThat(review.decide(7L, id, true, null)).isZero();
        assertThat(read(id).getStatus()).isEqualTo("PAID");
    }

    @Test
    void failedRejectionKeepsAllTransfersAndReservedCoins() {
        var order = create(100L);
        Long id = order.getId();
        receive(order, 30000);
        var transfer = transfers.findFirstByPayment_IdOrderByCreatedAtAsc(id).orElseThrow();
        transfer.setAmountOut(null);
        transfers.save(transfer);
        receive(order, 20000);
        when(logs.save(any())).thenThrow(new IllegalStateException("audit failed"));
        assertThatThrownBy(() -> review.decide(7L, id, false, "Thiếu tiền")).hasMessage("audit failed");
        assertThat(read(id).getStatus()).isEqualTo("RECONCILIATION_REQUIRED");
        assertThat(transfers.totalReceived(id)).isEqualByComparingTo("50000");
        assertThat(review.list(0).getContent()).anyMatch(row -> row.id().equals(id)
                && row.received().compareTo(BigDecimal.valueOf(50000)) == 0);
        balances(0, 100, 0, "RESERVE");
    }

    @Test
    void lateOrderCanSpendCoinsHeldByItsReplacement() {
        var old = create(100L);
        var past = LocalDateTime.of(1998, 1, 1, 0, 0);
        overdue(old.getId(), past);
        expiry.expirePendingPaymentsBefore(past);
        assertThat(read(old.getId()).getStatus()).isEqualTo("EXPIRED");
        var replacement = create(100L);
        receive(old, 90000);
        balances(0, 100, 0, "RESERVE", "EXPIRE", "RESERVE");

        assertThat(review.decide(7L, old.getId(), true, null)).isZero();
        assertThat(read(old.getId()).getStatus()).isEqualTo("PAID");
        assertThat(read(replacement.getId()).getStatus()).isEqualTo("SUPERSEDED");
        assertThat(read(replacement.getId()).getCoinReservationStatus()).isEqualTo("RELEASED");
        balances(0, 0, 100, "RESERVE", "EXPIRE", "RESERVE", "RELEASE", "SPEND");
    }

    @Test
    void overpaymentReportsRefundAndSupersedesOtherOrder() {
        var order = create(60L);
        receive(order, 100000);
        var second = create(40L);
        assertThat(review.decide(7L, order.getId(), true, "")).isEqualByComparingTo("6000");
        assertThat(read(second.getId()).getStatus()).isEqualTo("SUPERSEDED");
        assertThat(registrations.findById(registration.getId()).orElseThrow().getPaidAmount()).isEqualTo(94000);
        balances(40, 0, 60, "RESERVE", "RESERVE", "RELEASE", "SPEND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "EXPIRED", "CANCELLED", "SUPERSEDED"})
    void lateMoneyRequiresApprovalAndExactlyOneSpend(String state) {
        var order = create(100L);
        Long id = order.getId();
        switch (state) {
            case "CANCELLED" -> service.cancelPayment(uid, id);
            case "SUPERSEDED" -> create(0L);
            default -> {
                var past = LocalDateTime.of(1999, 12, 31, 23, 59);
                overdue(id, past);
                if (state.equals("EXPIRED")) expiry.expirePendingPaymentsBefore(past);
            }
        }
        assertThat(read(id).getStatus()).isEqualTo(state);
        receive(order, 90000);
        assertThat(transfers.countByPayment_Id(id)).isOne();
        assertThat(registrations.findById(registration.getId()).orElseThrow().getStatus()).isEqualTo("PENDING_PAYMENT");
        boolean held = state.equals("PENDING");
        String release = state.equals("EXPIRED") ? "EXPIRE" : "RELEASE";
        if (held) balances(0, 100, 0, "RESERVE");
        else balances(100, 0, 0, "RESERVE", release);
        review.decide(7L, id, true, null);
        assertThat(read(id).getCoinReservationStatus()).isEqualTo("COMMITTED");
        assertThat(records.findAllByPayment("RESERVATION", id, CoinReservation.class))
                .extracting(CoinReservation::getStatus).containsExactly("COMMITTED");
        assertThat(records.findAllByPayment("REDEMPTION", id, CoinRedemption.class)).hasSize(1);
        if (held) balances(0, 0, 100, "RESERVE", "SPEND");
        else balances(0, 0, 100, "RESERVE", release, "SPEND");
    }

    @Test
    void returnedCoinsAreNoLongerAvailable() {
        var order = create(100L);
        service.cancelPayment(uid, order.getId());
        receive(order, 90000);
        var sameCourse = create(65L);
        registration = register(registration.getUser());
        var otherCourse = create(35L);
        assertThatThrownBy(() -> review.decide(7L, order.getId(), true, ""))
                .isInstanceOf(CoinException.class).hasMessageContaining("35 Coin");
        assertThat(read(order.getId()).getStatus()).isEqualTo("RECONCILIATION_REQUIRED");
        for (var pending : java.util.List.of(sameCourse, otherCourse)) {
            assertThat(read(pending.getId()).getStatus()).isEqualTo("PENDING");
            assertThat(read(pending.getId()).getCoinReservationStatus()).isEqualTo("RESERVED");
        }
        balances(0, 100, 0, "RESERVE", "RELEASE", "RESERVE", "RESERVE");
    }

    @Test
    void rejectionNeedsReasonAndOnlyReleasesOnce() {
        var order = create(100L);
        Long id = order.getId();
        receive(order, 89000);
        assertThatThrownBy(() -> review.decide(7L, id, false, "  ")).hasMessageContaining("lý do");
        balances(0, 100, 0, "RESERVE");
        assertThat(review.decide(7L, id, false, "Thiếu tiền")).isEqualByComparingTo("89000");
        assertThat(read(id).getStatus()).isEqualTo("CANCELLED");
        assertThatThrownBy(() -> review.decide(7L, id, false, "Lặp")).hasMessage("Giao dịch đã được xử lý");
        verify(logs).save(argThat(log -> log.getDetails().contains("Thiếu tiền")
                && log.getActionPerformed().equals("PAYMENT_REJECTED")));
        verify(notifications).createUserNotification(eq(uid), anyString(), contains("Thiếu tiền"),
                eq("PAYMENT"), anyString(), anyString(), anyString());
        balances(100, 0, 0, "RESERVE", "RELEASE");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cannotOpenAlreadyActivatedOrPaidCourse(boolean active) {
        var order = create(100L);
        receive(order, 91000);
        if (active) {
            registration.setStatus("ACTIVE");
            registrations.save(registration);
        } else {
            var other = read(create(0L).getId());
            other.setStatus("PAID");
            payments.save(other);
        }
        assertThatThrownBy(() -> review.decide(7L, order.getId(), true, "")).isInstanceOf(IllegalStateException.class);
        assertThat(read(order.getId()).getStatus()).isEqualTo("RECONCILIATION_REQUIRED");
        balances(0, 100, 0, "RESERVE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"MANAGER", "LEARNER"})
    void onlyAdminCanSeeOrDecide(String role) throws Exception {
        String url = "/admin/payments/reconciliation";
        SecurityRules.mvc().perform(get(url).with(user("test").roles(role))).andExpect(status().isForbidden());
        SecurityRules.mvc().perform(post(url + "/1").with(user("test").roles(role)).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void paidBetweenSelectionAndLockIsNotExpired() {
        var order = create(100L);
        var selected = payments.findDuePayments(LocalDateTime.now().plusDays(1)).stream()
                .filter(d -> d.getId().equals(order.getId())).findFirst().orElseThrow();
        var result = service.processSePayWebhook(Map.of("id", ids.incrementAndGet(), "content", order.getTransferContent(),
                "accountNumber", "12345678", "transferType", "in", "transferAmount", 90000,
                "transactionDate", "2026-12-31 10:00:00"));
        assertThat(result.outcome()).isEqualTo(Outcome.PROCESSED);
        var snapshot = mock(PaymentRepository.class, delegatesTo(payments));
        doReturn(java.util.List.of(selected)).when(snapshot).findDuePayments(any());
        var sweep = new PaymentExpiryService(snapshot, coins, users, transactionManager);
        assertThat(sweep.expirePendingPaymentsBefore(LocalDateTime.now().plusDays(1))).isZero();
        assertThat(read(order.getId()).getStatus()).isEqualTo("PAID");
        balances(0, 0, 100, "RESERVE", "SPEND");
    }

    @Test
    void concurrentAdminDecisionsSpendOnlyOnce() throws Exception {
        var order = create(100L);
        receive(order, 91000);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        try {
            java.util.concurrent.Callable<String> decide = () -> {
                barrier.await(5, java.util.concurrent.TimeUnit.SECONDS);
                try {
                    review.decide(7L, order.getId(), true, null);
                    return "paid";
                } catch (IllegalStateException ex) {
                    return ex.getMessage();
                }
            };
            var a = executor.submit(decide);
            var b = executor.submit(decide);
            assertThat(java.util.List.of(a.get(10, java.util.concurrent.TimeUnit.SECONDS),
                    b.get(10, java.util.concurrent.TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("paid", "Giao dịch đã được xử lý");
        } finally {
            executor.shutdownNow();
        }
        balances(0, 0, 100, "RESERVE", "SPEND");
    }

    @Test
    void rendersReconciliationWithoutBankOrWebhookFields() throws Exception {
        SecurityRules.mvc().perform(get("/admin/payments/reconciliation").with(user("test").roles("ADMIN")))
                .andExpect(status().isOk());
        var order = create(100L);
        receive(order, 91000);
        var servlet = new org.springframework.mock.web.MockServletContext();
        var exchange = org.thymeleaf.web.servlet.JakartaServletWebApplication.buildApplication(servlet)
                .buildExchange(new org.springframework.mock.web.MockHttpServletRequest(servlet),
                        new org.springframework.mock.web.MockHttpServletResponse());
        var context = new org.thymeleaf.context.WebContext(exchange);
        var resolver = new org.thymeleaf.templateresolver.ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8");
        var engine = new org.thymeleaf.spring6.SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        context.setVariable("payments", review.list(0));
        assertThat(engine.process("pages/admin/reconciliation", context))
                .contains(order.getOrderCode(), "Cần hoàn 1.000 VND ngoài hệ thống", "Đang giữ")
                .doesNotContain("accountNumber", "webhookPayload", "12345678");
    }

    @Test
    void failureAfterSpendRollsBackActivationAndHistory() {
        var order = create(100L);
        receive(order, 91000);
        when(logs.save(any())).thenThrow(new IllegalStateException("audit failed"));
        assertThatThrownBy(() -> review.decide(7L, order.getId(), true, null)).hasMessage("audit failed");
        assertThat(read(order.getId()).getStatus()).isEqualTo("RECONCILIATION_REQUIRED");
        assertThat(registrations.findById(registration.getId()).orElseThrow().getStatus()).isEqualTo("PENDING_PAYMENT");
        assertThat(records.findAllByPayment("REDEMPTION", order.getId(), CoinRedemption.class)).isEmpty();
        balances(0, 100, 0, "RESERVE");
    }

    @Test
    void priceChangeAndExpiryBothReleaseBeforeCalculatingAgain() {
        var old = create(100L);
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(tx ->
                courses.findById(registration.getCourse().getId()).orElseThrow().setPrice(110000d));
        var replacement = create(100L);
        assertThat(replacement.getAmount()).isEqualByComparingTo("100000");
        assertThat(read(old.getId()).getStatus()).isEqualTo("SUPERSEDED");
        overdue(replacement.getId(), null);
        var fresh = create(100L);
        assertThat(fresh.getCoinAmountUsed()).isEqualTo(100L);
        assertThat(read(replacement.getId()).getStatus()).isEqualTo("EXPIRED");
        balances(0, 100, 0, "RESERVE", "RELEASE", "RESERVE", "EXPIRE", "RESERVE");
    }
}

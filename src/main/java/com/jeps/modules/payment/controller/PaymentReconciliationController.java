package com.jeps.modules.payment.controller;

import com.jeps.common.util.CurrentUserSession;
import com.jeps.modules.coin.exception.CoinException;
import com.jeps.modules.payment.service.AdminPaymentReconciliationService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/admin/payments/reconciliation")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class PaymentReconciliationController {
    private final AdminPaymentReconciliationService service;

    @GetMapping
    public String list(@RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("payments", service.list(page));
        return "pages/admin/reconciliation";
    }

    @PostMapping("/{id}")
    public String decide(@PathVariable Long id, @RequestParam String decision,
                         @RequestParam(required = false) String reason,
                         @RequestParam(defaultValue = "0") int page,
                         Authentication authentication, RedirectAttributes redirect) {
        try {
            boolean confirm = switch (decision) {
                case "confirm" -> true;
                case "reject" -> false;
                default -> throw new IllegalArgumentException("Lựa chọn không hợp lệ.");
            };
            var refund = service.decide(CurrentUserSession.resolveAuthenticatedUserId(authentication), id, confirm, reason);
            String message = confirm ? "Đã xác nhận thanh toán." : "Đã từ chối thanh toán.";
            if (refund.signum() > 0) message += " Cần hoàn " + refund.toPlainString() + " VND ngoài hệ thống.";
            redirect.addFlashAttribute("decisionMessage", message);
        } catch (IllegalArgumentException | IllegalStateException | CoinException ex) {
            redirect.addFlashAttribute("decisionError", ex.getMessage());
        }
        redirect.addAttribute("page", Math.max(0, page));
        return "redirect:/admin/payments/reconciliation";
    }
}

package com.veyra.notification.order;

import com.veyra.platform.audit.AuditLog;
import com.veyra.platform.web.ApiException;
import com.veyra.platform.web.PageResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** For administrators: what was sent about an order, and what could not be sent. */
@RestController
@RequestMapping("/api/v1/admin/notifications")
class NotificationController {

    private final NotificationRepository notifications;
    private final AuditLog audit;
    private final TransactionTemplate transaction;

    NotificationController(NotificationRepository notifications, AuditLog audit, TransactionTemplate transaction) {
        this.notifications = notifications;
        this.audit = audit;
        this.transaction = transaction;
    }

    @GetMapping
    PageResponse<NotificationRepository.Summary> list(
            @RequestParam(required = false) NotificationRepository.Status status,
            @RequestParam(required = false) UUID orderId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return notifications.list(status, orderId, page, size);
    }

    @PostMapping("/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void retry(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        transaction.executeWithoutResult(status -> {
            if (!notifications.retry(id)) {
                throw ApiException.conflict("NOTHING_TO_RETRY", "There is no failed notification with this ID.");
            }
            audit.record(UUID.fromString(token.getSubject()), "NOTIFICATION_RETRIED", id, Map.of());
        });
    }
}

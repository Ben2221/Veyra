package com.veyra.payment.payment;

import com.veyra.payment.provider.PaymentProvider;
import com.veyra.platform.web.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public, so the signature is the only proof of who is calling. */
@RestController
class WebhookController {

    private static final int MAX_LENGTH = 64 * 1024;

    private final PaymentProvider provider;
    private final Webhooks webhooks;

    WebhookController(PaymentProvider provider, Webhooks webhooks) {
        this.provider = provider;
        this.webhooks = webhooks;
    }

    @PostMapping("/api/v1/payments/webhooks")
    void receive(HttpServletRequest request) throws IOException {
        // Anybody can call this, so an endless body must not fill the memory.
        byte[] content = request.getInputStream().readNBytes(MAX_LENGTH + 1);
        if (content.length > MAX_LENGTH) {
            throw ApiException.badRequest("WEBHOOK_TOO_LARGE", "The webhook is too large.");
        }
        String body = new String(content, StandardCharsets.UTF_8);
        if (!provider.isAuthentic(body, request.getHeader(provider.signatureHeader()))) {
            throw ApiException.badRequest("INVALID_SIGNATURE", "The signature is missing, wrong or too old.");
        }
        webhooks.store(body);
    }
}

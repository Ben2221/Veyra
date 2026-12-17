package com.veyra.platform.messaging;

import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** For administrators. Each service's security configuration must restrict this path. */
@RestController
@RequestMapping("/api/v1/admin/dead-letters/${spring.kafka.consumer.group-id}")
public class DeadLetterController {

    private final DeadLetters deadLetters;

    public DeadLetterController(DeadLetters deadLetters) {
        this.deadLetters = deadLetters;
    }

    @GetMapping
    public List<DeadLetters.DeadLetter> list() {
        return deadLetters.list();
    }

    @PostMapping("/replay")
    public DeadLetters.Replay replay(@AuthenticationPrincipal Jwt token) {
        return deadLetters.replay(UUID.fromString(token.getSubject()));
    }
}

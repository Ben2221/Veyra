package com.veyra.identity.session;

import com.veyra.identity.IdentityProperties;
import com.veyra.platform.Ids;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Refresh tokens: issue, rotation, reuse detection and revocation. */
@Service
public class SessionService {

    private static final Logger log = LoggerFactory.getLogger(SessionService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    /** @param value the secret given to the client; it is never stored */
    public record IssuedToken(UUID userId, String value, Instant expiresAt) {

        @Override
        public String toString() {
            return "IssuedToken[redacted]";
        }
    }

    private record Session(UUID id, UUID userId, Instant expiresAt, boolean revoked) {
    }

    private final JdbcClient jdbc;
    private final IdentityProperties properties;

    SessionService(JdbcClient jdbc, IdentityProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    @Transactional
    public IssuedToken start(UUID userId) {
        UUID sessionId = Ids.next();
        Instant expiresAt = Instant.now().plus(properties.sessionLifetime());
        jdbc.sql("insert into sessions (id, user_id, expires_at) values (:id, :userId, :expiresAt)")
                .param("id", sessionId)
                .param("userId", userId)
                .param("expiresAt", Timestamp.from(expiresAt))
                .update();
        return addToken(sessionId, userId, expiresAt);
    }

    /**
     * Exchanges a refresh token for a new one. An empty result means the token was refused.
     * Refusal is not an exception, because that would roll back the revocation of a stolen session.
     */
    @Transactional
    public Optional<IssuedToken> rotate(String token) {
        String hash = hash(token);
        Optional<Session> found = lockSession(hash);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Session session = found.get();
        Instant now = Instant.now();
        if (session.revoked() || !session.expiresAt().isAfter(now)) {
            return Optional.empty();
        }

        // Read only after the session is locked. Reading it in the locking query would return
        // the value from before another request rotated the same token.
        Instant replacedAt = jdbc.sql("select replaced_at from refresh_tokens where token_hash = :hash")
                .param("hash", hash)
                .query((row, number) -> Optional.ofNullable(row.getTimestamp(1)).map(Timestamp::toInstant))
                .single().orElse(null);

        if (replacedAt == null) {
            jdbc.sql("update refresh_tokens set replaced_at = :now where token_hash = :hash")
                    .param("now", Timestamp.from(now))
                    .param("hash", hash)
                    .update();
        } else if (replacedAt.plus(properties.rotationGrace()).isBefore(now)) {
            revoke(session.id(), "TOKEN_REUSE");
            log.warn("Refresh token reuse detected; session {} of user {} revoked", session.id(), session.userId());
            return Optional.empty();
        }
        return Optional.of(addToken(session.id(), session.userId(), session.expiresAt()));
    }

    @Transactional
    public void end(String token) {
        lockSession(hash(token)).ifPresent(session -> revoke(session.id(), "LOGOUT"));
    }

    @Transactional
    public void revokeAll(UUID userId) {
        jdbc.sql("""
                update sessions set revoked_at = now(), revoked_for = 'PASSWORD_CHANGE'
                where user_id = :userId and revoked_at is null
                """)
                .param("userId", userId)
                .update();
    }

    /** Expired sessions are kept for 30 days, so that reuse of an old token stays traceable. */
    @Scheduled(cron = "0 15 3 * * *")
    @Transactional
    public void deleteOldSessions() {
        int deleted = jdbc.sql("delete from sessions where expires_at < now() - interval '30 days'").update();
        log.info("Deleted {} expired sessions", deleted);
    }

    private Optional<Session> lockSession(String tokenHash) {
        return jdbc.sql("""
                select id, user_id, expires_at, revoked_at is not null as revoked
                from sessions
                where id = (select session_id from refresh_tokens where token_hash = :hash)
                for update
                """)
                .param("hash", tokenHash)
                .query((row, number) -> new Session(row.getObject("id", UUID.class),
                        row.getObject("user_id", UUID.class), row.getTimestamp("expires_at").toInstant(),
                        row.getBoolean("revoked")))
                .optional();
    }

    private void revoke(UUID sessionId, String reason) {
        jdbc.sql("""
                update sessions set revoked_at = now(), revoked_for = :reason
                where id = :id and revoked_at is null
                """)
                .param("reason", reason)
                .param("id", sessionId)
                .update();
    }

    private IssuedToken addToken(UUID sessionId, UUID userId, Instant expiresAt) {
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        String value = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        jdbc.sql("insert into refresh_tokens (id, session_id, token_hash) values (:id, :sessionId, :hash)")
                .param("id", Ids.next())
                .param("sessionId", sessionId)
                .param("hash", hash(value))
                .update();
        return new IssuedToken(userId, value, expiresAt);
    }

    /** A fast hash is sufficient here: the token is 256 random bits and cannot be guessed. */
    private static String hash(String token) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(sha256.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

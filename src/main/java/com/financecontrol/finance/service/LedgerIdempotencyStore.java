package com.financecontrol.finance.service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Remembers the first response given for a client-generated Idempotency-Key. The row is reserved
 * in the same database transaction that creates the transaction, so it exists only if the
 * transaction was committed and a retry can safely receive the stored response.
 */
@Repository
class LedgerIdempotencyStore {

    static final Duration VALIDITY = Duration.ofDays(7);

    record Stored(
            String resourceType,
            String fingerprint,
            UUID resourceId,
            Integer responseStatus,
            String responseBody) {}

    private final JdbcTemplate jdbc;
    private final Clock clock;

    LedgerIdempotencyStore(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Returns true when this caller owns the key; false when another committed request already used it. */
    boolean reserve(UUID owner, UUID key, String resourceType, String fingerprint) {
        var now = clock.instant();
        jdbc.update("""
                DELETE FROM finance_idempotency_keys
                WHERE owner_user_id = ? AND idempotency_key = ? AND expires_at <= ?
                """, owner, key, Timestamp.from(now));
        var inserted = jdbc.update("""
                INSERT INTO finance_idempotency_keys(owner_user_id, idempotency_key, resource_type,
                    request_fingerprint, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, owner, key, resourceType, fingerprint, Timestamp.from(now),
                Timestamp.from(now.plus(VALIDITY)));
        return inserted == 1;
    }

    int purgeExpired() {
        return jdbc.update("DELETE FROM finance_idempotency_keys WHERE expires_at <= ?",
                Timestamp.from(clock.instant()));
    }

    Optional<Stored> find(UUID owner, UUID key) {
        return jdbc.query("""
                SELECT resource_type, request_fingerprint, transaction_id, response_status, response_body
                FROM finance_idempotency_keys WHERE owner_user_id = ? AND idempotency_key = ?
                """, LedgerIdempotencyStore::read, owner, key).stream().findFirst();
    }

    void complete(UUID owner, UUID key, UUID resourceId, int responseStatus, String responseBody) {
        jdbc.update("""
                UPDATE finance_idempotency_keys SET transaction_id = ?, response_status = ?, response_body = ?
                WHERE owner_user_id = ? AND idempotency_key = ?
                """, resourceId, responseStatus, responseBody, owner, key);
    }

    /** SHA-256 over length-prefixed fields, so two different requests never share a fingerprint. */
    static String fingerprint(String... fields) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (var field : fields) {
                var bytes = field.getBytes(StandardCharsets.UTF_8);
                digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    private static Stored read(ResultSet result, int row) throws SQLException {
        return new Stored(
                result.getString("resource_type"),
                result.getString("request_fingerprint"),
                result.getObject("transaction_id", UUID.class),
                result.getObject("response_status", Integer.class),
                result.getString("response_body"));
    }
}

package com.financecontrol.finance.service;

import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

/**
 * Runs inside the caller's transaction. The key is reserved by the same transaction that persists
 * the transaction, so a stored response always belongs to committed data.
 */
@Component
class LedgerIdempotency {

    private final LedgerIdempotencyStore store;
    private final JsonMapper json;

    LedgerIdempotency(LedgerIdempotencyStore store, JsonMapper json) {
        this.store = store;
        this.json = json;
    }

    <T> LedgerWrite<T> createOrReplay(
            UUID owner,
            UUID key,
            String resourceType,
            String fingerprint,
            Supplier<T> persist,
            Function<T, UUID> idOf,
            Class<T> type) {
        if (key == null) {
            return new LedgerWrite<>(persist.get(), false);
        }
        if (store.reserve(owner, key, resourceType, fingerprint)) {
            var created = persist.get();
            store.complete(owner, key, idOf.apply(created), 201, json.writeValueAsString(created));
            return new LedgerWrite<>(created, false);
        }

        // Another request already committed this key. A concurrent one makes the insert above wait
        // for its commit or rollback, so a visible row here is either complete or was never ours.
        var stored = store.find(owner, key).orElseThrow(ConflictException::idempotencyInProgress);
        if (!stored.resourceType().equals(resourceType) || !stored.fingerprint().equals(fingerprint)) {
            throw ConflictException.idempotencyKeyReused();
        }
        if (stored.responseStatus() == null || stored.responseBody() == null) {
            throw ConflictException.idempotencyInProgress();
        }
        return new LedgerWrite<>(json.readValue(stored.responseBody(), type), true);
    }
}

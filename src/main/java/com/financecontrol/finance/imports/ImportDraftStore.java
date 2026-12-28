package com.financecontrol.finance.imports;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.financecontrol.finance.imports.ImportContracts.*;

@Repository
class ImportDraftStore {
    record Item(UUID id, Entry entry) {}
    record Data(DocumentKind kind, int unparsedRows, List<Item> items, Receipt receipt) {}
    record Stored(UUID id, Instant expiresAt, Data data) {}

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final Clock clock;

    ImportDraftStore(JdbcTemplate jdbc, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    Optional<Stored> find(UUID owner, UUID id, boolean lock) {
        return jdbc.query("""
                SELECT id, expires_at, payload FROM finance_pdf_imports
                WHERE owner_user_id = ? AND id = ? AND expires_at > ?
                """ + (lock ? " FOR UPDATE" : ""), this::read, owner, id, Timestamp.from(clock.instant()))
                .stream().findFirst();
    }

    Stored createOrFind(UUID owner, String key, Data data) {
        var now = Timestamp.from(clock.instant());
        jdbc.update("DELETE FROM finance_pdf_imports WHERE owner_user_id = ? AND source_key = ? AND expires_at <= ?",
                owner, key, now);
        jdbc.update("""
                INSERT INTO finance_pdf_imports(id, owner_user_id, source_key, expires_at, payload)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, UUID.randomUUID(), owner, key, Timestamp.from(clock.instant().plusSeconds(86400)),
                json.writeValueAsString(data));
        var stored = jdbc.queryForObject("""
                SELECT id, expires_at, payload FROM finance_pdf_imports WHERE owner_user_id = ? AND source_key = ?
                """, this::read, owner, key);
        if (stored.data().receipt() == null) {
            return stored;
        }
        // A confirmed import is not replayed as this upload: it turns back into a review, so the rows
        // already saved appear as conflicts and the confirmation does not present an old receipt.
        var review = new Data(data.kind(), data.unparsedRows(), data.items(), null);
        var expiresAt = clock.instant().plusSeconds(86400);
        update(stored, review, expiresAt);
        return new Stored(stored.id(), expiresAt, review);
    }

    void update(Stored draft, Data data, Instant expiresAt) {
        jdbc.update("UPDATE finance_pdf_imports SET payload = ?, expires_at = ? WHERE id = ?",
                json.writeValueAsString(data), Timestamp.from(expiresAt), draft.id());
    }

    @Scheduled(fixedDelay = 900_000)
    void purgeExpired() {
        jdbc.update("DELETE FROM finance_pdf_imports WHERE expires_at <= ?", Timestamp.from(clock.instant()));
    }

    private Stored read(java.sql.ResultSet result, int row) throws java.sql.SQLException {
        return new Stored(result.getObject("id", UUID.class), result.getTimestamp("expires_at").toInstant(),
                json.readValue(result.getString("payload"), Data.class));
    }
}

package com.financecontrol.finance.imports;

import com.financecontrol.finance.domain.TransactionKind;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.financecontrol.finance.imports.ImportContracts.*;
import static com.financecontrol.finance.imports.ImportDraftStore.Item;

@Component
final class ImportComparison {
    private static final Pattern SEPARATORS = Pattern.compile("\\p{M}+|[^\\p{L}\\p{N}]+");
    private final NamedParameterJdbcTemplate jdbc;
    private final JsonMapper json;

    ImportComparison(NamedParameterJdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    List<ReviewItem> compare(UUID owner, List<Item> batch) {
        var dates = batch.stream().flatMap(item -> Stream.of(-2L, -1L, 0L, 1L, 2L)
                .map(offset -> item.entry().transactionDate().plusDays(offset))).distinct().toList();
        var amounts = batch.stream().map(item -> java.math.BigDecimal.valueOf(item.entry().amountCents(), 2))
                .distinct().toList();
        var existing = jdbc.query("""
                SELECT id, description, amount, transaction_date, category, 'EXPENSE' AS kind
                FROM expenses WHERE owner_user_id = :owner AND transaction_date IN (:dates) AND amount IN (:amounts)
                UNION ALL
                SELECT id, description, amount, transaction_date, NULL AS category, 'INCOME' AS kind
                FROM incomes WHERE owner_user_id = :owner AND transaction_date IN (:dates) AND amount IN (:amounts)
                """, Map.of("owner", owner, "dates", dates, "amounts", amounts),
                (row, index) -> new Item(row.getObject("id", UUID.class), new Entry(
                        TransactionKind.valueOf(row.getString("kind")), row.getDate("transaction_date").toLocalDate(),
                        row.getString("description"), row.getBigDecimal("amount").movePointRight(2).longValueExact(),
                        row.getString("category"))));

        return batch.stream().map(item -> review(item, batch, existing)).toList();
    }

    /** True when this exact row (kind, date, amount and description) is already in the ledger. */
    boolean exists(UUID owner, Entry entry) {
        var table = entry.kind() == TransactionKind.EXPENSE ? "expenses" : "incomes";
        var sql = "SELECT description FROM " + table
                + " WHERE owner_user_id = :owner AND transaction_date = :date AND amount = :amount";
        return jdbc.query(sql, Map.of("owner", owner, "date", entry.transactionDate(),
                        "amount", java.math.BigDecimal.valueOf(entry.amountCents(), 2)),
                (row, index) -> row.getString("description"))
                .stream().anyMatch(description -> normalize(description).equals(normalize(entry.description())));
    }

    private ReviewItem review(Item item, List<Item> batch, List<Item> existing) {
        var matches = Stream.concat(
                        existing.stream().map(candidate -> match(item.entry(), candidate, MatchSource.EXISTING)),
                        batch.stream().filter(candidate -> !item.id().equals(candidate.id()))
                                .map(candidate -> match(item.entry(), candidate, MatchSource.BATCH)))
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(Match::reason).thenComparing(Match::source).thenComparing(Match::id))
                .toList();
        var token = digest(json.writeValueAsBytes(List.of(item, matches)));
        return new ReviewItem(item.id(), item.entry(), token, matches.size(), matches.stream().limit(10).toList());
    }

    private static Match match(Entry entry, Item candidate, MatchSource source) {
        var other = candidate.entry();
        if (entry.kind() != other.kind() || entry.amountCents() != other.amountCents()) {
            return null;
        }
        long days = Math.abs(ChronoUnit.DAYS.between(entry.transactionDate(), other.transactionDate()));
        if (days > 2) {
            return null;
        }
        boolean sameDescription = normalize(entry.description()).equals(normalize(other.description()));
        ConflictReason reason;
        if (days == 0) {
            reason = sameDescription ? ConflictReason.SAME_DATE_AMOUNT_DESCRIPTION
                    : ConflictReason.SAME_DATE_AND_AMOUNT;
        } else if (sameDescription) {
            reason = ConflictReason.NEAR_DATE_AMOUNT_DESCRIPTION;
        } else {
            return null;
        }
        return new Match(candidate.id(), source, reason, other);
    }

    static String digest(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    private static String normalize(String value) {
        return SEPARATORS.matcher(Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "")).replaceAll(" ").strip();
    }
}

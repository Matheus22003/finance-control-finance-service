package com.financecontrol.finance.imports;

import com.financecontrol.finance.domain.TransactionKind;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class ImportContracts {
    private ImportContracts() {}

    public enum DocumentKind { STATEMENT, CARD_BILL }
    public enum Status { REVIEW, CONFIRMED }
    public enum Decision { IMPORT, SKIP }
    public enum ConflictReason { SAME_DATE_AMOUNT_DESCRIPTION, SAME_DATE_AND_AMOUNT, NEAR_DATE_AMOUNT_DESCRIPTION }
    public enum MatchSource { EXISTING, BATCH }

    public record Entry(
            @NotNull TransactionKind kind,
            @NotNull LocalDate transactionDate,
            @NotBlank @Size(max = 200) String description,
            @Min(1) @Max(999_999_999_999L) long amountCents,
            @Size(max = 50) String category) {}

    public record Match(UUID id, MatchSource source, ConflictReason reason, Entry entry) {}
    public record ReviewItem(UUID id, Entry entry, String reviewToken, int matchCount, List<Match> matches) {}
    public record SavedEntry(UUID itemId, UUID transactionId, TransactionKind kind) {}
    public record Receipt(Instant confirmedAt, List<SavedEntry> saved, int skippedCount) {}
    public record Draft(UUID id, DocumentKind documentKind, Status status, Instant expiresAt, int unparsedRows,
                        List<ReviewItem> items, Receipt receipt) {}
    public record EditRequest(@NotBlank @Size(max = 64) String reviewToken, @NotNull @Valid Entry entry) {}
    public record Choice(@NotNull UUID itemId, @NotBlank @Size(max = 64) String reviewToken,
                         @NotNull Decision decision) {}
    public record ConfirmRequest(@NotEmpty @Size(max = 500) List<@NotNull @Valid Choice> choices) {}
}

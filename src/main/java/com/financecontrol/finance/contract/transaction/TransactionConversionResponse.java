package com.financecontrol.finance.contract.transaction;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.financecontrol.finance.domain.TransactionKind;
import io.swagger.v3.oas.annotations.media.Schema;

public record TransactionConversionResponse(
        UUID sourceId,
        TransactionKind sourceType,
        UUID id,
        TransactionKind type,
        String description,
        BigDecimal amount,
        LocalDate transactionDate,
        @Schema(nullable = true, requiredMode = Schema.RequiredMode.REQUIRED)
        String category,
        @Schema(nullable = true, requiredMode = Schema.RequiredMode.REQUIRED)
        UUID recurringTransactionId,
        Instant createdAt,
        Instant updatedAt) {
}

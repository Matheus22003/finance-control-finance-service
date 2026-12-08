package com.financecontrol.finance.contract.transaction;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.financecontrol.finance.domain.TransactionKind;
import io.swagger.v3.oas.annotations.media.Schema;

public record TransactionConversionResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        UUID sourceId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        TransactionKind sourceType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        TransactionKind type,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String description,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        BigDecimal amount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        LocalDate transactionDate,
        @Schema(nullable = true, requiredMode = Schema.RequiredMode.REQUIRED)
        String category,
        @Schema(nullable = true, requiredMode = Schema.RequiredMode.REQUIRED)
        UUID recurringTransactionId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        Instant createdAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        Instant updatedAt) {
}

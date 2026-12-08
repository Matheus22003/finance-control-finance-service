package com.financecontrol.finance.api;

import java.util.UUID;

import com.financecontrol.finance.contract.transaction.TransactionConversionRequest;
import com.financecontrol.finance.contract.transaction.TransactionConversionResponse;
import com.financecontrol.finance.service.TransactionConversionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(
        path = "/api/v1/finance/transactions",
        produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Transactions", description = "Income and expense conversion")
public class TransactionConversionController {

    private static final String USER_ID_HEADER = "X-Finance-Control-User-Id";

    private final TransactionConversionService conversionService;

    public TransactionConversionController(TransactionConversionService conversionService) {
        this.conversionService = conversionService;
    }

    @PostMapping(path = "/{id}/conversion", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            operationId = "ConvertTransactionType",
            summary = "Convert an income to an expense or vice versa",
            description = "The conversion runs in one Finance Service database transaction. A successful conversion creates a new transaction ID and removes the source record. Category is required when targetType is EXPENSE and must be null when targetType is INCOME. Recurrence occurrence metadata is preserved without changing the recurring rule. Income goal contribution snapshots remain in the goal ledger while their source income reference is cleared by the database.")
    @ApiResponse(responseCode = "200", description = "Transaction converted")
    @ApiResponse(
            responseCode = "400",
            description = "Invalid conversion request",
            content = @Content(
                    mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "Source transaction not found",
            content = @Content(
                    mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Conversion conflicts with the current data state",
            content = @Content(
                    mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    public TransactionConversionResponse convert(
            @RequestHeader(USER_ID_HEADER) UUID userId,
            @PathVariable UUID id,
            @Valid @RequestBody TransactionConversionRequest request) {
        return conversionService.convert(userId, id, request);
    }
}

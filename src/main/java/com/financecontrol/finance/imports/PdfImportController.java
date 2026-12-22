package com.financecontrol.finance.imports;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.time.LocalDate;
import java.util.UUID;

import static com.financecontrol.finance.imports.ImportContracts.*;

@RestController
@RequestMapping(path = "/api/v1/finance/imports", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "PDF imports", description = "Review and confirm text PDF ledger imports")
class PdfImportController {
    private static final String OWNER = "X-Finance-Control-User-Id";
    private final PdfTextExtractor extractor;
    private final PdfImportService service;

    PdfImportController(PdfTextExtractor extractor, PdfImportService service) {
        this.extractor = extractor;
        this.service = service;
    }

    @PostMapping(consumes = "application/pdf")
    @Operation(operationId = "UploadFinancePdf", summary = "Read a BRL PDF and return an import draft",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/pdf", schema = @Schema(type = "string", format = "binary"))))
    @ApiResponse(responseCode = "200", description = "Review draft or completed import")
    @ApiResponse(responseCode = "413", description = "PDF exceeds the byte limit",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "422", description = "Unsupported or unreadable PDF",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = "Extraction worker busy",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "Text extractor unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    public Draft upload(@RequestHeader(OWNER) UUID owner, @RequestParam DocumentKind kind,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate periodEnd,
                        HttpServletRequest request) throws IOException {
        return service.start(owner, kind, periodEnd, extractor.extract(request.getInputStream()));
    }

    @GetMapping("/{id}")
    @Operation(operationId = "GetFinancePdfImport", summary = "Get the current draft or confirmation receipt")
    public Draft get(@RequestHeader(OWNER) UUID owner, @PathVariable UUID id) {
        return service.get(owner, id);
    }

    @PutMapping(path = "/{id}/items/{itemId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "EditFinancePdfImportItem", summary = "Edit an item and recalculate conflicts")
    public Draft edit(@RequestHeader(OWNER) UUID owner, @PathVariable UUID id, @PathVariable UUID itemId,
                      @RequestBody @Valid EditRequest request) {
        return service.edit(owner, id, itemId, request);
    }

    @PostMapping(path = "/{id}/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "ConfirmFinancePdfImport", summary = "Confirm individual decisions and return a replay-safe receipt")
    @ApiResponse(responseCode = "200", description = "Confirmation receipt")
    @ApiResponse(responseCode = "409", description = "Review changed or ledger busy",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    public Receipt confirm(@RequestHeader(OWNER) UUID owner, @PathVariable UUID id,
                           @RequestBody @Valid ConfirmRequest request) {
        return service.confirm(owner, id, request);
    }
}

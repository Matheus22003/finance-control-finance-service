package com.financecontrol.finance.imports;

import com.financecontrol.finance.contract.income.IncomeRequest;
import com.financecontrol.finance.domain.TransactionKind;
import com.financecontrol.finance.service.IncomeService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static com.financecontrol.finance.imports.ImportContracts.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class PdfImportServiceTests {
    @Autowired PdfImportService imports;
    @Autowired IncomeService incomes;
    @Autowired JdbcTemplate jdbc;

    @Test
    void confirmsOnlyExplicitDecisionsAndReplaysTheSameReceipt() {
        var owner = UUID.randomUUID();
        String statement = """
                10/12/2026 Ajuste loja              -R$ 20,00
                10/12/2026 Ajuste loja              -R$ 20,00
                11/12/2026 Estorno                    R$ 5,00 C
                12/12/2026 Movimento ambiguo         R$  9,00
                12/12/2026 Saldo final                R$ 15,00
                """;
        var draft = imports.start(owner, DocumentKind.STATEMENT, null, statement);
        assertThat(draft.unparsedRows()).isEqualTo(1);
        assertThat(draft.items()).hasSize(3);
        assertThat(draft.items().getFirst().matches()).singleElement().satisfies(match -> {
            assertThat(match.source()).isEqualTo(MatchSource.BATCH);
            assertThat(match.reason()).isEqualTo(ConflictReason.SAME_DATE_AMOUNT_DESCRIPTION);
        });
        assertThat(count("incomes", owner)).isZero();
        assertThat(count("expenses", owner)).isZero();
        assertThatThrownBy(() -> imports.get(UUID.randomUUID(), draft.id()))
                .isInstanceOfSatisfying(ImportException.class, ex -> assertThat(ex.code()).isEqualTo("IMPORT_NOT_FOUND"));

        var pick = choose(draft.items().get(0), Decision.IMPORT);
        var ignore = choose(draft.items().get(1), Decision.SKIP);
        var credit = choose(draft.items().get(2), Decision.IMPORT);
        assertThatThrownBy(() -> imports.confirm(owner, draft.id(), new ConfirmRequest(List.of(pick))))
                .isInstanceOfSatisfying(ImportException.class,
                        ex -> assertThat(ex.code()).isEqualTo("IMPORT_DECISIONS_REQUIRED"));

        var choices = new ConfirmRequest(List.of(pick, ignore, credit));
        var receipt = imports.confirm(owner, draft.id(), choices);
        assertThat(receipt.saved()).hasSize(2);
        assertThat(receipt.skippedCount()).isOne();
        assertThat(imports.confirm(owner, draft.id(), choices)).isEqualTo(receipt);
        var repeatedUpload = imports.start(owner, DocumentKind.STATEMENT, null, statement);
        assertThat(repeatedUpload.id()).isEqualTo(draft.id());
        assertThat(repeatedUpload.receipt()).isEqualTo(receipt);
        assertThat(repeatedUpload.items()).isEmpty();
        assertThat(count("incomes", owner)).isOne();
        assertThat(count("expenses", owner)).isOne();
    }

    @Test
    void changedConflictRejectsConfirmationBeforeAnyWrite() {
        var owner = UUID.randomUUID();
        var draft = imports.start(owner, DocumentKind.STATEMENT, null, "11/12/2026 Crédito +5,00");
        var item = draft.items().getFirst();
        incomes.create(owner, new IncomeRequest("Credito", new BigDecimal("5.00"), LocalDate.of(2026, 12, 11)));
        var stale = new ConfirmRequest(List.of(choose(item, Decision.IMPORT)));
        assertThatThrownBy(() -> imports.confirm(owner, draft.id(), stale))
                .isInstanceOfSatisfying(ImportException.class, ex -> {
                    assertThat(ex.code()).isEqualTo("IMPORT_REVIEW_CHANGED");
                    assertThat(ex.itemIds()).containsExactly(item.id());
                });
        var refreshed = imports.get(owner, draft.id());
        assertThat(refreshed.items().getFirst().matches()).singleElement().satisfies(match ->
                assertThat(match.source()).isEqualTo(MatchSource.EXISTING));
        assertThat(count("incomes", owner)).isOne();

        var current = refreshed.items().getFirst();
        var changed = imports.edit(owner, draft.id(), item.id(),
                new EditRequest(current.reviewToken(), new Entry(current.entry().kind(),
                        current.entry().transactionDate(), "Outro movimento", 750L, null)));
        assertThat(changed.items().getFirst().matches()).isEmpty();
        assertThat(changed.items().getFirst().reviewToken()).isNotEqualTo(current.reviewToken());
    }

    @Test
    void importsAMercadoPagoStylePdfEndToEndAndDeduplicatesTheReupload() throws IOException {
        var owner = UUID.randomUUID();
        var text = extractFixture("F12b-mercado-pago-rc4-vazio.pdf");

        var draft = imports.start(owner, DocumentKind.STATEMENT, null, text);
        assertThat(draft.unparsedRows()).isZero();
        assertThat(draft.items()).hasSize(8);
        assertThat(draft.items()).extracting(item -> item.entry().kind())
                .contains(TransactionKind.INCOME, TransactionKind.EXPENSE);

        var choices = draft.items().stream()
                .map(item -> choose(item, Decision.IMPORT))
                .toList();
        var receipt = imports.confirm(owner, draft.id(), new ConfirmRequest(choices));

        assertThat(receipt.saved()).hasSize(8);
        assertThat(receipt.skippedCount()).isZero();
        assertThat(count("incomes", owner)).isEqualTo(3);
        assertThat(count("expenses", owner)).isEqualTo(5);

        // Uploading the very same statement again must replay the receipt and not duplicate rows.
        var repeated = imports.start(owner, DocumentKind.STATEMENT, null, text);
        assertThat(repeated.id()).isEqualTo(draft.id());
        assertThat(repeated.receipt()).isEqualTo(receipt);
        assertThat(repeated.items()).isEmpty();
        assertThat(count("incomes", owner)).isEqualTo(3);
        assertThat(count("expenses", owner)).isEqualTo(5);
    }

    @Test
    void importsTheRealValueAndBalanceLayoutWithoutSavingTheBalance() throws IOException {
        var owner = UUID.randomUUID();
        var text = extractFixture("F13b-mercado-pago-valor-saldo-rc4.pdf");

        var draft = imports.start(owner, DocumentKind.STATEMENT, null, text);
        assertThat(draft.unparsedRows()).isZero();
        assertThat(draft.items()).hasSize(16);

        var choices = draft.items().stream().map(item -> choose(item, Decision.IMPORT)).toList();
        var receipt = imports.confirm(owner, draft.id(), new ConfirmRequest(choices));

        assertThat(receipt.saved()).hasSize(16);
        assertThat(receipt.skippedCount()).isZero();
        // 16 movements, of which the debits become expenses and the credits become incomes.
        assertThat(count("incomes", owner) + count("expenses", owner)).isEqualTo(16);

        // The reupload replays the receipt instead of importing the same rows twice.
        var repeated = imports.start(owner, DocumentKind.STATEMENT, null, text);
        assertThat(repeated.id()).isEqualTo(draft.id());
        assertThat(repeated.items()).isEmpty();
        assertThat(count("incomes", owner) + count("expenses", owner)).isEqualTo(16);
    }

    private static String extractFixture(String name) throws IOException {
        var fixture = Path.of("src", "test", "resources", "pdf", name);
        try (var input = Files.newInputStream(fixture)) {
            return new PdfTextExtractor().extract(input);
        }
    }

    private long count(String table, UUID owner) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE owner_user_id = ?", Long.class, owner);
    }

    private static Choice choose(ReviewItem item, Decision decision) {
        return new Choice(item.id(), item.reviewToken(), decision);
    }
}

package com.financecontrol.finance.imports;

import com.financecontrol.finance.contract.income.IncomeRequest;
import com.financecontrol.finance.domain.TransactionKind;
import com.financecontrol.finance.contract.expense.ExpenseRequest;
import com.financecontrol.finance.service.ExpenseService;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.financecontrol.finance.imports.ImportContracts.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class PdfImportServiceTests {
    @Autowired PdfImportService imports;
    @Autowired IncomeService incomes;
    @Autowired ExpenseService expenses;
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
        // Reimportar o mesmo arquivo reabre a revisão: os lançamentos salvos aparecem como conflito,
        // nada é reescrito e a confirmação não devolve o recibo antigo.
        var repeatedUpload = imports.start(owner, DocumentKind.STATEMENT, null, statement);
        assertThat(repeatedUpload.id()).isEqualTo(draft.id());
        assertThat(repeatedUpload.status()).isEqualTo(Status.REVIEW);
        assertThat(repeatedUpload.receipt()).isNull();
        assertThat(repeatedUpload.items()).hasSize(3);
        assertThat(repeatedUpload.items().get(0).matches()).extracting(Match::source)
                .containsExactly(MatchSource.EXISTING, MatchSource.BATCH);
        assertThat(repeatedUpload.items().get(1).matches()).extracting(Match::source)
                .contains(MatchSource.EXISTING);
        // O arquivo traz duas linhas idênticas e o ledger tem uma. A que está absorve uma do arquivo; a
        // outra é uma ocorrência legítima e é gravada. O crédito é absorvido pela receita que já existe.
        var again = imports.confirm(owner, draft.id(),
                new ConfirmRequest(repeatedUpload.items().stream().map(item -> choose(item, Decision.IMPORT)).toList()));
        assertThat(again.saved()).hasSize(1);
        assertThat(again.skippedCount()).isEqualTo(2);
        assertThat(count("incomes", owner)).isOne();
        assertThat(count("expenses", owner)).isEqualTo(2);
    }

    @Test
    void reimportOfAConfirmedFileKeepsAnOpenDraftOpenInsteadOfReopeningIt() {
        var owner = UUID.randomUUID();
        String statement = "10/12/2026 Mercado ficticio   -R$ 25,00";
        var open = imports.start(owner, DocumentKind.STATEMENT, null, statement);
        var reopened = imports.start(owner, DocumentKind.STATEMENT, null, statement);
        assertThat(reopened.id()).isEqualTo(open.id());
        assertThat(reopened.status()).isEqualTo(Status.REVIEW);
        assertThat(reopened.items()).hasSize(1);
        assertThat(reopened.items().getFirst().reviewToken()).isEqualTo(open.items().getFirst().reviewToken());
        assertThat(count("expenses", owner)).isZero();
    }

    @Test
    void reimportAfterAnEditStillShowsTheSavedRowAsAConflict() {
        var owner = UUID.randomUUID();
        String statement = "10/12/2026 Mercado ficticio   -R$ 25,00";
        var draft = imports.start(owner, DocumentKind.STATEMENT, null, statement);
        var item = draft.items().getFirst();
        var edited = imports.edit(owner, draft.id(), item.id(),
                new EditRequest(item.reviewToken(), new Entry(TransactionKind.EXPENSE,
                        LocalDate.of(2026, 12, 10), "Mercado ficticio editado", 2500L, "OTHER")));
        imports.confirm(owner, draft.id(), new ConfirmRequest(
                List.of(choose(edited.items().getFirst(), Decision.IMPORT))));
        assertThat(count("expenses", owner)).isOne();

        // A descrição editada não é idêntica ao texto do arquivo, por isso o dedupe exacto não se aplica;
        // a revisão mostra a linha do ledger como conflito e a decisão de importar fica com o utilizador.
        var repeated = imports.start(owner, DocumentKind.STATEMENT, null, statement);
        assertThat(repeated.status()).isEqualTo(Status.REVIEW);
        assertThat(repeated.items()).singleElement().satisfies(reopen -> {
            assertThat(reopen.entry().description()).isEqualTo("Mercado ficticio");
            assertThat(reopen.matches()).singleElement().satisfies(match -> {
                assertThat(match.source()).isEqualTo(MatchSource.EXISTING);
                assertThat(match.reason()).isEqualTo(ConflictReason.SAME_DATE_AND_AMOUNT);
            });
        });
        var receipt = imports.confirm(owner, draft.id(), new ConfirmRequest(
                List.of(choose(repeated.items().getFirst(), Decision.SKIP))));
        assertThat(receipt.saved()).isEmpty();
        assertThat(receipt.skippedCount()).isOne();
        assertThat(count("expenses", owner)).isOne();
    }

    @Test
    void twoIdenticalRowsWithOneAlreadySavedImportOnceAndSkipTheAlreadySavedOne() {
        var owner = UUID.randomUUID();
        String row = "10/12/2026 Mercado ficticio   -R$ 25,00";
        seed(owner, LocalDate.of(2026, 12, 10), "Mercado ficticio", 2500L);
        assertThat(count("expenses", owner)).isOne();

        // Duas ocorrências no arquivo e uma já no ledger: a prévia absorve uma linha, a outra é gravada.
        var draft = imports.start(owner, DocumentKind.STATEMENT, null, row + "\n" + row + "\n");
        assertThat(draft.items()).hasSize(2);
        var receipt = imports.confirm(owner, draft.id(), new ConfirmRequest(
                draft.items().stream().map(item -> choose(item, Decision.IMPORT)).toList()));
        assertThat(receipt.saved()).hasSize(1);
        assertThat(receipt.skippedCount()).isOne();
        assertThat(count("expenses", owner)).isEqualTo(2);
    }

    @Test
    void theDuplicateCountDoesNotDependOnTheOrderInWhichRowsAreSaved() {
        var owner = UUID.randomUUID();
        String row = "13/12/2026 Livraria ficticia   -R$ 12,00";
        seed(owner, LocalDate.of(2026, 12, 13), "Livraria ficticia", 1200L);

        // As duas escolhas são idênticas; a que for gravada primeiro não pode consumir a cópia prévia
        // da outra. Em qualquer ordem o resultado tem de ser uma gravada e uma ignorada.
        var draft = imports.start(owner, DocumentKind.STATEMENT, null, row + "\n" + row + "\n");
        var reversed = new ArrayList<>(draft.items());
        java.util.Collections.reverse(reversed);
        var receipt = imports.confirm(owner, draft.id(), new ConfirmRequest(
                reversed.stream().map(item -> choose(item, Decision.IMPORT)).toList()));
        assertThat(receipt.saved()).hasSize(1);
        assertThat(receipt.skippedCount()).isOne();
        assertThat(count("expenses", owner)).isEqualTo(2);
    }

    @Test
    void twoIdenticalRowsWithNoPriorImportBothSave() {
        var owner = UUID.randomUUID();
        String row = "11/12/2026 Padaria ficticia   -R$ 7,00";
        var draft = imports.start(owner, DocumentKind.STATEMENT, null, row + "\n" + row + "\n");
        var receipt = imports.confirm(owner, draft.id(), new ConfirmRequest(
                draft.items().stream().map(item -> choose(item, Decision.IMPORT)).toList()));
        assertThat(receipt.saved()).hasSize(2);
        assertThat(receipt.skippedCount()).isZero();
        assertThat(count("expenses", owner)).isEqualTo(2);
    }

    @Test
    void twoIdenticalRowsWithTwoAlreadySavedSaveNeither() {
        var owner = UUID.randomUUID();
        String row = "12/12/2026 Farmacia ficticia   -R$ 9,00";
        seed(owner, LocalDate.of(2026, 12, 12), "Farmacia ficticia", 900L);
        seed(owner, LocalDate.of(2026, 12, 12), "Farmacia ficticia", 900L);
        assertThat(count("expenses", owner)).isEqualTo(2);

        var draft = imports.start(owner, DocumentKind.STATEMENT, null, row + "\n" + row + "\n");
        var receipt = imports.confirm(owner, draft.id(), new ConfirmRequest(
                draft.items().stream().map(item -> choose(item, Decision.IMPORT)).toList()));
        assertThat(receipt.saved()).isEmpty();
        assertThat(receipt.skippedCount()).isEqualTo(2);
        assertThat(count("expenses", owner)).isEqualTo(2);
    }

    /** Puts a row in the ledger the way the ledger API does, so it exists before the file arrives. */
    private void seed(UUID owner, LocalDate date, String description, long amountCents) {
        expenses.create(owner, new ExpenseRequest(description,
                BigDecimal.valueOf(amountCents, 2), date, "OTHER"));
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
    void importsAMercadoPagoStylePdfEndToEndAndReopensTheReuploadWithoutDuplicating() throws IOException {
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

        // O mesmo arquivo outra vez volta à revisão com conflito em cada linha, e confirmar não duplica.
        var repeated = imports.start(owner, DocumentKind.STATEMENT, null, text);
        assertThat(repeated.id()).isEqualTo(draft.id());
        assertThat(repeated.status()).isEqualTo(Status.REVIEW);
        assertThat(repeated.receipt()).isNull();
        assertThat(repeated.items()).hasSize(8).allSatisfy(item -> assertThat(item.matchCount()).isPositive());
        var second = imports.confirm(owner, draft.id(),
                new ConfirmRequest(repeated.items().stream().map(item -> choose(item, Decision.IMPORT)).toList()));
        assertThat(second.saved()).isEmpty();
        assertThat(second.skippedCount()).isEqualTo(8);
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

        // A reimportação volta à revisão com os lançamentos existentes como conflito, sem duplicar.
        var repeated = imports.start(owner, DocumentKind.STATEMENT, null, text);
        assertThat(repeated.id()).isEqualTo(draft.id());
        assertThat(repeated.status()).isEqualTo(Status.REVIEW);
        assertThat(repeated.items()).hasSize(16).allSatisfy(item -> assertThat(item.matchCount()).isPositive());
        imports.confirm(owner, draft.id(),
                new ConfirmRequest(repeated.items().stream().map(item -> choose(item, Decision.IMPORT)).toList()));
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

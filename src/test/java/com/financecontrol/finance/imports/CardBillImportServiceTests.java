package com.financecontrol.finance.imports;

import com.financecontrol.finance.domain.TransactionKind;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static com.financecontrol.finance.imports.ImportContracts.*;
import static org.assertj.core.api.Assertions.*;

/**
 * End to end import of the card bill fixture through the existing review and confirmation flow.
 * The fixture is synthetic; the real bill of the support case stays outside the repository.
 */
@SpringBootTest
@ActiveProfiles("test")
class CardBillImportServiceTests {
    @Autowired PdfImportService imports;
    @Autowired JdbcTemplate jdbc;

    @Test
    void importsTheCardBillAndReopensTheReuploadWithoutDuplicating() throws IOException {
        var owner = UUID.randomUUID();
        var text = extractFixture("F15-fatura-cartao-duas-colunas.pdf");

        var draft = imports.start(owner, DocumentKind.CARD_BILL, null, text);
        assertThat(draft.unparsedRows()).isZero();
        assertThat(draft.items()).hasSize(34);
        assertThat(draft.items()).filteredOn(item -> item.entry().kind() == TransactionKind.INCOME).hasSize(6);

        var choices = draft.items().stream().map(item -> choose(item, Decision.IMPORT)).toList();
        var receipt = imports.confirm(owner, draft.id(), new ConfirmRequest(choices));

        assertThat(receipt.saved()).hasSize(34);
        assertThat(receipt.skippedCount()).isZero();
        assertThat(count("incomes", owner)).isEqualTo(6);
        assertThat(count("expenses", owner)).isEqualTo(28);

        // O mesmo arquivo outra vez volta à revisão; confirmar não duplica e não devolve recibo velho.
        var repeated = imports.start(owner, DocumentKind.CARD_BILL, null, text);
        assertThat(repeated.id()).isEqualTo(draft.id());
        assertThat(repeated.status()).isEqualTo(Status.REVIEW);
        assertThat(repeated.receipt()).isNull();
        assertThat(repeated.items()).hasSize(34).allSatisfy(item -> assertThat(item.matchCount()).isPositive());
        var second = imports.confirm(owner, draft.id(),
                new ConfirmRequest(repeated.items().stream().map(item -> choose(item, Decision.IMPORT)).toList()));
        assertThat(second.saved()).isEmpty();
        assertThat(count("incomes", owner)).isEqualTo(6);
        assertThat(count("expenses", owner)).isEqualTo(28);
    }

    private static String extractFixture(String name) throws IOException {
        var fixture = Path.of("src", "test", "resources", "pdf", name);
        return new PdfTextExtractor().extract(Files.newInputStream(fixture));
    }

    private long count(String table, UUID owner) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE owner_user_id = ?", Long.class, owner);
    }

    private static Choice choose(ReviewItem item, Decision decision) {
        return new Choice(item.id(), item.reviewToken(), decision);
    }
}

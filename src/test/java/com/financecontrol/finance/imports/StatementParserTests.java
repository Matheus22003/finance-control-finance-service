package com.financecontrol.finance.imports;

import com.financecontrol.finance.domain.TransactionKind;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static com.financecontrol.finance.imports.ImportContracts.DocumentKind;
import static org.assertj.core.api.Assertions.*;

class StatementParserTests {
    @Test
    void readsCardDebitsAndRefundsAcrossDecemberAndJanuary() {
        var parsed = StatementParser.parse("""
                29/12 Mercado ficticio               R$ 1.234,56
                02/01 Estorno ficticio                -R$ 40,00
                03/01 Pagamento da fatura              R$ 90,00
                04/01 Duas colunas               R$ 1,00  R$ 2,00
                """, DocumentKind.CARD_BILL, LocalDate.of(2027, 1, 15));
        assertThat(parsed.unparsedRows()).isOne();
        assertThat(parsed.entries()).hasSize(2);
        assertThat(parsed.entries().getFirst().transactionDate()).isEqualTo("2026-12-29");
        assertThat(parsed.entries().getFirst().amountCents()).isEqualTo(123456);
        assertThat(parsed.entries().getFirst().kind()).isEqualTo(TransactionKind.EXPENSE);
        assertThat(parsed.entries().getLast().kind()).isEqualTo(TransactionKind.INCOME);
    }

    @Test
    void rejectsUnsignedStatementsAndForeignCurrencyRows() {
        assertThatThrownBy(() -> StatementParser.parse("01/12/2026 Compra US$ 10,00", DocumentKind.STATEMENT, null))
                .isInstanceOfSatisfying(ImportException.class,
                        ex -> assertThat(ex.code()).isEqualTo("PDF_NO_SUPPORTED_ROWS"));
    }
}

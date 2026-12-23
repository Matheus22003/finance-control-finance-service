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

    @Test
    void readsMercadoPagoRowsWithDirectionAfterTheAmount() {
        // Layout of a Mercado Pago account statement: direction is a word after the value.
        var parsed = StatementParser.parse("""
                02/12/2026 Recebimento de transferencia - MARIA EXEMPLO      R$ 1.250,00 Entrada
                03/12/2026 Pagamento de conta - ENERGIA EXEMPLO SA            R$   184,90 Saida
                07/12/2026 Rendimento - CONTA REMUNERADA EXEMPLO             R$    12,48 Entrada
                """, DocumentKind.STATEMENT, null);
        assertThat(parsed.unparsedRows()).isZero();
        assertThat(parsed.entries()).hasSize(3);
        assertThat(parsed.entries().getFirst().kind()).isEqualTo(TransactionKind.INCOME);
        assertThat(parsed.entries().getFirst().amountCents()).isEqualTo(125000);
        assertThat(parsed.entries().getFirst().transactionDate()).isEqualTo("2026-12-02");
        assertThat(parsed.entries().get(1).kind()).isEqualTo(TransactionKind.EXPENSE);
        assertThat(parsed.entries().getLast().kind()).isEqualTo(TransactionKind.INCOME);
    }

    @Test
    void keepsRowsWithoutDirectionUnparsedInsteadOfGuessing() {
        assertThatThrownBy(() -> StatementParser.parse("02/12/2026 Compra sem direcao   R$ 10,00",
                DocumentKind.STATEMENT, null))
                .isInstanceOfSatisfying(ImportException.class,
                        ex -> assertThat(ex.code()).isEqualTo("PDF_NO_SUPPORTED_ROWS"));
    }
}

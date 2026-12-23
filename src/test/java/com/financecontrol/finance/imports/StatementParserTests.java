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

    @Test
    void readsValueAndBalanceLayoutWithHyphenDates() {
        // Real Mercado Pago layout: dd-mm-aaaa, a transaction value and a running balance per row.
        // The imported amount must be the transaction, never the balance.
        var parsed = StatementParser.parse("""
                Data         Descricao                        ID da operacao          Valor          Saldo
                ------------------------------------------------------------------------------------------------
                01-12-2026                                       100000000001                  R$ 3,00         R$ 2.500,00
                             Pagamento de conta BANCO
                01-12-2026                                       100000000002                 R$ -44,97         R$ 2.455,03
                             BRADESCARD S A
                04-12-2026   Dinheiro retirado Salario         100000000003                R$ 116,00         R$ 2.571,03
                """, DocumentKind.STATEMENT, null);
        assertThat(parsed.unparsedRows()).isZero();
        assertThat(parsed.entries()).hasSize(3);
        assertThat(parsed.entries().getFirst().transactionDate()).isEqualTo("2026-12-01");
        assertThat(parsed.entries().getFirst().amountCents()).isEqualTo(300);
        assertThat(parsed.entries().getFirst().description()).isEqualTo("Pagamento de conta BANCO");
        assertThat(parsed.entries().get(1).amountCents()).isEqualTo(4497);
        assertThat(parsed.entries().get(1).kind()).isEqualTo(TransactionKind.EXPENSE);
        assertThat(parsed.entries().get(1).description()).isEqualTo("BRADESCARD S A");
        assertThat(parsed.entries().getLast().amountCents()).isEqualTo(11600);
        assertThat(parsed.entries().getLast().kind()).isEqualTo(TransactionKind.INCOME);
        assertThat(parsed.entries().getLast().description()).isEqualTo("Dinheiro retirado Salario");
    }

    @Test
    void neverTurnsTheBalanceColumnIntoATransaction() {
        var parsed = StatementParser.parse("""
                Data         Descricao              Valor          Saldo
                -----------------------------------------------------------
                05-12-2026   Compra exemplo          R$ -12,34      R$ 987,66
                """, DocumentKind.STATEMENT, null);
        assertThat(parsed.entries()).hasSize(1);
        assertThat(parsed.entries().getFirst().amountCents()).isEqualTo(1234);
        assertThat(parsed.entries().getFirst().kind()).isEqualTo(TransactionKind.EXPENSE);
        assertThat(parsed.entries()).noneMatch(entry -> entry.amountCents() == 98766);
    }

    @Test
    void ignoresStatementSummaryLinesInTheValueAndBalanceLayout() {
        assertThatThrownBy(() -> StatementParser.parse("""
                Saldo inicial: R$ 2.500,00                                    Saldo final: R$ 2.608,84
                Entradas: R$ 3.000,00
                Saidas: R$ -400,00
                01-12-2026   Saldo do dia           R$ 0,00       R$ 2.608,84
                """, DocumentKind.STATEMENT, null))
                .isInstanceOfSatisfying(ImportException.class,
                        ex -> assertThat(ex.code()).isEqualTo("PDF_NO_SUPPORTED_ROWS"));
    }

    @Test
    void joinsDescriptionsWrappedAroundTheDateLine() {
        var parsed = StatementParser.parse("""
                Data         Descricao              Valor          Saldo
                -----------------------------------------------------------
                              Pix enviado Maria
                03-12-2026                         R$ -20,00      R$ 100,00
                              Exemplo de Moura
                """, DocumentKind.STATEMENT, null);
        assertThat(parsed.entries()).hasSize(1);
        assertThat(parsed.entries().getFirst().description())
                .isEqualTo("Pix enviado Maria Exemplo de Moura");
    }

    @Test
    void stillReadsCardBillRowsWithMarksAfterTheParserChange() {
        // A card bill keeps its own shape: a single amount and the debt direction implied by the document.
        var parsed = StatementParser.parse("""
                02/12/2026    LOJA EXEMPLO PARCELA 1/3                      100,00
                03/12/2026    RESTAURANTE EXEMPLO                            45,80
                06/12/2026    ESTORNO COMPRA CANCELADA                      -45,80
                """, DocumentKind.CARD_BILL, LocalDate.of(2026, 12, 20));
        assertThat(parsed.entries()).hasSize(3);
        assertThat(parsed.entries().getFirst().amountCents()).isEqualTo(10000);
        assertThat(parsed.entries().getFirst().kind()).isEqualTo(TransactionKind.EXPENSE);
        assertThat(parsed.entries().get(1).amountCents()).isEqualTo(4580);
        assertThat(parsed.entries().getLast().kind()).isEqualTo(TransactionKind.INCOME);
    }
}

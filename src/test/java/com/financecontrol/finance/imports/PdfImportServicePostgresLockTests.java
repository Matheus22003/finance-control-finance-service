package com.financecontrol.finance.imports;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.financecontrol.finance.imports.ImportContracts.*;
import static org.assertj.core.api.Assertions.*;

// Needs a real PostgreSQL: set FC_TEST_PG_URL / FC_TEST_PG_USER / FC_TEST_PG_PASSWORD to an empty disposable database.
@EnabledIfEnvironmentVariable(named = "FC_TEST_PG_URL", matches = ".+")
@SpringBootTest
class PdfImportServicePostgresLockTests {
    @Autowired PdfImportService imports;
    @Autowired JdbcTemplate jdbc;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("FC_TEST_PG_URL"));
        registry.add("spring.datasource.username", () -> System.getenv("FC_TEST_PG_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("FC_TEST_PG_PASSWORD"));
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Test
    void concurrentLedgerWriteReturnsLedgerBusyAndKeepsTheDraftUntouched() throws Exception {
        var owner = UUID.randomUUID();
        var draft = imports.start(owner, DocumentKind.STATEMENT, null, "11/12/2026 Credito +5,00");
        var item = draft.items().getFirst();
        var choices = new ConfirmRequest(List.of(new Choice(item.id(), item.reviewToken(), Decision.IMPORT)));

        try (var holder = DriverManager.getConnection(
                System.getenv("FC_TEST_PG_URL"), System.getenv("FC_TEST_PG_USER"), System.getenv("FC_TEST_PG_PASSWORD"))) {
            holder.setAutoCommit(false);
            try (var statement = holder.createStatement()) {
                statement.execute("LOCK TABLE expenses, incomes IN SHARE ROW EXCLUSIVE MODE");
                assertThatThrownBy(() -> imports.confirm(owner, draft.id(), choices))
                        .isInstanceOfSatisfying(ImportException.class, exception -> {
                            assertThat(exception.status().value()).isEqualTo(409);
                            assertThat(exception.code()).isEqualTo("LEDGER_BUSY");
                        });
            } finally {
                holder.rollback();
            }
        }

        assertThat(count("incomes", owner)).isZero();
        var after = imports.get(owner, draft.id());
        assertThat(after.status()).isEqualTo(Status.REVIEW);
        assertThat(after.receipt()).isNull();
        assertThat(after.items()).hasSize(1);

        var receipt = imports.confirm(owner, draft.id(), choices);
        assertThat(receipt.saved()).hasSize(1);
        assertThat(count("incomes", owner)).isOne();
    }

    private long count(String table, UUID owner) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE owner_user_id = ?", Long.class, owner);
    }
}
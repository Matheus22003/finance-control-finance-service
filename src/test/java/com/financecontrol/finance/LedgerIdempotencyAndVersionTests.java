package com.financecontrol.finance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import com.financecontrol.finance.repository.ExpenseRepository;
import com.financecontrol.finance.repository.IncomeRepository;
import com.financecontrol.finance.repository.RecurringTransactionRepository;
import com.financecontrol.finance.service.IdempotencyCleanup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class LedgerIdempotencyAndVersionTests {

    private static final String EXPENSES = "/api/v1/finance/expenses";
    private static final String INCOMES = "/api/v1/finance/incomes";
    private static final String USER = "7f805b46-0b56-4a5d-86eb-d4f53c92db93";
    private static final String OTHER_USER = "0b5e8f8e-2d1c-4a5f-9a3e-5c6f7a8b9c0d";

    // Same contract as PdfImportServicePostgresLockTests: with FC_TEST_PG_URL the whole class runs against
    // a real PostgreSQL; without it the default H2 (PostgreSQL mode) profile from application-test.yml stays.
    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        var url = System.getenv("FC_TEST_PG_URL");
        if (url != null && !url.isBlank()) {
            registry.add("spring.datasource.url", () -> url);
            registry.add("spring.datasource.username", () -> System.getenv("FC_TEST_PG_USER"));
            registry.add("spring.datasource.password", () -> System.getenv("FC_TEST_PG_PASSWORD"));
            registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        }
    }

    private final HttpClient httpClient = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.ALWAYS)
            .build();

    @LocalServerPort
    private int port;

    @Autowired
    private ExpenseRepository expenseRepository;

    @Autowired
    private IncomeRepository incomeRepository;

    @Autowired
    private RecurringTransactionRepository recurringTransactionRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private IdempotencyCleanup idempotencyCleanup;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void cleanDatabase() {
        expenseRepository.deleteAll();
        incomeRepository.deleteAll();
        recurringTransactionRepository.deleteAll();
        jdbc.update("DELETE FROM finance_idempotency_keys");
    }

    // ---------- Idempotent create ----------

    @Test
    void replayWithSameKeyAndBodyReturnsTheFirstExpenseWithoutCreatingAnother() throws Exception {
        var key = UUID.randomUUID();
        var body = expenseBody("Mercado", "175.90", "2026-07-31", "FOOD");

        var first = postWith(EXPENSES, body, USER, "Idempotency-Key", key.toString());
        var second = postWith(EXPENSES, body, USER, "Idempotency-Key", key.toString());

        assertEquals(201, first.statusCode(), first.body());
        assertEquals(201, second.statusCode(), second.body());
        assertEquals(first.body(), second.body(), "replay must return the stored response, unchanged");
        assertEquals("false", first.headers().firstValue("Idempotent-Replayed").orElse(""));
        assertEquals("true", second.headers().firstValue("Idempotent-Replayed").orElse(""));
        assertTrue(first.headers().firstValue("location").orElse("").endsWith("/expenses/" + extractId(first.body())));
        assertEquals(1, expenseRepository.count());
        assertEquals(key.toString(), jdbc.queryForObject(
                "SELECT idempotency_key::text FROM finance_idempotency_keys", String.class).toLowerCase());
    }

    @Test
    void replayWithSameKeyAndBodyReturnsTheFirstIncomeWithoutCreatingAnother() throws Exception {
        var key = UUID.randomUUID();
        var body = incomeBody("Salario", "8000.00", "2026-07-05");

        var first = postWith(INCOMES, body, USER, "Idempotency-Key", key.toString());
        var second = postWith(INCOMES, body, USER, "Idempotency-Key", key.toString());

        assertEquals(201, first.statusCode(), first.body());
        assertEquals(first.body(), second.body(), first.body());
        assertEquals("false", first.headers().firstValue("Idempotent-Replayed").orElse(""));
        assertEquals("true", second.headers().firstValue("Idempotent-Replayed").orElse(""));
        assertEquals(1, incomeRepository.count());
    }

    @Test
    void sameIncomeKeyWithDifferentAmountIsRejected() throws Exception {
        var key = UUID.randomUUID();
        assertEquals(201, postWith(INCOMES, incomeBody("Salario", "8000.00", "2026-07-05"), USER,
                "Idempotency-Key", key.toString()).statusCode());
        var conflict = postWith(INCOMES, incomeBody("Salario", "8000.01", "2026-07-05"), USER,
                "Idempotency-Key", key.toString());
        assertEquals(409, conflict.statusCode(), conflict.body());
        assertProblem(conflict, "IDEMPOTENCY_KEY_REUSED");
        assertEquals(1, incomeRepository.count());
    }

    @Test
    void replayAcceptsTheSameLogicalBodyWithDifferentJsonFormatting() throws Exception {
        var key = UUID.randomUUID();
        var first = postWith(EXPENSES, expenseBody("Mercado", "175.90", "2026-07-31", "FOOD"), USER,
                "Idempotency-Key", key.toString());
        var second = postWith(EXPENSES, """
                {"category":"food","transactionDate":"2026-07-31","amount":175.9,"description":"  Mercado  "}
                """, USER, "Idempotency-Key", key.toString());

        assertEquals(201, first.statusCode(), first.body());
        assertEquals(first.body(), second.body(), second.body());
        assertEquals(1, expenseRepository.count());
    }

    @Test
    void sameKeyWithDifferentBodyIsRejectedWithoutTouchingTheOriginal() throws Exception {
        var key = UUID.randomUUID();
        var first = postWith(EXPENSES, expenseBody("Mercado", "175.90", "2026-07-31", "FOOD"), USER,
                "Idempotency-Key", key.toString());
        var second = postWith(EXPENSES, expenseBody("Mercado", "176.90", "2026-07-31", "FOOD"), USER,
                "Idempotency-Key", key.toString());

        assertEquals(201, first.statusCode(), first.body());
        assertEquals(409, second.statusCode(), second.body());
        assertProblem(second, "IDEMPOTENCY_KEY_REUSED");
        assertEquals(1, expenseRepository.count());
        assertTrue(expenseRepository.findAll().getFirst().getAmount().toPlainString().equals("175.90"));
        assertEquals(first.body(), get(EXPENSES + "/" + extractId(first.body()), USER).body());
    }

    @Test
    void sameKeyReusedAcrossResourceTypesOrWithAnotherKindIsRejected() throws Exception {
        var key = UUID.randomUUID();
        assertEquals(201, postWith(EXPENSES, expenseBody("Mercado", "10.00", "2026-07-31", "FOOD"), USER,
                "Idempotency-Key", key.toString()).statusCode());
        var asIncome = postWith(INCOMES, incomeBody("Salario", "10.00", "2026-07-31"), USER,
                "Idempotency-Key", key.toString());
        assertEquals(409, asIncome.statusCode(), asIncome.body());
        assertProblem(asIncome, "IDEMPOTENCY_KEY_REUSED");
        assertEquals(0, incomeRepository.count());
    }

    @Test
    void keysAreScopedToTheAuthenticatedUser() throws Exception {
        var key = UUID.randomUUID();
        var mine = postWith(EXPENSES, expenseBody("Mercado", "10.00", "2026-07-31", "FOOD"), USER,
                "Idempotency-Key", key.toString());
        var theirs = postWith(EXPENSES, expenseBody("Padaria", "20.00", "2026-08-01", "FOOD"), OTHER_USER,
                "Idempotency-Key", key.toString());

        assertEquals(201, mine.statusCode());
        assertEquals(201, theirs.statusCode(), theirs.body());
        assertNotEquals(extractId(mine.body()), extractId(theirs.body()));
        assertEquals(2, expenseRepository.count());
    }

    @Test
    void aFailedAttemptDoesNotConsumeTheKey() throws Exception {
        var key = UUID.randomUUID();
        var invalid = postWith(EXPENSES, expenseBody("Mercado", "10.00", "2026-07-31", "NAO_EXISTE"), USER,
                "Idempotency-Key", key.toString());
        assertEquals(400, invalid.statusCode(), invalid.body());

        var retry = postWith(EXPENSES, expenseBody("Mercado", "10.00", "2026-07-31", "FOOD"), USER,
                "Idempotency-Key", key.toString());

        assertEquals(201, retry.statusCode(), retry.body());
        assertEquals(1, expenseRepository.count());
    }

    @Test
    void invalidOrMissingIdempotencyKeyKeepsThePreviousContract() throws Exception {
        var invalid = postWith(EXPENSES, expenseBody("Mercado", "10.00", "2026-07-31", "FOOD"), USER,
                "Idempotency-Key", "nao-e-uuid");
        assertEquals(400, invalid.statusCode(), invalid.body());

        var body = expenseBody("Mercado", "10.00", "2026-07-31", "FOOD");
        assertEquals(201, post(EXPENSES, body, USER).statusCode());
        assertEquals(201, post(EXPENSES, body, USER).statusCode());
        assertEquals(2, expenseRepository.count(), "without the header every POST creates, as before");
    }

    @Test
    void keyExpiresAfterSevenDaysAndAnExpiredKeyCanBeUsedAgain() throws Exception {
        var key = UUID.randomUUID();
        var first = postWith(EXPENSES, expenseBody("Mercado", "10.00", "2026-07-31", "FOOD"), USER,
                "Idempotency-Key", key.toString());
        assertEquals(201, first.statusCode(), first.body());

        var expiresAt = jdbc.queryForObject("SELECT expires_at FROM finance_idempotency_keys",
                java.sql.Timestamp.class).toInstant();
        var createdAt = jdbc.queryForObject("SELECT created_at FROM finance_idempotency_keys",
                java.sql.Timestamp.class).toInstant();
        assertEquals(7 * 24 * 3600, ChronoUnit.SECONDS.between(createdAt, expiresAt));

        // Still valid just before expiry: replay.
        jdbc.update("UPDATE finance_idempotency_keys SET expires_at = ?", java.sql.Timestamp.from(Instant.now().plusSeconds(60)));
        var replay = postWith(EXPENSES, expenseBody("Mercado", "10.00", "2026-07-31", "FOOD"), USER,
                "Idempotency-Key", key.toString());
        assertEquals(first.body(), replay.body(), replay.body());

        // Expired: the key is forgotten and the request is treated as new.
        jdbc.update("UPDATE finance_idempotency_keys SET expires_at = ?", java.sql.Timestamp.from(Instant.now().minusSeconds(1)));
        var afterExpiry = postWith(EXPENSES, expenseBody("Padaria", "20.00", "2026-08-01", "FOOD"), USER,
                "Idempotency-Key", key.toString());
        assertEquals(201, afterExpiry.statusCode(), afterExpiry.body());
        assertNotEquals(extractId(first.body()), extractId(afterExpiry.body()));
        assertEquals(2, expenseRepository.count());
    }

    @Test
    void cleanupRemovesOnlyExpiredKeys() throws Exception {
        var expiredKey = UUID.randomUUID();
        var liveKey = UUID.randomUUID();
        assertEquals(201, postWith(EXPENSES, expenseBody("Mercado", "10.00", "2026-07-31", "FOOD"), USER,
                "Idempotency-Key", expiredKey.toString()).statusCode());
        assertEquals(201, postWith(EXPENSES, expenseBody("Padaria", "20.00", "2026-08-01", "FOOD"), USER,
                "Idempotency-Key", liveKey.toString()).statusCode());
        jdbc.update("UPDATE finance_idempotency_keys SET expires_at = ? WHERE idempotency_key = ?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(1)), expiredKey);

        var removed = idempotencyCleanup.run();

        assertTrue(removed >= 1);
        assertEquals(liveKey.toString(), jdbc.queryForObject(
                "SELECT idempotency_key::text FROM finance_idempotency_keys", String.class).toLowerCase());
        assertEquals(2, expenseRepository.count(), "cleanup never touches the ledger");
    }

    @Test
    void concurrentAttemptsWithTheSameKeyCreateOneExpenseAndAllReceiveIt() throws Exception {
        var key = UUID.randomUUID();
        var body = expenseBody("Mercado", "175.90", "2026-07-31", "FOOD");
        List<CompletableFuture<HttpResponse<String>>> attempts = List.of(
                postAsync(EXPENSES, body, USER, "Idempotency-Key", key.toString()),
                postAsync(EXPENSES, body, USER, "Idempotency-Key", key.toString()),
                postAsync(EXPENSES, body, USER, "Idempotency-Key", key.toString()),
                postAsync(EXPENSES, body, USER, "Idempotency-Key", key.toString()));

        var responses = attempts.stream().map(CompletableFuture::join).toList();

        assertEquals(1, expenseRepository.count(), "only one row may be written");
        var firstId = extractId(responses.getFirst().body());
        for (var response : responses) {
            assertEquals(201, response.statusCode(), response.body());
            assertEquals(firstId, extractId(response.body()), "every concurrent attempt receives the created expense");
        }
        assertEquals(3, responses.stream()
                .filter(response -> "true".equals(response.headers().firstValue("Idempotent-Replayed").orElse("")))
                .count(), "exactly the three replays are flagged");
        assertEquals(1, responses.stream()
                .filter(response -> "false".equals(response.headers().firstValue("Idempotent-Replayed").orElse("")))
                .count(), "exactly one attempt created it");
    }

    @Test
    void concurrentAttemptsWithTheSameKeyCreateOneIncomeAndAllReceiveIt() throws Exception {
        var key = UUID.randomUUID();
        var body = incomeBody("Salario", "8000.00", "2026-07-05");
        List<CompletableFuture<HttpResponse<String>>> attempts = List.of(
                postAsync(INCOMES, body, USER, "Idempotency-Key", key.toString()),
                postAsync(INCOMES, body, USER, "Idempotency-Key", key.toString()),
                postAsync(INCOMES, body, USER, "Idempotency-Key", key.toString()),
                postAsync(INCOMES, body, USER, "Idempotency-Key", key.toString()));

        var responses = attempts.stream().map(CompletableFuture::join).toList();

        assertEquals(1, incomeRepository.count(), "only one row may be written");
        var firstId = extractId(responses.getFirst().body());
        for (var response : responses) {
            assertEquals(201, response.statusCode(), response.body());
            assertEquals(firstId, extractId(response.body()), "every concurrent attempt receives the created income");
        }
        assertEquals(3, responses.stream()
                .filter(response -> "true".equals(response.headers().firstValue("Idempotent-Replayed").orElse("")))
                .count(), "exactly the three replays are flagged");
        assertEquals(1, responses.stream()
                .filter(response -> "false".equals(response.headers().firstValue("Idempotent-Replayed").orElse("")))
                .count(), "exactly one attempt created it");
    }

    @Test
    void deletingTheAccountAlsoForgetsItsIdempotencyKeys() throws Exception {
        var owner = UUID.randomUUID();
        assertEquals(201, postWith(EXPENSES, expenseBody("Mercado", "10.00", "2026-07-31", "FOOD"), owner.toString(),
                "Idempotency-Key", UUID.randomUUID().toString()).statusCode());
        assertEquals(1, countKeys(owner));

        assertEquals(204, send("DELETE", "/api/v1/internal/account-data", null, owner.toString()).statusCode());

        assertEquals(0, countKeys(owner));
    }

    // ---------- Expected version on update and delete ----------

    @Test
    void expenseUpdateAndDeleteHonourTheExpectedUpdatedAt() throws Exception {
        var created = post(EXPENSES, expenseBody("Mercado", "175.90", "2026-07-31", "FOOD"), USER);
        assertEquals(201, created.statusCode(), created.body());
        var id = extractId(created.body());
        var v1 = updatedAt(created.body());

        var updated = put(EXPENSES + "/" + id, expenseBody("Mercado maior", "200.00", "2026-07-31", "FOOD"),
                USER, "X-Expected-Updated-At", v1);
        assertEquals(200, updated.statusCode(), updated.body());
        var v2 = updatedAt(updated.body());
        assertTrue(!v2.equals(v1), "an update must move updatedAt: " + v1 + " -> " + v2);

        // Stale update and stale delete are both refused with the current state and change nothing.
        var staleUpdate = put(EXPENSES + "/" + id, expenseBody("Outra", "1.00", "2026-01-01", "OTHER"),
                USER, "X-Expected-Updated-At", v1);
        assertEquals(409, staleUpdate.statusCode(), staleUpdate.body());
        assertStale(staleUpdate, id, "Mercado maior", "200.00");
        var staleDelete = send("DELETE", EXPENSES + "/" + id, null, USER, "X-Expected-Updated-At", v1);
        assertEquals(409, staleDelete.statusCode(), staleDelete.body());
        assertStale(staleDelete, id, "Mercado maior", "200.00");

        // The current version goes through, in the same format the API printed and in an offset form.
        var afterOffset = put(EXPENSES + "/" + id, expenseBody("Mercado ainda maior", "250.00", "2026-07-31", "FOOD"),
                USER, "X-Expected-Updated-At", OffsetDateTime.parse(v2).withOffsetSameInstant(ZoneOffset.ofHours(-3)).toString());
        assertEquals(200, afterOffset.statusCode(), afterOffset.body());
        var v3 = updatedAt(afterOffset.body());
        var deleted = send("DELETE", EXPENSES + "/" + id, null, USER, "X-Expected-Updated-At", v3);
        assertEquals(204, deleted.statusCode(), deleted.body());
        assertEquals(404, get(EXPENSES + "/" + id, USER).statusCode());
        assertEquals(404, put(EXPENSES + "/" + id, expenseBody("X", "1.00", "2026-01-01", "FOOD"), USER,
                "X-Expected-Updated-At", v3).statusCode());
    }

    @Test
    void incomeUpdateAndDeleteHonourTheExpectedUpdatedAt() throws Exception {
        var created = post(INCOMES, incomeBody("Salario", "8000.00", "2026-07-05"), USER);
        assertEquals(201, created.statusCode(), created.body());
        var id = extractId(created.body());
        var v1 = updatedAt(created.body());

        var staleUpdate = put(INCOMES + "/" + id, incomeBody("Outro", "9000.00", "2026-07-05"), USER,
                "X-Expected-Updated-At", "2020-01-01T00:00:00Z");
        assertEquals(409, staleUpdate.statusCode(), staleUpdate.body());
        assertProblem(staleUpdate, "STALE_VERSION");
        var current = objectMapper.readTree(staleUpdate.body()).get("current");
        assertEquals("Salario", current.get("description").asText());
        assertEquals(v1, current.get("updatedAt").asText());

        var updated = put(INCOMES + "/" + id, incomeBody("Salario novo", "8100.00", "2026-07-05"), USER,
                "X-Expected-Updated-At", v1);
        assertEquals(200, updated.statusCode(), updated.body());
        var v2 = updatedAt(updated.body());

        var staleDelete = send("DELETE", INCOMES + "/" + id, null, USER, "X-Expected-Updated-At", v1);
        assertEquals(409, staleDelete.statusCode(), staleDelete.body());
        assertProblem(staleDelete, "STALE_VERSION");
        assertTrue(objectMapper.readTree(staleDelete.body()).get("current").get("description").asText()
                .equals("Salario novo"));
        assertEquals(200, get(INCOMES + "/" + id, USER).statusCode());

        var deleted = send("DELETE", INCOMES + "/" + id, null, USER, "X-Expected-Updated-At", v2);
        assertEquals(204, deleted.statusCode(), deleted.body());
        assertEquals(404, get(INCOMES + "/" + id, USER).statusCode());
    }

    @Test
    void withoutTheHeaderUpdateAndDeleteStayUnconditional() throws Exception {
        var created = post(EXPENSES, expenseBody("Mercado", "10.00", "2026-07-31", "FOOD"), USER);
        var id = extractId(created.body());
        var v1 = updatedAt(created.body());

        var first = put(EXPENSES + "/" + id, expenseBody("Primeira", "11.00", "2026-07-31", "FOOD"), USER);
        var second = put(EXPENSES + "/" + id, expenseBody("Segunda", "12.00", "2026-07-31", "FOOD"), USER);
        assertEquals(200, first.statusCode());
        assertEquals(200, second.statusCode(), "without the header an outdated client still overwrites, as before");
        assertTrue(second.body().contains("Segunda"));
        assertEquals(204, send("DELETE", EXPENSES + "/" + id, null, USER).statusCode());
        assertEquals(404, send("DELETE", EXPENSES + "/" + id, null, USER).statusCode());
        assertTrue(v1.length() > 10);

        var income = post(INCOMES, incomeBody("Salario", "100.00", "2026-07-05"), USER);
        var incomeId = extractId(income.body());
        assertEquals(200, put(INCOMES + "/" + incomeId, incomeBody("Salario 2", "200.00", "2026-07-05"), USER).statusCode());
        assertEquals(200, put(INCOMES + "/" + incomeId, incomeBody("Salario 3", "300.00", "2026-07-05"), USER).statusCode());
        assertEquals(204, send("DELETE", INCOMES + "/" + incomeId, null, USER).statusCode());
        assertEquals(404, send("DELETE", INCOMES + "/" + incomeId, null, USER).statusCode());
    }

    @Test
    void wrongOwnerWithExpectedVersionSeesNotFoundAndNotTheOtherUsersState() throws Exception {
        var created = post(EXPENSES, expenseBody("Mercado", "10.00", "2026-07-31", "FOOD"), USER);
        var id = extractId(created.body());
        var stale = put(EXPENSES + "/" + id, expenseBody("Invasao", "1.00", "2026-01-01", "FOOD"), OTHER_USER,
                "X-Expected-Updated-At", "2020-01-01T00:00:00Z");
        assertEquals(404, stale.statusCode(), stale.body());
        assertEquals(404, send("DELETE", EXPENSES + "/" + id, null, OTHER_USER, "X-Expected-Updated-At",
                "2020-01-01T00:00:00Z").statusCode());
        assertTrue(get(EXPENSES + "/" + id, USER).body().contains("Mercado"));
    }

    @Test
    void malformedExpectedUpdatedAtIsABadRequestAndWritesNothing() throws Exception {
        var created = post(EXPENSES, expenseBody("Mercado", "10.00", "2026-07-31", "FOOD"), USER);
        var id = extractId(created.body());
        var malformed = put(EXPENSES + "/" + id, expenseBody("Mercado", "11.00", "2026-07-31", "FOOD"), USER,
                "X-Expected-Updated-At", "31/07/2026 12:00");
        assertEquals(400, malformed.statusCode(), malformed.body());
        assertEquals(400, send("DELETE", EXPENSES + "/" + id, null, USER, "X-Expected-Updated-At", "ontem").statusCode());
        assertTrue(get(EXPENSES + "/" + id, USER).body().contains("10.00"));
    }

    @Test
    void versionComparisonToleratesExtraFractionalPrecisionBeyondMicroseconds() throws Exception {
        var created = post(INCOMES, incomeBody("Salario", "100.00", "2026-07-05"), USER);
        var id = extractId(created.body());
        var stored = jdbc.queryForObject("SELECT updated_at FROM incomes WHERE id = ?", java.sql.Timestamp.class,
                UUID.fromString(id)).toInstant();
        var apiValue = updatedAt(created.body());
        assertEquals(stored.truncatedTo(ChronoUnit.MICROS), OffsetDateTime.parse(apiValue).toInstant()
                .truncatedTo(ChronoUnit.MICROS), "the API prints the stored instant");

        var withNanos = OffsetDateTime.parse(apiValue).toInstant().truncatedTo(ChronoUnit.MICROS).plusNanos(999);
        var ok = put(INCOMES + "/" + id, incomeBody("Salario 2", "120.00", "2026-07-05"), USER,
                "X-Expected-Updated-At", withNanos.toString());
        assertEquals(200, ok.statusCode(), ok.body());
    }

    // ---------- Concurrent conditional writes (need a real PostgreSQL: row locks and READ COMMITTED) ----------

    @Test
    @EnabledIfEnvironmentVariable(named = "FC_TEST_PG_URL", matches = ".+")
    void concurrentExpenseUpdatesWithTheSameExpectedVersionLetOnlyOneWin() throws Exception {
        var created = post(EXPENSES, expenseBody("Mercado", "175.90", "2026-07-31", "FOOD"), USER);
        assertEquals(201, created.statusCode(), created.body());
        var id = extractId(created.body());
        var expected = updatedAt(created.body());

        List<HttpResponse<String>> responses;
        slowWritesOn("expenses");
        try {
            var first = putAsync(EXPENSES + "/" + id, expenseBody("Edicao A", "200.00", "2026-07-31", "FOOD"),
                    USER, "X-Expected-Updated-At", expected);
            Thread.sleep(150);
            var second = putAsync(EXPENSES + "/" + id, expenseBody("Edicao B", "250.00", "2026-07-31", "FOOD"),
                    USER, "X-Expected-Updated-At", expected);
            responses = List.of(first.join(), second.join());
        } finally {
            slowWritesOff("expenses");
        }

        assertEquals(1, responses.stream().filter(response -> response.statusCode() == 200).count(),
                "exactly one conditional update may pass: " + statuses(responses));
        assertEquals(1, responses.stream().filter(response -> response.statusCode() == 409).count(),
                "the second one must be refused: " + statuses(responses));
        var winner = responses.stream().filter(response -> response.statusCode() == 200).findFirst().orElseThrow();
        var conflict = responses.stream().filter(response -> response.statusCode() == 409).findFirst().orElseThrow();
        assertProblem(conflict, "STALE_VERSION");
        var current = objectMapper.readTree(conflict.body()).get("current");
        assertEquals(updatedAt(winner.body()), current.get("updatedAt").asText(), "the loser sees the winner's version");
        assertEquals(winner.body(), get(EXPENSES + "/" + id, USER).body(), "the winner's edit is the one that persists");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "FC_TEST_PG_URL", matches = ".+")
    void concurrentIncomeUpdatesWithTheSameExpectedVersionLetOnlyOneWin() throws Exception {
        var created = post(INCOMES, incomeBody("Salario", "8000.00", "2026-07-05"), USER);
        assertEquals(201, created.statusCode(), created.body());
        var id = extractId(created.body());
        var expected = updatedAt(created.body());

        List<HttpResponse<String>> responses;
        slowWritesOn("incomes");
        try {
            var first = putAsync(INCOMES + "/" + id, incomeBody("Edicao A", "8100.00", "2026-07-05"),
                    USER, "X-Expected-Updated-At", expected);
            Thread.sleep(150);
            var second = putAsync(INCOMES + "/" + id, incomeBody("Edicao B", "8200.00", "2026-07-05"),
                    USER, "X-Expected-Updated-At", expected);
            responses = List.of(first.join(), second.join());
        } finally {
            slowWritesOff("incomes");
        }

        assertEquals(1, responses.stream().filter(response -> response.statusCode() == 200).count(),
                "exactly one conditional update may pass: " + statuses(responses));
        assertEquals(1, responses.stream().filter(response -> response.statusCode() == 409).count(),
                "the second one must be refused: " + statuses(responses));
        var winner = responses.stream().filter(response -> response.statusCode() == 200).findFirst().orElseThrow();
        var conflict = responses.stream().filter(response -> response.statusCode() == 409).findFirst().orElseThrow();
        assertProblem(conflict, "STALE_VERSION");
        var current = objectMapper.readTree(conflict.body()).get("current");
        assertEquals(updatedAt(winner.body()), current.get("updatedAt").asText(), "the loser sees the winner's version");
        assertEquals(winner.body(), get(INCOMES + "/" + id, USER).body(), "the winner's edit is the one that persists");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "FC_TEST_PG_URL", matches = ".+")
    void concurrentExpenseDeletesWithTheSameExpectedVersionRemoveItOnceAndTheOtherSeesItGone() throws Exception {
        var created = post(EXPENSES, expenseBody("Mercado", "175.90", "2026-07-31", "FOOD"), USER);
        assertEquals(201, created.statusCode(), created.body());
        var id = extractId(created.body());
        var expected = updatedAt(created.body());

        List<HttpResponse<String>> responses;
        slowWritesOn("expenses");
        try {
            var first = deleteAsync(EXPENSES + "/" + id, USER, "X-Expected-Updated-At", expected);
            Thread.sleep(150);
            var second = deleteAsync(EXPENSES + "/" + id, USER, "X-Expected-Updated-At", expected);
            responses = List.of(first.join(), second.join());
        } finally {
            slowWritesOff("expenses");
        }

        assertEquals(1, responses.stream().filter(response -> response.statusCode() == 204).count(),
                "exactly one conditional delete may pass: " + statuses(responses));
        assertEquals(1, responses.stream().filter(response -> response.statusCode() == 404).count(),
                "the second one finds the expense already gone: " + statuses(responses));
        assertEquals(0, expenseRepository.count());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "FC_TEST_PG_URL", matches = ".+")
    void concurrentIncomeDeletesWithTheSameExpectedVersionRemoveItOnceAndTheOtherSeesItGone() throws Exception {
        var created = post(INCOMES, incomeBody("Salario", "8000.00", "2026-07-05"), USER);
        assertEquals(201, created.statusCode(), created.body());
        var id = extractId(created.body());
        var expected = updatedAt(created.body());

        List<HttpResponse<String>> responses;
        slowWritesOn("incomes");
        try {
            var first = deleteAsync(INCOMES + "/" + id, USER, "X-Expected-Updated-At", expected);
            Thread.sleep(150);
            var second = deleteAsync(INCOMES + "/" + id, USER, "X-Expected-Updated-At", expected);
            responses = List.of(first.join(), second.join());
        } finally {
            slowWritesOff("incomes");
        }

        assertEquals(1, responses.stream().filter(response -> response.statusCode() == 204).count(),
                "exactly one conditional delete may pass: " + statuses(responses));
        assertEquals(1, responses.stream().filter(response -> response.statusCode() == 404).count(),
                "the second one finds the income already gone: " + statuses(responses));
        assertEquals(0, incomeRepository.count());
    }

    // ---------- helpers ----------

    // Test-only database hook: makes the first writer hold its row lock long enough for the second request
    // to arrive while it is in flight. It touches nothing outside the disposable test database and is removed
    // at the end of each test.
    private void slowWritesOn(String table) throws Exception {
        try (var connection = DriverManager.getConnection(
                System.getenv("FC_TEST_PG_URL"), System.getenv("FC_TEST_PG_USER"), System.getenv("FC_TEST_PG_PASSWORD"));
             var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE OR REPLACE FUNCTION fc_test_slow_write() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN
                        PERFORM pg_sleep(0.8);
                        IF TG_OP = 'DELETE' THEN
                            RETURN OLD;
                        END IF;
                        RETURN NEW;
                    END $$""");
            statement.execute("CREATE TRIGGER fc_test_slow_write_row BEFORE UPDATE OR DELETE ON " + table
                    + " FOR EACH ROW EXECUTE FUNCTION fc_test_slow_write()");
        }
    }

    private void slowWritesOff(String table) throws Exception {
        try (var connection = DriverManager.getConnection(
                System.getenv("FC_TEST_PG_URL"), System.getenv("FC_TEST_PG_USER"), System.getenv("FC_TEST_PG_PASSWORD"));
             var statement = connection.createStatement()) {
            statement.execute("DROP TRIGGER IF EXISTS fc_test_slow_write_row ON " + table);
            statement.execute("DROP FUNCTION IF EXISTS fc_test_slow_write()");
        }
    }

    private static String statuses(List<HttpResponse<String>> responses) {
        return responses.stream().map(response -> response.statusCode() + " " + response.body()).toList().toString();
    }

    private void assertProblem(HttpResponse<String> response, String code) {
        assertTrue(response.headers().firstValue("content-type").orElse("").startsWith("application/problem+json"),
                response.headers().firstValue("content-type").orElse("") + " " + response.body());
        try {
            var problem = objectMapper.readTree(response.body());
            assertEquals(code, problem.get("code").asText(), response.body());
            assertTrue(problem.has("status") && problem.has("title") && problem.has("detail"), response.body());
        } catch (RuntimeException exception) {
            throw new AssertionError(response.body() + " " + exception, exception);
        }
    }

    private void assertStale(HttpResponse<String> response, String id, String description, String amount) {
        assertProblem(response, "STALE_VERSION");
        JsonNode problem = objectMapper.readTree(response.body());
        var current = problem.get("current");
        assertEquals(id, current.get("id").asText(), response.body());
        assertEquals(description, current.get("description").asText(), response.body());
        assertEquals(0, current.get("amount").decimalValue().compareTo(new java.math.BigDecimal(amount)), response.body());
    }

    private String updatedAt(String body) {
        return objectMapper.readTree(body).get("updatedAt").asText();
    }

    private long countKeys(UUID owner) {
        return jdbc.queryForObject("SELECT count(*) FROM finance_idempotency_keys WHERE owner_user_id = ?",
                Long.class, owner);
    }

    private static String expenseBody(String description, String amount, String date, String category) {
        return """
                {"description":"%s","amount":%s,"transactionDate":"%s","category":"%s"}
                """.formatted(description, amount, date, category);
    }

    private static String incomeBody(String description, String amount, String date) {
        return """
                {"description":"%s","amount":%s,"transactionDate":"%s"}
                """.formatted(description, amount, date);
    }

    private HttpResponse<String> get(String path, String userId) throws IOException, InterruptedException {
        return send("GET", path, null, userId);
    }

    private HttpResponse<String> post(String path, String body, String userId) throws IOException, InterruptedException {
        return send("POST", path, body, userId);
    }

    private HttpResponse<String> postWith(String path, String body, String userId, String header, String value)
            throws IOException, InterruptedException {
        return send("POST", path, body, userId, header, value);
    }

    private HttpResponse<String> put(String path, String body, String userId, String... headers)
            throws IOException, InterruptedException {
        return send("PUT", path, body, userId, headers);
    }

    private HttpResponse<String> send(String method, String path, String body, String userId, String... headers)
            throws IOException, InterruptedException {
        return httpClient.send(request(method, path, body, userId, headers), HttpResponse.BodyHandlers.ofString());
    }

    private CompletableFuture<HttpResponse<String>> postAsync(String path, String body, String userId, String... headers) {
        return httpClient.sendAsync(request("POST", path, body, userId, headers), HttpResponse.BodyHandlers.ofString());
    }

    private CompletableFuture<HttpResponse<String>> putAsync(String path, String body, String userId, String... headers) {
        return httpClient.sendAsync(request("PUT", path, body, userId, headers), HttpResponse.BodyHandlers.ofString());
    }

    private CompletableFuture<HttpResponse<String>> deleteAsync(String path, String userId, String... headers) {
        return httpClient.sendAsync(request("DELETE", path, null, userId, headers), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(String method, String path, String body, String userId, String... headers) {
        var builder = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + path))
                .header("X-Finance-Control-User-Id", userId);
        for (int index = 0; index + 1 < headers.length; index += 2) {
            builder.header(headers[index], headers[index + 1]);
        }
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body));
        }
        return builder.build();
    }

    private static String extractId(String body) {
        var matcher = java.util.regex.Pattern.compile("\"id\":\"([^\"]+)\"").matcher(body);
        assertTrue(matcher.find(), body);
        return matcher.group(1);
    }
}

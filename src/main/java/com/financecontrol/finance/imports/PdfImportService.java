package com.financecontrol.finance.imports;

import com.financecontrol.finance.contract.expense.ExpenseRequest;
import com.financecontrol.finance.contract.income.IncomeRequest;
import com.financecontrol.finance.domain.TransactionKind;
import com.financecontrol.finance.service.CategoryService;
import com.financecontrol.finance.service.ExpenseService;
import com.financecontrol.finance.service.IncomeService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static com.financecontrol.finance.imports.ImportContracts.*;
import static com.financecontrol.finance.imports.ImportDraftStore.*;

@Service
class PdfImportService {
    private final ImportDraftStore store;
    private final ImportComparison comparison;
    private final IncomeService incomes;
    private final ExpenseService expenses;
    private final CategoryService categories;
    private final Clock clock;
    private final JdbcTemplate jdbc;
    private final boolean postgres;

    PdfImportService(ImportDraftStore store, ImportComparison comparison, IncomeService incomes,
                     ExpenseService expenses, CategoryService categories, Clock clock, JdbcTemplate jdbc,
                     @Value("${spring.datasource.driver-class-name:org.postgresql.Driver}") String driver) {
        this.store = store;
        this.comparison = comparison;
        this.incomes = incomes;
        this.expenses = expenses;
        this.categories = categories;
        this.clock = clock;
        this.jdbc = jdbc;
        this.postgres = driver.equals("org.postgresql.Driver");
    }

    @Transactional
    public Draft start(UUID owner, DocumentKind kind, LocalDate periodEnd, String text) {
        var parsed = StatementParser.parse(text, kind, periodEnd);
        String key = ImportComparison.digest((kind + "\n" + periodEnd + "\n" + text)
                .getBytes(StandardCharsets.UTF_8));
        var items = parsed.entries().stream().map(entry -> new Item(UUID.randomUUID(), entry)).toList();
        return render(owner, store.createOrFind(owner, key, new Data(kind, parsed.unparsedRows(), items, null)));
    }

    @Transactional(readOnly = true)
    public Draft get(UUID owner, UUID id) {
        return render(owner, requireDraft(owner, id, false));
    }

    @Transactional
    public Draft edit(UUID owner, UUID id, UUID itemId, EditRequest request) {
        var draft = requireDraft(owner, id, true);
        if (draft.data().receipt() != null) {
            throw new ImportException(HttpStatus.CONFLICT, "IMPORT_CONFIRMED", "This import is already confirmed.");
        }
        var current = render(owner, draft).items().stream().filter(item -> item.id().equals(itemId)).findFirst()
                .orElseThrow(PdfImportService::notFound);
        if (!current.reviewToken().equals(request.reviewToken())) {
            throw changed(List.of(itemId));
        }
        var entry = validatedEntry(owner, request.entry());
        var items = draft.data().items().stream()
                .map(item -> item.id().equals(itemId) ? new Item(itemId, entry) : item).toList();
        var updated = new Data(draft.data().kind(), draft.data().unparsedRows(), items, null);
        store.update(draft, updated, draft.expiresAt());
        return render(owner, new Stored(id, draft.expiresAt(), updated));
    }

    @Transactional
    public Receipt confirm(UUID owner, UUID id, ConfirmRequest request) {
        var draft = requireDraft(owner, id, true);
        if (draft.data().receipt() != null) {
            return draft.data().receipt();
        }

        // Protect the comparison through commit, including against writes from the regular ledger APIs.
        if (postgres) {
            try {
                jdbc.execute("LOCK TABLE expenses, incomes IN SHARE ROW EXCLUSIVE MODE NOWAIT");
            } catch (DataAccessException exception) {
                if (!lockUnavailable(exception)) {
                    throw exception;
                }
                throw new ImportException(HttpStatus.CONFLICT, "LEDGER_BUSY",
                        "The ledger is being updated. Try again shortly.");
            }
        }

        Map<UUID, Choice> choices = new HashMap<>();
        for (var choice : request.choices()) {
            if (choices.putIfAbsent(choice.itemId(), choice) != null) {
                throw incomplete();
            }
        }
        var items = render(owner, draft).items();
        if (items.size() != choices.size() || items.stream().anyMatch(item -> !choices.containsKey(item.id()))) {
            throw incomplete();
        }
        var changed = items.stream().filter(item -> !item.reviewToken().equals(choices.get(item.id()).reviewToken()))
                .map(ReviewItem::id).toList();
        if (!changed.isEmpty()) {
            throw changed(changed);
        }

        // The ledger is read once, before any write of this confirmation, so the count of equal rows
        // does not depend on when each choice happens to be saved. The rows the user chose to import
        // are then matched one to one against those existing copies: a copy already in the ledger
        // absorbs at most one file row, and every row beyond that is saved as a genuine new one.
        var existing = new HashMap<ImportComparison.Key, Long>();
        var saved = new ArrayList<SavedEntry>();
        for (var item : items) {
            if (choices.get(item.id()).decision() != Decision.IMPORT) {
                continue;
            }
            var key = ImportComparison.key(item.entry());
            long copies = existing.computeIfAbsent(key, ignored -> comparison.existingCopies(owner, item.entry()));
            if (copies > 0) {
                existing.put(key, copies - 1);
                continue;
            }
            saved.add(save(owner, item));
        }
        // The review is complete, so the counter is what the user chose to skip plus what was already
        // in the ledger and was therefore not saved again.
        var receipt = new Receipt(clock.instant(), List.copyOf(saved), items.size() - saved.size());
        store.update(draft, new Data(draft.data().kind(), draft.data().unparsedRows(), List.of(), receipt),
                Instant.parse("9999-12-31T00:00:00Z"));
        return receipt;
    }

    // PostgreSQL reports LOCK ... NOWAIT as SQL state 55P03, which Spring may surface as an uncategorized DataAccessException.
    private static boolean lockUnavailable(DataAccessException exception) {
        if (exception instanceof CannotAcquireLockException) {
            return true;
        }
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && "55P03".equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    private SavedEntry save(UUID owner, ReviewItem item) {
        var entry = item.entry();
        var amount = BigDecimal.valueOf(entry.amountCents(), 2);
        var transactionId = switch (entry.kind()) {
            case INCOME -> incomes.create(owner, new IncomeRequest(entry.description(), amount,
                    entry.transactionDate())).id();
            case EXPENSE -> expenses.create(owner, new ExpenseRequest(entry.description(), amount,
                    entry.transactionDate(), entry.category())).id();
        };
        return new SavedEntry(item.id(), transactionId, entry.kind());
    }

    private Entry validatedEntry(UUID owner, Entry entry) {
        if (entry.transactionDate().getYear() < 1900 || entry.transactionDate().getYear() > 9999
                || entry.description().codePoints().anyMatch(Character::isISOControl)) {
            throw new ImportException(HttpStatus.BAD_REQUEST, "INVALID_IMPORT_ITEM", "The date or description is invalid.");
        }
        var category = entry.kind() == TransactionKind.EXPENSE ? categories.requireCategory(owner, entry.category()) : null;
        return new Entry(entry.kind(), entry.transactionDate(), entry.description().strip(), entry.amountCents(), category);
    }

    private Draft render(UUID owner, Stored draft) {
        var data = draft.data();
        if (data.receipt() != null) {
            return new Draft(draft.id(), data.kind(), Status.CONFIRMED, null, data.unparsedRows(), List.of(), data.receipt());
        }
        return new Draft(draft.id(), data.kind(), Status.REVIEW, draft.expiresAt(), data.unparsedRows(),
                comparison.compare(owner, data.items()), null);
    }

    private Stored requireDraft(UUID owner, UUID id, boolean lock) {
        return store.find(owner, id, lock).orElseThrow(PdfImportService::notFound);
    }

    private static ImportException notFound() {
        return new ImportException(HttpStatus.NOT_FOUND, "IMPORT_NOT_FOUND", "The import or item is unavailable.");
    }

    private static ImportException incomplete() {
        return new ImportException(HttpStatus.BAD_REQUEST, "IMPORT_DECISIONS_REQUIRED",
                "Send exactly one decision for each item.");
    }

    private static ImportException changed(List<UUID> itemIds) {
        return new ImportException(HttpStatus.CONFLICT, "IMPORT_REVIEW_CHANGED",
                "Refresh the import and review the changed items.", itemIds);
    }
}

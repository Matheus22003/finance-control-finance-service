package com.financecontrol.finance.imports;

import com.financecontrol.finance.domain.TransactionKind;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import static com.financecontrol.finance.imports.ImportContracts.*;

/**
 * Reads the rows of a Brazilian bank or payment statement in text PDFs.
 *
 * <p>Two layouts are handled. A single amount per row, where the direction comes from a C/D mark,
 * a sign or a word after the value. And the value plus balance layout, where each row prints the
 * transaction amount and then the running balance, so the balance must never become a transaction.
 *
 * <p>Long descriptions wrap over several lines. In the value plus balance layout the date is printed
 * on its own line with description fragments above and below it, so each fragment is given to the
 * nearest dated row that has no description on its line, and never to two rows at once.
 */
final class StatementParser {
    private static final Pattern DATE =
            Pattern.compile("^([0-9]{1,2})[/-]([0-9]{1,2})(?:[/-]([0-9]{4}))?(?=\\s)\\s*(.*)$");
    private static final String MONEY = "(?:[0-9]{1,3}(?:\\.[0-9]{3})+|[0-9]+),[0-9]{2}";
    private static final Pattern AMOUNT = Pattern.compile(
            "(?<!\\S)([-+−])?\\s*(?:R\\$\\s*)?([-+−])?\\s*(" + MONEY + ")\\s*([CD+−-])?"
                    + "(?:\\s+(?iu:entrada|cr[eé]dito|recebido|sa[ií]da|d[eé]bito|enviado|pagamento))?\\s*$");
    // Every money value in a row, including rows that carry a transaction value and a running balance.
    private static final Pattern MONEY_SPAN = Pattern.compile(
            "(?<![0-9.,])([-+−])?\\s*(?:R\\$\\s*)?([-+−])?\\s*(" + MONEY + ")(?![0-9,])");
    // A statement declaring both columns prints the transaction value and the balance side by side.
    private static final Pattern BALANCE_COLUMN = Pattern.compile("(?iu)valor[^\\n]*\\bsaldo\\b");
    private static final Pattern SALDO_WORD = Pattern.compile("(?iu)\\bsaldo\\b");
    private static final Pattern EXTRA_AMOUNT = Pattern.compile("(?<![0-9])" + MONEY + "(?![0-9])");
    // Operation identifiers are long digit runs that would only make the description unreadable.
    private static final Pattern OPERATION_ID = Pattern.compile("(?<![0-9])[0-9]{6,}(?![0-9])");
    // Mercado Pago statements label the direction in words after the amount instead of a C/D mark.
    private static final Pattern DIRECTION_WORD = Pattern.compile(
            "(?iu)\\b(entrada|cr[eé]dito|recebido|sa[ií]da|d[eé]bito|enviado|pagamento)\\b\\s*$");
    private static final Pattern SUMMARY = Pattern.compile(
            "(?iu)^(?:saldo|totais?|subtotal|limite|pagamento (?:da )?fatura)(?:\\b|$)");
    private static final Pattern HEADER_ROW = Pattern.compile("(?iu)\\b(?:data|descri|valor|saldo)\\b");
    private static final Pattern PAGE_MARK = Pattern.compile("^[0-9/\\s]+$");

    private StatementParser() {}

    record Parsed(List<Entry> entries, int unparsedRows) {}

    /** One extracted text line, keeping whether it started at column zero. */
    private record Line(boolean indented, String text) {}

    private record Money(int start, int end, String sign, String value) {}

    /** A dated row while its wrapped description lines are still being collected. */
    private static final class Record {
        final Money money;
        final TransactionKind direction;
        final LocalDate date;
        final List<String> above = new ArrayList<>();
        final List<String> below = new ArrayList<>();
        String own = "";

        Record(Money money, TransactionKind direction, LocalDate date) {
            this.money = money;
            this.direction = direction;
            this.date = date;
        }

        boolean needsText() { return own.isEmpty(); }

        String description() {
            var parts = new ArrayList<>(above);
            parts.add(own);
            parts.addAll(below);
            return clean(String.join(" ", parts));
        }
    }

    static Parsed parse(String text, DocumentKind kind, LocalDate periodEnd) {
        if (kind == DocumentKind.CARD_BILL && CardBillParser.supports(text)) {
            return CardBillParser.parse(text, periodEnd);
        }
        var lines = lines(text);
        boolean balanceLayout = BALANCE_COLUMN.matcher(text).find();

        var indexes = new ArrayList<Integer>();
        var records = new ArrayList<Record>();
        var failed = new ArrayList<Boolean>();
        int saldoColumn = -1;
        for (int index = 0; index < lines.size(); index++) {
            if (!DATE.matcher(lines.get(index).text()).matches()) {
                saldoColumn = saldoColumn(lines.get(index).text(), saldoColumn);
                continue;
            }
            indexes.add(index);
            Record record = null;
            boolean unreadable = false;
            try {
                record = header(lines.get(index).text(), kind, periodEnd, balanceLayout, saldoColumn);
            } catch (DateTimeException | ArithmeticException exception) {
                unreadable = true;
            }
            records.add(record);
            failed.add(record == null && unreadable);
        }

        // Each wrapped description line goes to the nearest dated row still missing its description.
        for (int index = 0; index < lines.size(); index++) {
            if (indexes.contains(index) || !candidate(lines.get(index))) {
                continue;
            }
            int position = insertion(indexes, index);
            int previous = position - 1;
            int next = position;
            boolean previousNeeds = previous >= 0 && records.get(previous) != null && records.get(previous).needsText();
            boolean nextNeeds = next < records.size() && records.get(next) != null && records.get(next).needsText();
            if (!previousNeeds && !nextNeeds) {
                continue;
            }
            boolean toPrevious = previousNeeds && (!nextNeeds
                    || index - indexes.get(previous) <= indexes.get(next) - index);
            int target = toPrevious ? previous : next;
            var record = records.get(target);
            if (toPrevious) {
                record.below.add(0, lines.get(index).text());
            } else {
                record.above.add(lines.get(index).text());
            }
        }

        var entries = new ArrayList<Entry>();
        int unparsed = 0;
        for (int position = 0; position < records.size(); position++) {
            var record = records.get(position);
            if (record == null) {
                if (failed.get(position)) {
                    unparsed++;
                }
                continue;
            }
            var description = record.description();
            if (description.isBlank() || description.length() > 200
                    || EXTRA_AMOUNT.matcher(description).find()
                    || description.matches("(?iu).*\\b(?:USD|EUR|GBP|US\\$)\\b.*")
                    || description.codePoints().anyMatch(Character::isISOControl)) {
                unparsed++;
                continue;
            }
            long cents;
            try {
                cents = new BigDecimal(record.money.value().replace(".", "").replace(',', '.'))
                        .movePointRight(2).longValueExact();
            } catch (ArithmeticException exception) {
                unparsed++;
                continue;
            }
            if (cents < 1 || cents > 999_999_999_999L || record.direction == null) {
                unparsed++;
                continue;
            }
            entries.add(new Entry(record.direction, record.date, description, cents,
                    record.direction == TransactionKind.EXPENSE ? "OTHER" : null));
        }

        if (entries.isEmpty() || entries.size() > 500) {
            throw new ImportException(HttpStatus.UNPROCESSABLE_ENTITY, "PDF_NO_SUPPORTED_ROWS",
                    "Use a text PDF with 1 to 500 supported BRL transactions.");
        }
        return new Parsed(List.copyOf(entries), unparsed);
    }

    /** Position after the last dated row that comes before {@code index}. */
    private static int insertion(List<Integer> indexes, int index) {
        int low = 0;
        int high = indexes.size();
        while (low < high) {
            int middle = (low + high) / 2;
            if (indexes.get(middle) < index) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }

    /** Reads date, amount and direction of a dated row. Returns null for rows that are only summaries. */
    private static Record header(String text, DocumentKind kind, LocalDate periodEnd, boolean balanceLayout,
                                 int saldoColumn) {
        var date = DATE.matcher(text);
        if (!date.matches()) {
            return null;
        }
        var payload = date.group(4);
        if (SUMMARY.matcher(payload).find()) {
            return null;
        }

        var spans = spans(payload);
        Money money;
        TransactionKind direction;
        if (balanceLayout && spans.size() >= 2) {
            // The amount is the second to last value; the balance always closes the row and is ignored.
            money = spans.get(spans.size() - 2);
            if (!payload.substring(spans.getLast().end()).isBlank()) {
                return null;
            }
            direction = signed(money.sign());
        } else if (saldoColumn >= 0 && spans.size() == 1 && isSaldoOnly(text, payload, spans.getFirst(), saldoColumn)) {
            // A row with no text of its own whose only amount sits in the balance column is the day's
            // closing balance, not a movement. The Itau statement prints one per day.
            return null;
        } else {
            var amount = AMOUNT.matcher(payload);
            if (!amount.find()) {
                return null;
            }
            money = new Money(amount.start(), amount.end(),
                    amount.group(1) != null ? amount.group(1) : amount.group(2), amount.group(3));
            direction = direction(kind, amount.group(1), amount.group(2), amount.group(4), payload);
            if (direction == null && saldoColumn >= 0) {
                // The statement prints a Valor and a Saldo column, so a plain amount in the value column
                // is a credit and a minus makes it a debit, exactly as in the two column layout.
                direction = signed(money.sign());
            }
        }

        var record = new Record(money, direction, date(date.group(1), date.group(2), date.group(3), periodEnd));
        record.own = clean(payload.substring(0, money.start()));
        return record;
    }

    /** Column of the word {@code saldo} in a statement header, kept from the previous page when absent. */
    private static int saldoColumn(String text, int previous) {
        if (!BALANCE_COLUMN.matcher(text).find()) {
            return previous;
        }
        var word = SALDO_WORD.matcher(text);
        return word.find() ? word.start() : previous;
    }

    /** True when the row has no description of its own and its amount ends in the balance column. */
    private static boolean isSaldoOnly(String text, String payload, Money money, int saldoColumn) {
        if (!clean(payload.substring(0, money.start())).isEmpty()) {
            return false;
        }
        int end = text.length() - payload.length() + money.end();
        return end >= saldoColumn;
    }

    private static boolean candidate(Line line) {
        if (!line.indented() || DATE.matcher(line.text()).matches() || MONEY_SPAN.matcher(line.text()).find()) {
            return false;
        }
        return !PAGE_MARK.matcher(line.text()).matches()
                && !HEADER_ROW.matcher(line.text()).find()
                && !SUMMARY.matcher(line.text()).find();
    }

    private static String clean(String value) {
        var joined = value.replaceAll("\\s+", " ").strip();
        return OPERATION_ID.matcher(joined).replaceAll(" ").replaceAll("\\s+", " ").strip();
    }

    private static List<Line> lines(String text) {
        var lines = new ArrayList<Line>();
        for (String raw : text.split("[\\r\\n\\f]+")) {
            var stripped = raw.replace('\u00a0', ' ');
            lines.add(new Line(Character.isWhitespace(stripped.isEmpty() ? ' ' : stripped.charAt(0)),
                    stripped.strip()));
        }
        return lines;
    }

    private static List<Money> spans(String payload) {
        var spans = new ArrayList<Money>();
        var matcher = MONEY_SPAN.matcher(payload);
        while (matcher.find()) {
            spans.add(new Money(matcher.start(), matcher.end(),
                    matcher.group(1) != null ? matcher.group(1) : matcher.group(2), matcher.group(3)));
        }
        return spans;
    }

    // In a value plus balance statement the debit carries a minus and a credit carries no sign.
    private static TransactionKind signed(String sign) {
        if (sign == null || sign.isEmpty()) {
            return TransactionKind.INCOME;
        }
        return switch (sign) {
            case "+" -> TransactionKind.INCOME;
            case "-", "−" -> TransactionKind.EXPENSE;
            default -> null;
        };
    }

    private static LocalDate date(String day, String month, String year, LocalDate periodEnd) {
        int d = Integer.parseInt(day);
        int m = Integer.parseInt(month);
        if (year != null) {
            return LocalDate.of(Integer.parseInt(year), m, d);
        }
        if (periodEnd == null) {
            throw new DateTimeException("Missing statement end date.");
        }
        int inferredYear = periodEnd.getYear() - (m > periodEnd.getMonthValue() ? 1 : 0);
        var date = LocalDate.of(inferredYear, m, d);
        if (date.isAfter(periodEnd) || date.isBefore(periodEnd.minusDays(62))) {
            throw new DateTimeException("Date outside the statement period.");
        }
        return date;
    }

    private static TransactionKind direction(DocumentKind kind, String prefix, String inner, String suffix,
                                             String payload) {
        var sign = "";
        for (String mark : Arrays.asList(prefix, inner, suffix)) {
            if (mark != null) {
                if (!sign.isEmpty()) {
                    return null;
                }
                sign = mark.toUpperCase(Locale.ROOT);
            }
        }
        if (sign.isEmpty()) {
            var word = DIRECTION_WORD.matcher(payload);
            if (word.find()) {
                return switch (word.group(1).toLowerCase(Locale.ROOT)) {
                    case "entrada", "crédito", "credito", "recebido" -> TransactionKind.INCOME;
                    case "saída", "saida", "débito", "debito", "enviado", "pagamento" -> TransactionKind.EXPENSE;
                    default -> null;
                };
            }
        }
        return switch (sign) {
            case "C" -> TransactionKind.INCOME;
            case "D" -> TransactionKind.EXPENSE;
            case "+" -> kind == DocumentKind.STATEMENT ? TransactionKind.INCOME : TransactionKind.EXPENSE;
            case "-", "−" -> kind == DocumentKind.STATEMENT ? TransactionKind.EXPENSE : TransactionKind.INCOME;
            default -> kind == DocumentKind.CARD_BILL ? TransactionKind.EXPENSE : null;
        };
    }
}

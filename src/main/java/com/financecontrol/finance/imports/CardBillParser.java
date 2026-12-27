package com.financecontrol.finance.imports;

import com.financecontrol.finance.domain.TransactionKind;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static com.financecontrol.finance.imports.ImportContracts.*;

/**
 * Reads the "Detalhamento da Fatura" layout of Brazilian card bills: the same detail area printed
 * in two columns side by side, with sections per card ("Pagamento e Demais Créditos",
 * "Parcelamentos", "Despesas"), amount without a sign for purchases and with a minus for payments,
 * credits and refunds, an installment column printed as dd/dd, a dollar column and a dollar IOF row
 * without a date.
 *
 * <p>The extraction tool joins both columns into one text line, so a line may hold one row, two
 * rows or a row plus a section title. Rows are therefore found by their date instead of by line,
 * and a date is only a row start when a description follows it, which keeps the installment column
 * from becoming a row.
 *
 * <p>Rows printed without a date (the IOF of a dollar purchase) inherit the date of the last dated row.
 * Integrity is proven against the invoice itself: the imported sums must equal the "Resumo da Fatura"
 * totals, otherwise the import fails instead of bringing partial numbers.
 */
final class CardBillParser {
    // Printed column header of the detail area; it is what identifies this layout.
    private static final Pattern LAYOUT = Pattern.compile("(?iu)compra\\s+data\\s+descri");
    private static final Pattern SUMMARY_START = Pattern.compile("(?iu)resumo da fatura");
    private static final Pattern IOF = Pattern.compile("(?iu)iof\\s+despesa\\s+no\\s+exterior");
    private static final Pattern DATE = Pattern.compile(
            "(?<![0-9/])([0-9]{1,2})/([0-9]{1,2})(?![0-9/])");
    private static final String MONEY = "(?:[0-9]{1,3}(?:\\.[0-9]{3})+|[0-9]+),[0-9]{2}";
    private static final Pattern TAIL_MONEY = Pattern.compile("(?<![0-9.,])(-?)\\s*(" + MONEY + ")\\s*$");
    private static final Pattern FIRST_MONEY = Pattern.compile("(?<![0-9.,])(-?)\\s*(" + MONEY + ")(?![0-9,])");
    private static final Pattern TAIL_PARCELA = Pattern.compile("(?<![0-9/])([0-9]{1,2}/[0-9]{1,2})\\s*$");
    private static final Pattern EXTRA_MONEY = Pattern.compile("(?<![0-9])" + MONEY + "(?![0-9])");
    private static final Pattern CURRENCY = Pattern.compile("(?iu).*\\b(?:USD|EUR|GBP|US\\$|R\\$)\\b.*");
    private static final Pattern LETTER = Pattern.compile("\\p{L}");
    private static final Pattern WORDS = Pattern.compile("\\p{L}{2,}");
    private static final Pattern OPERATION_ID = Pattern.compile("(?<![0-9])[0-9]{6,}(?![0-9])");
    // The invoice prints its due date in full, which fixes the year of the dash-less rows.
    private static final Pattern DUE = Pattern.compile(
            "(?iu)vencimento[\\s\\S]{0,160}?([0-9]{2})/([0-9]{2})/([0-9]{4})");
    // "compras e pagamentos realizados até 22/12.": no purchase is dated after this day.
    private static final Pattern CLOSING = Pattern.compile(
            "(?iu)realizados? at[eé][^0-9]{0,20}([0-9]{1,2})/([0-9]{1,2})");

    private CardBillParser() {}

    static boolean supports(String text) {
        return LAYOUT.matcher(text).find();
    }

    static StatementParser.Parsed parse(String text, LocalDate periodEnd) {
        var raws = raws(text);
        var closing = closing(text, periodEnd);
        var anchor = closing != null ? closing : periodEnd;
        int start = -1;
        int end = raws.size();
        for (int index = 0; index < raws.size(); index++) {
            var stripped = raws.get(index).strip();
            if (start < 0 && LAYOUT.matcher(stripped).find()) {
                start = index;
            } else if (start >= 0 && SUMMARY_START.matcher(stripped).find()) {
                end = index;
                break;
            }
        }
        if (start < 0) {
            throw noRows();
        }
        var rows = new ArrayList<Row>();
        int unparsed = 0;
        LocalDate lastDate = null;
        LocalDate lastDollar = null;
        for (String raw : raws.subList(start, end)) {
            var candidates = candidates(raw);
            for (int position = 0; position < candidates.size(); position++) {
                var candidate = candidates.get(position);
                // A row runs until the next row starts: the installment column prints dd/dd too, so the
                // cut can only be made where a date is followed by a description.
                int boundary = position + 1 < candidates.size() ? candidates.get(position + 1).start : raw.length();
                var slice = raw.substring(candidate.start, boundary);
                var row = row(slice, candidate.day, candidate.month, anchor);
                if (row == null) {
                    unparsed++;
                    continue;
                }
                rows.add(row);
                lastDate = row.date();
                if (row.dollar()) {
                    lastDollar = row.date();
                }
            }
            if (IOF.matcher(raw).find()) {
                var iof = iofRow(raw, lastDollar != null ? lastDollar : lastDate);
                if (iof == null) {
                    unparsed++;
                } else {
                    rows.add(iof);
                }
            }
        }

        verifyTotals(text, rows);

        var entries = new ArrayList<Entry>();
        for (var row : rows) {
            entries.add(new Entry(row.kind(), row.date(), row.description(), row.cents(),
                    row.kind() == TransactionKind.EXPENSE ? "OTHER" : null));
        }
        if (entries.isEmpty() || entries.size() > 500) {
            throw noRows();
        }
        return new StatementParser.Parsed(List.copyOf(entries), unparsed);
    }

    private static final class Row {
        private final TransactionKind kind;
        private final LocalDate date;
        private final String description;
        private final long cents;
        private final boolean dollar;

        private Row(TransactionKind kind, LocalDate date, String description, long cents, boolean dollar) {
            this.kind = kind;
            this.date = date;
            this.description = description;
            this.cents = cents;
            this.dollar = dollar;
        }

        TransactionKind kind() { return kind; }

        LocalDate date() { return date; }

        String description() { return description; }

        long cents() { return cents; }

        /** True when the row also prints the dollar value of the purchase. */
        boolean dollar() { return dollar; }
    }

    private record DateAt(int start, int end, int day, int month) {}

    /** A date that starts a row: a description must follow it before the next date. */
    private static List<DateAt> candidates(String raw) {
        var dates = new ArrayList<DateAt>();
        var matcher = DATE.matcher(raw);
        while (matcher.find()) {
            dates.add(new DateAt(matcher.start(), matcher.end(),
                    Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2))));
        }
        var candidates = new ArrayList<DateAt>();
        for (int index = 0; index < dates.size(); index++) {
            var date = dates.get(index);
            int until = index + 1 < dates.size() ? dates.get(index + 1).start : raw.length();
            var after = raw.substring(date.end, until);
            // The installment column also prints dd/dd, so a date only starts a row when a description
            // comes before the first amount; the text of the other column is never in that place.
            var firstMoney = FIRST_MONEY.matcher(after);
            int words = firstMoney.find() ? firstMoney.start() : after.length();
            boolean described = LETTER.matcher(after.substring(0, words)).find()
                    && WORDS.matcher(after.substring(0, words)).find();
            if (described) {
                candidates.add(date);
            }
        }
        return candidates;
    }

    private static Row row(String slice, int day, int month, LocalDate anchor) {
        var date = DATE.matcher(slice);
        if (!date.lookingAt()) {
            return null;
        }
        String rest = slice.substring(date.end());
        var money = FIRST_MONEY.matcher(rest);
        if (!money.find()) {
            return null;
        }
        // The amount sits in the R$ column, so what comes before it is the description and the
        // installment, and anything printed after it belongs to the other column or to US$.
        String before = rest.substring(0, money.start());
        String parcela = null;
        var installment = TAIL_PARCELA.matcher(before);
        if (installment.find()) {
            parcela = installment.group(1);
            before = before.substring(0, installment.start());
        }
        String description = clean(before);
        if (description.isEmpty() || description.length() > 200
                || EXTRA_MONEY.matcher(description).find() || CURRENCY.matcher(description).matches()
                || description.codePoints().anyMatch(Character::isISOControl)) {
            return null;
        }
        if (parcela != null) {
            description = description + " (Parcela " + parcela + ")";
        }
        Long cents = cents(money.group(1) + money.group(2));
        if (cents == null || cents == 0) {
            return null;
        }
        // A second amount right after the reais value is the dollar column of the same purchase; a
        // later amount belongs to the other column of the page.
        String after = rest.substring(money.end());
        var next = EXTRA_MONEY.matcher(after);
        boolean dollar = next.find() && !LETTER.matcher(after.substring(0, next.start())).find();
        LocalDate transactionDate;
        try {
            transactionDate = date(day, month, anchor);
        } catch (DateTimeException exception) {
            return null;
        }
        return new Row(cents < 0 ? TransactionKind.INCOME : TransactionKind.EXPENSE, transactionDate,
                description, Math.abs(cents), dollar);
    }

    /** The IOF of a dollar purchase prints no date, so it takes the date of the dollar purchase before it. */
    private static Row iofRow(String raw, LocalDate lastDate) {
        var matcher = IOF.matcher(raw);
        if (!matcher.find()) {
            return null;
        }
        String rest = raw.substring(matcher.end());
        var money = TAIL_MONEY.matcher(rest);
        if (!money.find()) {
            return null;
        }
        Long cents = cents(money.group(1) + money.group(2));
        if (cents == null || cents == 0) {
            return null;
        }
        if (lastDate == null) {
            return null;
        }
        return new Row(TransactionKind.EXPENSE, lastDate, "IOF DESPESA NO EXTERIOR", Math.abs(cents), false);
    }

    private static Long cents(String value) {
        try {
            return new BigDecimal(value.replace(".", "").replace(",", ".")).movePointRight(2).longValueExact();
        } catch (ArithmeticException exception) {
            return null;
        }
    }

    private static LocalDate date(int day, int month, LocalDate anchor) {
        if (anchor == null) {
            throw new DateTimeException("Missing invoice date.");
        }
        // The printed date has no year and a purchase is never dated after the closing day, so the latest
        // year that keeps it before the closing wins. A date past it can only be from the cycle before.
        LocalDate best = null;
        for (int year = anchor.getYear() - 1; year <= anchor.getYear() + 1; year++) {
            var candidate = LocalDate.of(year, month, day);
            if (!candidate.isAfter(anchor) && (best == null || candidate.isAfter(best))) {
                best = candidate;
            }
        }
        if (best != null) {
            return best;
        }
        return LocalDate.of(anchor.getYear(), month, day);
    }

    /**
     * Last day covered by the invoice: the printed closing day ("realizados até dd/mm") dated by the
     * printed due date, else the due date itself, else the statement end sent by the client.
     */
    private static LocalDate closing(String text, LocalDate periodEnd) {
        var due = due(text);
        var closing = CLOSING.matcher(text);
        if (!closing.find()) {
            return due != null ? due : periodEnd;
        }
        int day = Integer.parseInt(closing.group(1));
        int month = Integer.parseInt(closing.group(2));
        LocalDate reference = due != null ? due : periodEnd;
        if (reference == null) {
            return null;
        }
        int year = reference.getYear() - (month > reference.getMonthValue() ? 1 : 0);
        try {
            return LocalDate.of(year, month, day);
        } catch (DateTimeException exception) {
            return due;
        }
    }

    /** Due date printed in full on the invoice header. */
    private static LocalDate due(String text) {
        var matcher = DUE.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        return fullDate(matcher.group(1), matcher.group(2), matcher.group(3));
    }

    private static LocalDate fullDate(String day, String month, String year) {
        try {
            return LocalDate.of(Integer.parseInt(year), Integer.parseInt(month), Integer.parseInt(day));
        } catch (DateTimeException exception) {
            return null;
        }
    }

    /** Fails the import when the rows do not add up to the totals printed by the invoice itself. */
    private static void verifyTotals(String text, List<Row> rows) {
        Long previous = summary(text, "(?iu)saldo anterior");
        Long brazil = summary(text, "(?iu)\\(\\+\\)\\s*total despesas/d[eé]bitos no brasil");
        Long abroad = summary(text, "(?iu)\\(\\+\\)\\s*total despesas/d[eé]bitos no exterior");
        Long payments = summary(text, "(?iu)\\(-\\)\\s*total de pagamentos");
        Long credits = summary(text, "(?iu)\\(-\\)\\s*total de cr[eé]ditos");
        Long total = summary(text, "(?iu)\\(=\\)\\s*saldo desta fatura");
        if (previous == null || brazil == null || abroad == null || payments == null || credits == null
                || total == null) {
            return;
        }
        long expenses = 0;
        long incomes = 0;
        for (var row : rows) {
            if (row.kind() == TransactionKind.EXPENSE) {
                expenses += row.cents();
            } else {
                incomes += row.cents();
            }
        }
        boolean consistent = expenses == brazil + abroad && incomes == payments + credits
                && previous + brazil + abroad - payments - credits == total;
        if (!consistent) {
            throw new ImportException(HttpStatus.UNPROCESSABLE_ENTITY, "PDF_TOTAL_MISMATCH",
                    "The invoice totals do not match the transactions read.");
        }
    }

    /** First amount printed after the label on its line, or null when the label is absent. */
    private static Long summary(String text, String label) {
        var matcher = Pattern.compile(label + "[^\\n]*?(-?)(" + MONEY + ")(?![0-9])").matcher(text);
        if (!matcher.find()) {
            return null;
        }
        return cents(matcher.group(1) + matcher.group(2));
    }

    private static List<String> raws(String text) {
        var raws = new ArrayList<String>();
        for (String raw : text.split("[\\r\\n\\f]+")) {
            raws.add(raw.replace('\u00a0', ' '));
        }
        return raws;
    }

    private static String clean(String value) {
        var joined = value.replaceAll("\\s+", " ").strip();
        return OPERATION_ID.matcher(joined).replaceAll(" ").replaceAll("\\s+", " ").strip();
    }

    private static ImportException noRows() {
        return new ImportException(HttpStatus.UNPROCESSABLE_ENTITY, "PDF_NO_SUPPORTED_ROWS",
                "Use a text PDF with 1 to 500 supported BRL transactions.");
    }
}

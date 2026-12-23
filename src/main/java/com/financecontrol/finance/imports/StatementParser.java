package com.financecontrol.finance.imports;

import com.financecontrol.finance.domain.TransactionKind;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import static com.financecontrol.finance.imports.ImportContracts.*;

final class StatementParser {
    private static final Pattern DATE = Pattern.compile("^([0-9]{1,2})/([0-9]{1,2})(?:/([0-9]{4}))?(?=\\s)\\s+(.+)$");
    private static final String MONEY = "(?:[0-9]{1,3}(?:\\.[0-9]{3})+|[0-9]+),[0-9]{2}";
    private static final Pattern AMOUNT = Pattern.compile(
            "(?<!\\S)([-+−])?\\s*(?:R\\$\\s*)?([-+−])?\\s*(" + MONEY + ")\\s*([CD+−-])?"
                    + "(?:\\s+(?iu:entrada|cr[eé]dito|recebido|sa[ií]da|d[eé]bito|enviado|pagamento))?\\s*$");
    private static final Pattern EXTRA_AMOUNT = Pattern.compile("(?<![0-9])" + MONEY + "(?![0-9])");
    // Mercado Pago statements label the direction in words after the amount instead of a C/D mark.
    private static final Pattern DIRECTION_WORD = Pattern.compile(
            "(?iu)\\b(entrada|cr[eé]dito|recebido|sa[ií]da|d[eé]bito|enviado|pagamento)\\b\\s*$");
    private static final Pattern SUMMARY = Pattern.compile(
            "(?iu)^(?:saldo|totais?|subtotal|limite|pagamento (?:da )?fatura)(?:\\b|$)");

    private StatementParser() {}

    record Parsed(List<Entry> entries, int unparsedRows) {}

    static Parsed parse(String text, DocumentKind kind, LocalDate periodEnd) {
        var entries = new ArrayList<Entry>();
        int unparsed = 0;
        for (String raw : text.split("[\\r\\n\\f]+")) {
            var line = raw.replace('\u00a0', ' ').strip();
            var date = DATE.matcher(line);
            if (!date.matches()) {
                continue;
            }
            var payload = date.group(4);
            if (SUMMARY.matcher(payload).find()) {
                continue;
            }
            var amount = AMOUNT.matcher(payload);
            try {
                if (!amount.find()) {
                    unparsed++;
                    continue;
                }

                var description = payload.substring(0, amount.start()).strip().replaceAll("\\s+", " ");
                if (description.isBlank() || description.length() > 200
                        || EXTRA_AMOUNT.matcher(description).find()
                        || description.matches("(?iu).*\\b(?:USD|EUR|GBP|US\\$)\\b.*")) {
                    unparsed++;
                    continue;
                }
                var direction = direction(kind, amount.group(1), amount.group(2), amount.group(4), payload);
                long cents = new BigDecimal(amount.group(3).replace(".", "").replace(',', '.'))
                        .movePointRight(2).longValueExact();
                var transactionDate = date(date.group(1), date.group(2), date.group(3), periodEnd);
                if (cents < 1 || cents > 999_999_999_999L || direction == null
                        || transactionDate.getYear() < 1900 || transactionDate.getYear() > 9999
                        || description.codePoints().anyMatch(Character::isISOControl)) {
                    unparsed++;
                    continue;
                }

                entries.add(new Entry(direction, transactionDate, description, cents,
                        direction == TransactionKind.EXPENSE ? "OTHER" : null));
            } catch (DateTimeException | ArithmeticException exception) {
                unparsed++;
            }
        }
        if (entries.isEmpty() || entries.size() > 500) {
            throw new ImportException(HttpStatus.UNPROCESSABLE_ENTITY, "PDF_NO_SUPPORTED_ROWS",
                    "Use a text PDF with 1 to 500 supported BRL transactions.");
        }
        return new Parsed(List.copyOf(entries), unparsed);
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
        for (String mark : new String[]{prefix, inner, suffix}) {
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

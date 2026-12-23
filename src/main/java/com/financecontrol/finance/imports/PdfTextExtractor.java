package com.financecontrol.finance.imports;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

@Component
final class PdfTextExtractor {
    static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final int MAX_PAGES = 20;
    private static final int MAX_TEXT_BYTES = 512 * 1024;
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final byte[] HEADER = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final java.util.regex.Pattern STRUCTURE =
            java.util.regex.Pattern.compile("(?m)^(?:Pages|Encrypted):\\s+\\S");
    private final Semaphore workers = new Semaphore(1);

    String extract(InputStream input) throws IOException {
        if (!workers.tryAcquire()) {
            throw new ImportException(HttpStatus.TOO_MANY_REQUESTS, "PDF_BUSY",
                    "PDF extraction is busy. Try again shortly.");
        }

        try {
            return extractBounded(input.readNBytes(MAX_BYTES + 1));
        } finally {
            workers.release();
        }
    }

    private String extractBounded(byte[] file) {
        if (file.length > MAX_BYTES) {
            throw new ImportException(HttpStatus.CONTENT_TOO_LARGE, "PDF_TOO_LARGE", "The PDF exceeds 5 MiB.");
        }
        if (java.util.Arrays.mismatch(file, HEADER) < HEADER.length) {
            throw unreadable();
        }

        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        var info = run(file, deadline, "pdfinfo", "-");
        // A PDF with a real user password makes poppler refuse to open it. Encryption with an empty
        // user password (common in bank and payment statements) opens normally and must be accepted.
        if (info.exitCode() != 0) {
            throw info.mentionsPassword() ? passwordRequired() : unreadable();
        }
        if (!STRUCTURE.matcher(info.text()).find()) {
            throw unreadable();
        }
        var pageCount = java.util.regex.Pattern.compile("(?m)^Pages:\\s+([0-9]{1,9})\\s*$").matcher(info.text());
        if (!pageCount.find()) {
            throw unreadable();
        }
        if (Integer.parseInt(pageCount.group(1)) > MAX_PAGES) {
            throw new ImportException(HttpStatus.UNPROCESSABLE_ENTITY, "PDF_TOO_MANY_PAGES",
                    "The PDF exceeds 20 pages.");
        }
        return run(file, deadline, "pdftotext", "-layout", "-enc", "UTF-8", "-", "-").text();
    }

    private Output run(byte[] file, long deadline, String... command) {
        List<String> args = new ArrayList<>();
        if (java.io.File.separatorChar == '/') {
            args.addAll(List.of("prlimit", "--as=536870912", "--cpu=3", "--"));
        }
        args.addAll(List.of(command));

        Process process;
        try {
            var builder = new ProcessBuilder(args);
            if (java.io.File.separatorChar == '/') {
                builder.environment().clear();
                builder.environment().put("PATH", "/usr/bin:/bin");
            }
            builder.environment().put("LC_ALL", "C");
            process = builder.start();
        } catch (IOException exception) {
            throw new ImportException(HttpStatus.SERVICE_UNAVAILABLE, "PDF_UNAVAILABLE",
                    "The PDF extractor is temporarily unavailable.");
        }

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                var writer = executor.submit(() -> {
                    try (var output = process.getOutputStream()) {
                        output.write(file);
                    }
                    return null;
                });
                var reader = executor.submit(() -> process.getInputStream().readNBytes(MAX_TEXT_BYTES + 1));
                // stderr is small and only used to tell a locked PDF apart from a damaged one.
                var errors = executor.submit(() -> new String(process.getErrorStream().readNBytes(8 * 1024),
                        StandardCharsets.UTF_8));
                var result = reader.get(remaining(deadline), TimeUnit.NANOSECONDS);
                if (result.length > MAX_TEXT_BYTES || !process.waitFor(remaining(deadline), TimeUnit.NANOSECONDS)) {
                    throw unreadable();
                }
                writer.get(remaining(deadline), TimeUnit.NANOSECONDS);
                var message = errors.get(remaining(deadline), TimeUnit.NANOSECONDS);
                int exitCode = process.exitValue();
                return new Output(exitCode, exitCode == 0 ? new String(result, StandardCharsets.UTF_8) : "", message);
            } catch (ExecutionException | TimeoutException exception) {
                throw unreadable();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw unreadable();
            } finally {
                process.destroyForcibly();
            }
        }
    }

    private static long remaining(long deadline) {
        return Math.max(0, deadline - System.nanoTime());
    }

    private static ImportException unreadable() {
        return new ImportException(HttpStatus.UNPROCESSABLE_ENTITY, "PDF_UNREADABLE",
                "The PDF could not be read. Use a text PDF without a password.");
    }

    // Actionable on purpose: the person needs to know a password protects the file, not that the app is broken.
    private static ImportException passwordRequired() {
        return new ImportException(HttpStatus.UNPROCESSABLE_ENTITY, "PDF_PASSWORD_REQUIRED",
                "This PDF is locked with a password. Remove the password or download the statement "
                        + "again without protection, then upload it once more.");
    }

    private record Output(int exitCode, String text, String errors) {
        boolean mentionsPassword() {
            var message = errors.toLowerCase(java.util.Locale.ROOT);
            return message.contains("password") || message.contains("encrypted");
        }
    }
}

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
        if (!info.matches("(?s).*\\nEncrypted:\\s+no\\s*\\R.*")) {
            throw unreadable();
        }
        var pageCount = java.util.regex.Pattern.compile("(?m)^Pages:\\s+([0-9]{1,9})\\s*$").matcher(info);
        if (!pageCount.find()) {
            throw unreadable();
        }
        if (Integer.parseInt(pageCount.group(1)) > MAX_PAGES) {
            throw new ImportException(HttpStatus.UNPROCESSABLE_ENTITY, "PDF_TOO_MANY_PAGES",
                    "The PDF exceeds 20 pages.");
        }
        return run(file, deadline, "pdftotext", "-layout", "-enc", "UTF-8", "-", "-");
    }

    private String run(byte[] file, long deadline, String... command) {
        List<String> args = new ArrayList<>();
        if (java.io.File.separatorChar == '/') {
            args.addAll(List.of("prlimit", "--as=536870912", "--cpu=3", "--"));
        }
        args.addAll(List.of(command));

        Process process;
        try {
            var builder = new ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD);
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
                var result = reader.get(remaining(deadline), TimeUnit.NANOSECONDS);
                if (result.length > MAX_TEXT_BYTES || !process.waitFor(remaining(deadline), TimeUnit.NANOSECONDS)
                        || process.exitValue() != 0) {
                    throw unreadable();
                }
                writer.get(remaining(deadline), TimeUnit.NANOSECONDS);
                return new String(result, StandardCharsets.UTF_8);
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
}

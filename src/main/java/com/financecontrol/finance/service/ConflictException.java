package com.financecontrol.finance.service;

public final class ConflictException extends RuntimeException {

    public static final String STALE_VERSION = "STALE_VERSION";
    public static final String IDEMPOTENCY_KEY_REUSED = "IDEMPOTENCY_KEY_REUSED";
    public static final String IDEMPOTENCY_IN_PROGRESS = "IDEMPOTENCY_IN_PROGRESS";

    private final String code;
    private final String title;
    private final Object current;

    public ConflictException(String code, String title, String detail, Object current) {
        super(detail);
        this.code = code;
        this.title = title;
        this.current = current;
    }

    public static ConflictException staleVersion(String resource, Object current) {
        return new ConflictException(
                STALE_VERSION,
                "Stale version",
                "The " + resource + " changed since it was read. The current state is in the current property.",
                current);
    }

    public static ConflictException idempotencyKeyReused() {
        return new ConflictException(
                IDEMPOTENCY_KEY_REUSED,
                "Idempotency key reused",
                "This Idempotency-Key was already used with a different request.",
                null);
    }

    public static ConflictException idempotencyInProgress() {
        return new ConflictException(
                IDEMPOTENCY_IN_PROGRESS,
                "Idempotency key in progress",
                "A request with this Idempotency-Key is still being processed. Retry shortly.",
                null);
    }

    public String code() {
        return code;
    }

    public String title() {
        return title;
    }

    public Object current() {
        return current;
    }
}

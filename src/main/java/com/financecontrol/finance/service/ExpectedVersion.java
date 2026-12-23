package com.financecontrol.finance.service;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/** Optional client-side concurrency control carried by X-Expected-Updated-At. */
public final class ExpectedVersion {

    private ExpectedVersion() {}

    /** Null when the header is absent; 400 when it is present but not an ISO-8601 timestamp with offset. */
    public static Instant parse(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(header.trim()).toInstant();
        } catch (DateTimeParseException exception) {
            throw new DomainValidationException(
                    "X-Expected-Updated-At must be an ISO-8601 timestamp with offset, "
                            + "for example 2026-07-31T12:00:00.123456Z or 2026-07-31T12:00:00.123456+00:00.");
        }
    }

    /**
     * The database stores microseconds and the API may have printed more precision on an older row, so
     * both sides are compared at microsecond precision to avoid refusing a version the client really has.
     */
    public static void requireCurrent(String resource, Instant expected, Instant actual, Object current) {
        if (expected != null
                && !expected.truncatedTo(ChronoUnit.MICROS).equals(actual.truncatedTo(ChronoUnit.MICROS))) {
            throw ConflictException.staleVersion(resource, current);
        }
    }
}

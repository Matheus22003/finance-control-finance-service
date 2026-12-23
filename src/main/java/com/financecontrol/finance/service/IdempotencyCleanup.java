package com.financecontrol.finance.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Removes idempotency keys past their 7-day validity. The ledger itself is never touched. */
@Component
public class IdempotencyCleanup {

    private final LedgerIdempotencyStore store;

    IdempotencyCleanup(LedgerIdempotencyStore store) {
        this.store = store;
    }

    public int run() {
        return store.purgeExpired();
    }

    @Scheduled(fixedDelay = 900_000)
    void scheduledRun() {
        run();
    }
}

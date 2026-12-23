package com.financecontrol.finance.service;

/** Result of an idempotent create: the stored transaction and whether it came from an earlier request. */
public record LedgerWrite<T>(T value, boolean replayed) {}

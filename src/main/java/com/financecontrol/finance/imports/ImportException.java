package com.financecontrol.finance.imports;

import org.springframework.http.HttpStatus;
import java.util.List;
import java.util.UUID;

public final class ImportException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final List<UUID> itemIds;

    ImportException(HttpStatus status, String code, String detail) {
        this(status, code, detail, List.of());
    }

    ImportException(HttpStatus status, String code, String detail, List<UUID> itemIds) {
        super(detail);
        this.status = status;
        this.code = code;
        this.itemIds = List.copyOf(itemIds);
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }
    public List<UUID> itemIds() { return itemIds; }
}

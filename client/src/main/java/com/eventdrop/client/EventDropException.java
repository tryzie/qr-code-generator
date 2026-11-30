package com.eventdrop.client;

/**
 * An error returned by the EventDrop API (or a connection failure, with status 0).
 * {@link #code()} is the API's machine-readable code when present, e.g. LIMIT_REACHED, ACCOUNT_EXPIRED, NOT_FOUND.
 */
public class EventDropException extends RuntimeException {
    private final int status;
    private final String code;

    public EventDropException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public EventDropException(String message, Throwable cause) {
        super(message, cause);
        this.status = 0;
        this.code = "CONNECTION_ERROR";
    }

    public int status() { return status; }
    public String code() { return code; }

    public boolean isNotFound() { return status == 404; }
    public boolean isConflict() { return status == 409; }
    public boolean isLimitReached() { return status == 422 || status == 413; }
    public boolean isRetryable() { return status == 0 || status == 429 || status >= 500; }
}

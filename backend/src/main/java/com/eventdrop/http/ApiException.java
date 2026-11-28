package com.eventdrop.http;

/** Thrown anywhere in a request; rendered as {"success":false,"error":...} with the given status. */
public class ApiException extends RuntimeException {
    private final int status;
    private final String code;

    public ApiException(int status, String message) { this(status, null, message); }

    public ApiException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int status() { return status; }
    public String code() { return code; }

    public static ApiException badRequest(String m) { return new ApiException(400, "BAD_REQUEST", m); }
    public static ApiException unauthorized(String m) { return new ApiException(401, "UNAUTHORIZED", m); }
    public static ApiException forbidden(String m) { return new ApiException(403, "FORBIDDEN", m); }
    public static ApiException notFound(String m) { return new ApiException(404, "NOT_FOUND", m); }
    public static ApiException conflict(String m) { return new ApiException(409, "CONFLICT", m); }
    public static ApiException limit(String m) { return new ApiException(422, "LIMIT_REACHED", m); }
}

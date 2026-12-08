package dev.momentumdesk.common;

/** Non-2xx answer from a third-party HTTP API. */
public class HttpCallException extends RuntimeException {
    private final int status;
    private final String body;

    public HttpCallException(int status, String body) {
        super("HTTP " + status + (body == null || body.isBlank() ? "" : ": " + body));
        this.status = status;
        this.body = body;
    }

    public int status() {
        return status;
    }

    public String body() {
        return body;
    }
}

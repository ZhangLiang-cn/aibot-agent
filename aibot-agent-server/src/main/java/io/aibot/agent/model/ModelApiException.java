package io.aibot.agent.model;

public final class ModelApiException extends RuntimeException {
    private final int statusCode;
    private final String responseBody;
    public ModelApiException(int statusCode, String responseBody) {
        super("Model provider request failed with HTTP " + statusCode);
        this.statusCode = statusCode;
        this.responseBody = responseBody == null ? "" : responseBody.substring(0, Math.min(2000, responseBody.length()));
    }
    public ModelApiException(String message, Throwable cause) {
        super(message, cause);
        this.statusCode = 0;
        this.responseBody = message == null ? "" : message;
    }
    public int statusCode() { return statusCode; }
    public String responseBody() { return responseBody; }
}

package com.hnp.backendofflinefirst.dto.integration;

/**
 * The error shape of the integration API.
 *
 * <p><b>English, and machine-readable — unlike every other error surface in this application.</b>
 * The rest of the system answers in Persian because a person reads it; this API is consumed by
 * software written by somebody who may not read Persian and, more to the point, whose code has
 * to branch on <em>what</em> went wrong. A localised sentence cannot be branched on, so
 * {@link #error} carries a stable {@code snake_case} code that is part of the contract and the
 * message is only there for whoever is reading the integrator's logs.
 *
 * <p>The codes are deliberately coarse on the authentication side: every rejected key answers
 * {@code unauthorized}, whatever was actually wrong with it. Telling a caller that a key exists
 * but is disabled — or that it expired last week — is telling somebody holding a key they
 * should not have exactly how to get a working one. The real reason is recorded in
 * {@code api_key_usage}, where an administrator can see it and the caller cannot.
 */
public record IntegrationErrorResponse(String error, String message) {

    /** No key, a malformed key, an unknown key, a wrong secret, disabled, revoked or expired. */
    public static final String UNAUTHORIZED = "unauthorized";

    /** The key is fine; the request is not — a bad date range, an unsupported status. */
    public static final String INVALID_REQUEST = "invalid_request";

    /**
     * The key is valid and the request well-formed, but it names a status this key's scope does
     * not include (V20). Never used for a category outside the scope — that matches nothing, so a
     * key cannot probe which categories exist.
     */
    public static final String FORBIDDEN = "forbidden";

    /** No log sheet with that id is exposable through this API. */
    public static final String NOT_FOUND = "not_found";

    /**
     * V69: this key already has as many attachment downloads running as it is allowed
     * ({@code app.integration.attachments.max-concurrent-per-key}). Answered 429 with
     * {@code Retry-After}; nothing was read.
     */
    public static final String TOO_MANY_REQUESTS = "too_many_requests";

    /** V69: the file store did not answer. Answered 503 with {@code Retry-After}; try again. */
    public static final String STORAGE_UNAVAILABLE = "storage_unavailable";

    /**
     * V71: a status report that cannot apply to the request as it stands — reporting ACCEPTED for
     * a request already COMPLETED, say. Answered 409; the message names both states.
     */
    public static final String CONFLICT = "conflict";

    /** Anything unhandled. Never carries the exception text. */
    public static final String INTERNAL_ERROR = "internal_error";

    public static IntegrationErrorResponse unauthorized() {
        return new IntegrationErrorResponse(UNAUTHORIZED,
                "A valid, active API key is required. Send it in the X-API-Key header.");
    }

    public static IntegrationErrorResponse invalidRequest(String message) {
        return new IntegrationErrorResponse(INVALID_REQUEST, message);
    }

    public static IntegrationErrorResponse forbidden(String message) {
        return new IntegrationErrorResponse(FORBIDDEN, message);
    }

    public static IntegrationErrorResponse conflict(String message) {
        return new IntegrationErrorResponse(CONFLICT, message);
    }

    public static IntegrationErrorResponse notFound(String message) {
        return new IntegrationErrorResponse(NOT_FOUND, message);
    }

    public static IntegrationErrorResponse tooManyRequests(int limit) {
        return new IntegrationErrorResponse(TOO_MANY_REQUESTS,
                "This API key already has " + limit + " attachment download(s) in progress. "
                        + "Wait for one to finish and retry.");
    }

    public static IntegrationErrorResponse storageUnavailable() {
        return new IntegrationErrorResponse(STORAGE_UNAVAILABLE,
                "The file store is not answering. Retry later; the file is not lost.");
    }

    public static IntegrationErrorResponse internalError() {
        return new IntegrationErrorResponse(INTERNAL_ERROR,
                "The request could not be completed. Contact the system administrator.");
    }
}

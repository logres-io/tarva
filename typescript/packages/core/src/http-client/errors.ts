import type { ClientResponse } from "./response.js";

/**
 * Thrown when an outbound HTTP request fails at the transport layer (network error, DNS failure,
 * refused connection, too many redirects, or timeout).
 */
export class HttpConnectionError extends Error {
  readonly isTimeout: boolean;

  constructor(message: string, isTimeout = false, cause?: unknown) {
    super(message, cause !== undefined ? { cause } : undefined);
    this.name = "HttpConnectionError";
    this.isTimeout = isTimeout;
  }
}

/**
 * Thrown when an outbound HTTP response has a failing status code (via `ensureSuccessful()`,
 * `response.throw()`, or after exhausting retries).
 */
export class HttpStatusError extends Error {
  readonly response: ClientResponse;
  readonly status: number;

  constructor(response: ClientResponse, message?: string) {
    super(message ?? `HTTP request to ${response.url} failed with status ${response.status}`);
    this.name = "HttpStatusError";
    this.response = response;
    this.status = response.status;
  }
}

/**
 * Thrown when decoding an HTTP response or SSE event body (e.g. JSON parsing) fails.
 */
export class HttpDecodeError extends Error {
  constructor(message: string, cause?: unknown) {
    super(message, cause !== undefined ? { cause } : undefined);
    this.name = "HttpDecodeError";
  }
}

/**
 * Thrown by `HttpFake` when `preventStrayRequests()` is active and a request does not match any
 * registered stub or allowlist pattern.
 */
export class StrayRequestError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "StrayRequestError";
  }
}

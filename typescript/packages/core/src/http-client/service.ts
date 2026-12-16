import type { Clock } from "../clock.js";
import { SystemClock } from "../clock.js";
import { Current, ServiceKey } from "../scope.js";
import type { HttpFake } from "./fake.js";

/**
 * Ambient service key for the Application's outbound HTTP client service.
 * Auto-registered in `ApplicationBuilder.build()`.
 */
export const HTTP_CLIENT_KEY = ServiceKey.create<HttpClientService>("http_client");

/**
 * Per-application outbound HTTP client service carrying the injected `Clock` and an isolated
 * per-application `HttpFake` slot (zero global state leakage across parallel Application tests).
 */
export class HttpClientService {
  readonly clock: Clock;
  private fake: HttpFake | undefined;

  constructor(clock: Clock = SystemClock) {
    this.clock = clock;
  }

  fakeInstance(): HttpFake | undefined {
    return this.fake;
  }

  isFaked(): boolean {
    return this.fake !== undefined;
  }

  installFake(fake: HttpFake): void {
    this.fake = fake;
  }

  clearFake(): void {
    this.fake = undefined;
  }
}

const DEFAULT_SERVICE = new HttpClientService(SystemClock);

/**
 * Resolves the active `HttpClientService`: returns the current `Application`'s bound service when
 * inside an ambient scope (`app.handle`, `app.call`, etc.), or falls back to a default service
 * when used standalone outside an `Application`.
 */
export function resolveHttpClientService(): HttpClientService {
  if (Current.hasService(HTTP_CLIENT_KEY)) {
    return Current.service(HTTP_CLIENT_KEY);
  }
  return DEFAULT_SERVICE;
}

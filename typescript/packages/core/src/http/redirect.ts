import { Current } from "../scope.js";
import { TarvaResponse, type TarvaRequest } from "./types.js";

const SESSION_ATTR = "tarva.session";
export const INTENDED_URL_SESSION_KEY = "url.intended";
export const OLD_INPUT_SESSION_KEY = "_old_input";
export const ERRORS_SESSION_KEY = "errors";
export const ERROR_BAGS_SESSION_KEY = "_error_bags";

interface SessionFlashLike {
  get<T = unknown>(key: string): T | undefined;
  flash(key: string, value: unknown): void;
  forget(key: string): void;
}

/**
 * Validates that a redirect target is a safe relative path on the same origin.
 * Rejects absolute URLs, protocol-relative (`//`), backslashes (`\`), ASCII control
 * characters (`\r`, `\n`, `\t`, `\0`, etc.), and anything resolving to a different origin.
 */
export function sanitizeRedirectTarget(candidate: string | undefined, fallback = "/"): string {
  if (!candidate || typeof candidate !== "string") return fallback;
  if (/[\x00-\x1f\x7f]/.test(candidate)) return fallback;
  if (candidate.includes("\\")) return fallback;
  if (!candidate.startsWith("/") || candidate.startsWith("//")) return fallback;
  try {
    const parsed = new URL(candidate, "http://tarva.local");
    if (parsed.origin !== "http://tarva.local") return fallback;
    return `${parsed.pathname}${parsed.search}${parsed.hash}`;
  } catch {
    return fallback;
  }
}

function getActiveSession(): SessionFlashLike | undefined {
  return Current.requestAttribute<SessionFlashLike>(SESSION_ATTR);
}

/**
 * Fluent HTTP redirect response builder (extends `TarvaResponse` so it can be returned
 * directly from any route handler). Automatically flashes messages, validation errors,
 * and old input onto the active request session when `startSession` is mounted.
 */
export class Redirect extends TarvaResponse {
  readonly location: string;
  private readonly flashedValues: Record<string, unknown> = {};
  private readonly flashedErrorBags: Record<string, Record<string, readonly string[]>> = {};

  private constructor(location: string, status = 302) {
    super(status, [{ name: "Location", value: location }], { kind: "empty" });
    this.location = location;
  }

  static to(url: string, status = 302): Redirect {
    if (/[\r\n\0]/.test(url)) {
      throw new Error("Invalid redirect URL containing control characters.");
    }
    return new Redirect(url, status);
  }

  static back(req: TarvaRequest, fallback = "/", status = 302): Redirect {
    const referer = req.header("referer")?.trim();
    if (referer && !/[\x00-\x1f\x7f]/.test(referer)) {
      return new Redirect(referer, status);
    }
    return new Redirect(fallback, status);
  }

  static intended(_req?: TarvaRequest, fallback = "/", status = 302): Redirect {
    const session = getActiveSession();
    let target = fallback;
    if (session) {
      const intended = session.get<string>(INTENDED_URL_SESSION_KEY);
      if (intended !== undefined) {
        session.forget(INTENDED_URL_SESSION_KEY);
        target = sanitizeRedirectTarget(intended, fallback);
      }
    }
    return new Redirect(target, status);
  }

  with(key: string, value: unknown): this {
    this.flashedValues[key] = value;
    const session = getActiveSession();
    if (session) {
      session.flash(key, value);
    }
    return this;
  }

  withErrors(
    errors: Record<string, string | readonly string[]>,
    bag = "default",
  ): this {
    const normalized: Record<string, readonly string[]> = {};
    for (const [k, v] of Object.entries(errors)) {
      normalized[k] = Array.isArray(v) ? [...v] : [v];
    }

    const existingBag = this.flashedErrorBags[bag] ?? {};
    const mergedBag: Record<string, readonly string[]> = { ...existingBag, ...normalized };
    this.flashedErrorBags[bag] = mergedBag;

    const session = getActiveSession();
    if (session) {
      if (bag === "default") {
        session.flash(ERRORS_SESSION_KEY, mergedBag);
      }
      const allBags: Record<string, Record<string, readonly string[]>> = {
        ...this.flashedErrorBags,
      };
      session.flash(ERROR_BAGS_SESSION_KEY, allBags);
    }
    return this;
  }

  withInput(input?: Record<string, unknown>): this {
    let payload: Record<string, unknown>;
    if (input !== undefined) {
      payload = { ...input };
    } else if (Current.inRequest()) {
      const req = Current.request();
      const form = req.isJson()
        ? (() => {
            try {
              const parsed = req.json<unknown>();
              return parsed && typeof parsed === "object" && !Array.isArray(parsed)
                ? { ...(parsed as Record<string, unknown>) }
                : {};
            } catch {
              return {};
            }
          })()
        : { ...req.form() };
      delete form["password"];
      delete form["password_confirmation"];
      delete form["current_password"];
      delete form["_token"];
      payload = form;
    } else {
      payload = {};
    }
    return this.with(OLD_INPUT_SESSION_KEY, payload);
  }
}

import { createHmac } from "node:crypto";
import { Current, HttpException, type Middleware } from "@seroni/core";
import { constantTimeEquals } from "./crypto.js";
import type { SigningKeyPair, SigningKeyRing } from "./pq.js";

export const WEBHOOK_HEADERS = {
  timestamp: "X-Seroni-Timestamp",
  signature: "X-Seroni-Signature",
  algorithm: "X-Seroni-Signature-Alg",
  keyId: "X-Seroni-Key-Id",
} as const;

export interface WebhookSignature {
  readonly timestamp: number;
  readonly algorithm: string;
  readonly keyId?: string;
  readonly signature: string;
}

export function webhookSignatureToHeaders(sig: WebhookSignature): Record<string, string> {
  const headers: Record<string, string> = {
    [WEBHOOK_HEADERS.timestamp]: String(sig.timestamp),
    [WEBHOOK_HEADERS.signature]: sig.signature,
    [WEBHOOK_HEADERS.algorithm]: sig.algorithm,
  };
  if (sig.keyId) {
    headers[WEBHOOK_HEADERS.keyId] = sig.keyId;
  }
  return headers;
}

function signingInput(timestamp: number, payload: Uint8Array): Uint8Array {
  const prefix = Buffer.from(`${timestamp}.`, "ascii");
  const out = new Uint8Array(prefix.byteLength + payload.byteLength);
  out.set(prefix, 0);
  out.set(payload, prefix.byteLength);
  return out;
}

function hmacHex(secret: string, input: Uint8Array): string {
  return createHmac("sha256", secret).update(input).digest("hex");
}

function withinTolerance(timestamp: number, toleranceSeconds: number, now?: Date): boolean {
  const currentSec = Math.floor(
    (now ?? (Current.hasApp() ? Current.app().clock.now() : new Date())).getTime() / 1000,
  );
  return Math.abs(currentSec - timestamp) <= toleranceSeconds;
}

/**
 * Signed webhooks wire-compatible with Seroni Java (`X-Seroni-Timestamp`, `X-Seroni-Signature`,
 * `X-Seroni-Signature-Alg`, `X-Seroni-Key-Id`). Supports dual-secret HMAC-SHA256 rotation and
 * Ed25519 / ML-DSA-* / Hybrid asymmetric signatures.
 */
export const WebhookSigner = {
  HMAC_SHA256: "HMAC-SHA256",
  DEFAULT_TOLERANCE_SECONDS: 300,

  signHmac(secret: string, payload: Uint8Array, now?: Date): WebhookSignature {
    const ts = Math.floor(
      (now ?? (Current.hasApp() ? Current.app().clock.now() : new Date())).getTime() / 1000,
    );
    return {
      timestamp: ts,
      algorithm: "HMAC-SHA256",
      signature: hmacHex(secret, signingInput(ts, payload)),
    };
  },

  signKey(key: SigningKeyPair, payload: Uint8Array, now?: Date): WebhookSignature {
    const ts = Math.floor(
      (now ?? (Current.hasApp() ? Current.app().clock.now() : new Date())).getTime() / 1000,
    );
    const sig = key.sign(signingInput(ts, payload));
    return {
      timestamp: ts,
      algorithm: key.algorithm,
      keyId: key.kid,
      signature: Buffer.from(sig).toString("base64url"),
    };
  },

  verifyHmac(
    secret: string,
    payload: Uint8Array,
    sig: WebhookSignature,
    opts?: { previousSecret?: string; toleranceSeconds?: number; now?: Date },
  ): boolean {
    const tolerance = opts?.toleranceSeconds ?? WebhookSigner.DEFAULT_TOLERANCE_SECONDS;
    if (sig.algorithm !== "HMAC-SHA256" || !withinTolerance(sig.timestamp, tolerance, opts?.now)) {
      return false;
    }
    const input = signingInput(sig.timestamp, payload);
    if (constantTimeEquals(sig.signature, hmacHex(secret, input))) return true;
    if (opts?.previousSecret) {
      return constantTimeEquals(sig.signature, hmacHex(opts.previousSecret, input));
    }
    return false;
  },

  verifyKey(
    keys: SigningKeyRing,
    payload: Uint8Array,
    sig: WebhookSignature,
    opts?: { toleranceSeconds?: number; now?: Date },
  ): boolean {
    const tolerance = opts?.toleranceSeconds ?? WebhookSigner.DEFAULT_TOLERANCE_SECONDS;
    if (!sig.keyId || !withinTolerance(sig.timestamp, tolerance, opts?.now)) return false;
    const key = keys.find(sig.keyId);
    if (!key || key.algorithm !== sig.algorithm) return false;
    const rawSig = Buffer.from(sig.signature, "base64url");
    return key.verify(signingInput(sig.timestamp, payload), new Uint8Array(rawSig));
  },
} as const;

export type WebhookVerifierOptions =
  | {
      readonly mode: "hmac";
      readonly secret: string;
      readonly previousSecret?: string;
      readonly toleranceSeconds?: number;
    }
  | {
      readonly mode: "key";
      readonly keys: SigningKeyRing;
      readonly toleranceSeconds?: number;
    };

export function verifyWebhookSignature(options: WebhookVerifierOptions): Middleware {
  return async (req, next) => {
    const tsStr = req.header(WEBHOOK_HEADERS.timestamp);
    const signature = req.header(WEBHOOK_HEADERS.signature);
    const algorithm = req.header(WEBHOOK_HEADERS.algorithm) ?? "HMAC-SHA256";
    const keyId = req.header(WEBHOOK_HEADERS.keyId);
    const ts = tsStr ? Number(tsStr) : NaN;
    if (!Number.isFinite(ts) || !signature) {
      throw HttpException.unauthorized("Missing webhook signature headers.");
    }
    const parsed: WebhookSignature = { timestamp: ts, algorithm, keyId, signature };
    const ok =
      options.mode === "hmac"
        ? WebhookSigner.verifyHmac(options.secret, req.body, parsed, {
            previousSecret: options.previousSecret,
            toleranceSeconds: options.toleranceSeconds,
          })
        : WebhookSigner.verifyKey(options.keys, req.body, parsed, {
            toleranceSeconds: options.toleranceSeconds,
          });
    if (!ok) {
      throw HttpException.unauthorized("Invalid or expired webhook signature.");
    }
    return next(req);
  };
}

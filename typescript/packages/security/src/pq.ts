import {
  createCipheriv,
  createDecipheriv,
  createHash,
  generateKeyPairSync,
  randomBytes,
  sign as cryptoSign,
  verify as cryptoVerify,
  type KeyObject,
} from "node:crypto";
import { ml_dsa44, ml_dsa65, ml_dsa87 } from "@noble/post-quantum/ml-dsa";
import { ml_kem1024, ml_kem768 } from "@noble/post-quantum/ml-kem";
import { Current } from "@seroni/core";

export type SigningAlgorithm =
  | "Ed25519"
  | "ML-DSA-44"
  | "ML-DSA-65"
  | "ML-DSA-87"
  | "Ed25519+ML-DSA-65";

export type KemAlgorithm = "ML-KEM-768" | "ML-KEM-1024";

export interface PublicJwk {
  readonly kty: string;
  readonly kid: string;
  readonly use: "sig";
  readonly alg: SigningAlgorithm;
  readonly crv?: string;
  readonly x?: string;
  readonly pub?: string;
  readonly pq_pub?: string;
}

export class SigningKeyPair {
  private constructor(
    readonly kid: string,
    readonly algorithm: SigningAlgorithm,
    private readonly edPublic?: KeyObject,
    private readonly edPrivate?: KeyObject,
    private readonly pqPublic?: Uint8Array,
    private readonly pqSecret?: Uint8Array,
  ) {}

  static generate(algorithm: SigningAlgorithm = "Ed25519+ML-DSA-65", kid?: string): SigningKeyPair {
    const id = kid ?? `key_${randomBytes(8).toString("hex")}`;
    if (algorithm === "Ed25519") {
      const { publicKey, privateKey } = generateKeyPairSync("ed25519");
      return new SigningKeyPair(id, algorithm, publicKey, privateKey);
    }
    if (algorithm === "ML-DSA-44" || algorithm === "ML-DSA-65" || algorithm === "ML-DSA-87") {
      const signer = mldsaSigner(algorithm);
      const { publicKey, secretKey } = signer.keygen(randomBytes(32));
      return new SigningKeyPair(id, algorithm, undefined, undefined, publicKey, secretKey);
    }
    // Hybrid Ed25519 + ML-DSA-65
    const ed = generateKeyPairSync("ed25519");
    const pq = ml_dsa65.keygen(randomBytes(32));
    return new SigningKeyPair(id, "Ed25519+ML-DSA-65", ed.publicKey, ed.privateKey, pq.publicKey, pq.secretKey);
  }

  sign(message: Uint8Array): Uint8Array {
    if (this.algorithm === "Ed25519") {
      return new Uint8Array(cryptoSign(null, message, this.edPrivate!));
    }
    if (this.algorithm === "ML-DSA-44" || this.algorithm === "ML-DSA-65" || this.algorithm === "ML-DSA-87") {
      return mldsaSigner(this.algorithm).sign(this.pqSecret!, message);
    }
    // Hybrid wire format: [4-byte BE edSigLen][edSig][mldsaSig] (matches Seroni Java!)
    const edSig = new Uint8Array(cryptoSign(null, message, this.edPrivate!));
    const pqSig = ml_dsa65.sign(this.pqSecret!, message);
    const out = new Uint8Array(4 + edSig.byteLength + pqSig.byteLength);
    new DataView(out.buffer).setUint32(0, edSig.byteLength, false);
    out.set(edSig, 4);
    out.set(pqSig, 4 + edSig.byteLength);
    return out;
  }

  verify(message: Uint8Array, signature: Uint8Array): boolean {
    try {
      if (this.algorithm === "Ed25519") {
        return cryptoVerify(null, message, this.edPublic!, signature);
      }
      if (this.algorithm === "ML-DSA-44" || this.algorithm === "ML-DSA-65" || this.algorithm === "ML-DSA-87") {
        return mldsaSigner(this.algorithm).verify(this.pqPublic!, message, signature);
      }
      if (signature.byteLength < 8) return false;
      const edLen = new DataView(signature.buffer, signature.byteOffset, 4).getUint32(0, false);
      if (4 + edLen >= signature.byteLength) return false;
      const edSig = signature.subarray(4, 4 + edLen);
      const pqSig = signature.subarray(4 + edLen);
      // Both classical AND post-quantum signatures must pass
      return (
        cryptoVerify(null, message, this.edPublic!, edSig) &&
        ml_dsa65.verify(this.pqPublic!, message, pqSig)
      );
    } catch {
      return false;
    }
  }

  toPublicJwk(): PublicJwk {
    if (this.algorithm === "Ed25519") {
      const exported = this.edPublic!.export({ format: "jwk" }) as { x: string };
      return { kty: "OKP", crv: "Ed25519", kid: this.kid, use: "sig", alg: this.algorithm, x: exported.x };
    }
    if (this.algorithm === "Ed25519+ML-DSA-65") {
      const exported = this.edPublic!.export({ format: "jwk" }) as { x: string };
      return {
        kty: "HYBRID",
        crv: "Ed25519",
        kid: this.kid,
        use: "sig",
        alg: this.algorithm,
        x: exported.x,
        pq_pub: Buffer.from(this.pqPublic!).toString("base64url"),
      };
    }
    return {
      kty: "AKP",
      kid: this.kid,
      use: "sig",
      alg: this.algorithm,
      pub: Buffer.from(this.pqPublic!).toString("base64url"),
    };
  }
}

function mldsaSigner(alg: "ML-DSA-44" | "ML-DSA-65" | "ML-DSA-87") {
  if (alg === "ML-DSA-44") return ml_dsa44;
  if (alg === "ML-DSA-65") return ml_dsa65;
  return ml_dsa87;
}

export class SigningKeyRing {
  private readonly keys = new Map<string, SigningKeyPair>();
  readonly active: SigningKeyPair;

  constructor(active: SigningKeyPair, previous: readonly SigningKeyPair[] = []) {
    this.active = active;
    this.keys.set(active.kid, active);
    for (const k of previous) {
      this.keys.set(k.kid, k);
    }
  }

  find(kid: string): SigningKeyPair | undefined {
    return this.keys.get(kid);
  }

  rotate(next: SigningKeyPair): SigningKeyRing {
    return new SigningKeyRing(next, Array.from(this.keys.values()));
  }

  toJwks(): { readonly keys: readonly PublicJwk[] } {
    return { keys: Array.from(this.keys.values(), (k) => k.toPublicJwk()) };
  }
}

export interface ExportSignatureManifest {
  readonly format: "seroni-signed-export/v1";
  readonly kid: string;
  readonly algorithm: SigningAlgorithm;
  readonly contentName: string;
  readonly contentType: string;
  readonly contentLength: number;
  readonly sha256: string;
  readonly signedAt: string;
  readonly metadata: Readonly<Record<string, string>>;
  readonly signature: string;
}

export function canonicalExportSigningInput(m: Omit<ExportSignatureManifest, "signature">): Uint8Array {
  let out =
    `${m.format}\n${m.kid}\n${m.algorithm}\n${m.contentName}\n${m.contentType}\n${m.contentLength}\n${m.sha256}\n${m.signedAt}\n`;
  const sortedKeys = Object.keys(m.metadata).sort();
  for (const k of sortedKeys) {
    out += `${k}=${m.metadata[k]!}\n`;
  }
  return new TextEncoder().encode(out);
}

/**
 * Detached signed-export generator & verifier (wire-compatible with Seroni Java
 * `seroni-signed-export/v1` for classical Ed25519, ML-DSA-44/65/87, and Ed25519+ML-DSA-65 hybrid).
 */
export const ExportSigner = {
  signBytes(
    key: SigningKeyPair,
    contentName: string,
    contentType: string,
    data: Uint8Array,
    metadata: Record<string, string> = {},
    signedAt?: Date,
  ): ExportSignatureManifest {
    const sha256 = createHash("sha256").update(data).digest("hex");
    const ts = (signedAt ?? (Current.hasApp() ? Current.app().clock.now() : new Date())).toISOString();
    const unsigned: Omit<ExportSignatureManifest, "signature"> = {
      format: "seroni-signed-export/v1",
      kid: key.kid,
      algorithm: key.algorithm,
      contentName,
      contentType,
      contentLength: data.byteLength,
      sha256,
      signedAt: ts,
      metadata: { ...metadata },
    };
    const sig = key.sign(canonicalExportSigningInput(unsigned));
    return {
      ...unsigned,
      signature: Buffer.from(sig).toString("base64url"),
    };
  },

  verifyBytes(
    keys: SigningKeyRing,
    data: Uint8Array,
    manifest: ExportSignatureManifest,
  ): boolean {
    if (manifest.format !== "seroni-signed-export/v1") return false;
    const key = keys.find(manifest.kid);
    if (!key || key.algorithm !== manifest.algorithm) return false;
    if (data.byteLength !== manifest.contentLength) return false;
    const sha256 = createHash("sha256").update(data).digest("hex");
    if (sha256 !== manifest.sha256) return false;
    const rawSig = Buffer.from(manifest.signature, "base64url");
    return key.verify(canonicalExportSigningInput(manifest), new Uint8Array(rawSig));
  },
} as const;

export interface KemKeyPair {
  readonly kid: string;
  readonly algorithm: KemAlgorithm;
  readonly publicKey: Uint8Array;
  readonly secretKey: Uint8Array;
}

export interface EncryptedEnvelope {
  readonly format: "seroni-pq-envelope/v1";
  readonly kid: string;
  readonly kem: KemAlgorithm;
  readonly enc: string;
  readonly iv: string;
  readonly tag: string;
  readonly ciphertext: string;
}

/**
 * Post-Quantum hybrid envelope encryption using FIPS 203 ML-KEM-768 / ML-KEM-1024
 * paired with AES-256-GCM.
 */
export const PqEnvelope = {
  generateKeyPair(algorithm: KemAlgorithm = "ML-KEM-768", kid?: string): KemKeyPair {
    const kem = algorithm === "ML-KEM-1024" ? ml_kem1024 : ml_kem768;
    const { publicKey, secretKey } = kem.keygen();
    return {
      kid: kid ?? `kem_${randomBytes(8).toString("hex")}`,
      algorithm,
      publicKey,
      secretKey,
    };
  },

  seal(recipient: Pick<KemKeyPair, "kid" | "algorithm" | "publicKey">, plaintext: Uint8Array): EncryptedEnvelope {
    const kem = recipient.algorithm === "ML-KEM-1024" ? ml_kem1024 : ml_kem768;
    const { cipherText, sharedSecret } = kem.encapsulate(recipient.publicKey);
    const dek = createHash("sha256").update(sharedSecret).digest();
    const iv = randomBytes(12);
    const cipher = createCipheriv("aes-256-gcm", dek, iv);
    const encrypted = Buffer.concat([cipher.update(plaintext), cipher.final()]);
    const tag = cipher.getAuthTag();
    return {
      format: "seroni-pq-envelope/v1",
      kid: recipient.kid,
      kem: recipient.algorithm,
      enc: Buffer.from(cipherText).toString("base64url"),
      iv: iv.toString("base64url"),
      tag: tag.toString("base64url"),
      ciphertext: encrypted.toString("base64url"),
    };
  },

  open(recipient: KemKeyPair, envelope: EncryptedEnvelope): Uint8Array {
    if (envelope.format !== "seroni-pq-envelope/v1" || envelope.kem !== recipient.algorithm) {
      throw new Error("Incompatible PQ envelope format or KEM algorithm.");
    }
    const kem = recipient.algorithm === "ML-KEM-1024" ? ml_kem1024 : ml_kem768;
    const sharedSecret = kem.decapsulate(
      new Uint8Array(Buffer.from(envelope.enc, "base64url")),
      recipient.secretKey,
    );
    const dek = createHash("sha256").update(sharedSecret).digest();
    const decipher = createDecipheriv(
      "aes-256-gcm",
      dek,
      Buffer.from(envelope.iv, "base64url"),
    );
    decipher.setAuthTag(Buffer.from(envelope.tag, "base64url"));
    return new Uint8Array(
      Buffer.concat([
        decipher.update(Buffer.from(envelope.ciphertext, "base64url")),
        decipher.final(),
      ]),
    );
  },
} as const;

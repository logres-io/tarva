package dev.seroni.crypto.pq;

import org.jspecify.annotations.Nullable;

/// Digital signature algorithms supported by Seroni Passport, signed exports, and webhooks using
/// JDK 27's built-in JCA providers (zero external crypto dependencies).
public enum SigningAlgorithm {

  /// Classical Ed25519 (`EdDSA`).
  ED25519("EdDSA", "Ed25519", null),

  /// Post-quantum NIST FIPS 204 ML-DSA-44 (Security Category 2).
  ML_DSA_44("ML-DSA-44", "ML-DSA-44", null),

  /// Post-quantum NIST FIPS 204 ML-DSA-65 (Security Category 3 — recommended PQ default).
  ML_DSA_65("ML-DSA-65", "ML-DSA-65", null),

  /// Post-quantum NIST FIPS 204 ML-DSA-87 (Security Category 5).
  ML_DSA_87("ML-DSA-87", "ML-DSA-87", null),

  /// Hybrid dual-signature combining Ed25519 and ML-DSA-65: both signatures must verify.
  HYBRID_ED25519_ML_DSA_65("Ed25519+ML-DSA-65", "Ed25519", "ML-DSA-65");

  private final String id;
  private final String primaryJca;
  private final @Nullable String pqJca;

  SigningAlgorithm(String id, String primaryJca, @Nullable String pqJca) {
    this.id = id;
    this.primaryJca = primaryJca;
    this.pqJca = pqJca;
  }

  /// Canonical algorithm identifier written into JWS headers, JWKS, and export manifests.
  public String id() {
    return id;
  }

  /// Primary JCA algorithm name (`Ed25519` or `ML-DSA-*`).
  public String primaryJca() {
    return primaryJca;
  }

  /// Secondary post-quantum JCA algorithm name for hybrid modes, or empty string when single-alg.
  public String pqJca() {
    return pqJca == null ? "" : pqJca;
  }

  public boolean isHybrid() {
    return pqJca != null;
  }

  public boolean isPostQuantum() {
    return this != ED25519;
  }

  public static SigningAlgorithm fromId(String id) {
    for (SigningAlgorithm alg : values()) {
      if (alg.id.equals(id)) {
        return alg;
      }
    }
    throw new IllegalArgumentException("unsupported signing algorithm: " + id);
  }
}

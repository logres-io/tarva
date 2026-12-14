package dev.seroni.crypto.pq;

/// Post-quantum Key Encapsulation Mechanism algorithms (NIST FIPS 203, JDK 27 JEP 496).
public enum KemAlgorithm {

  /// NIST Level 3 ML-KEM-768 (recommended default).
  ML_KEM_768("ML-KEM-768"),

  /// NIST Level 5 ML-KEM-1024.
  ML_KEM_1024("ML-KEM-1024");

  private final String jcaName;

  KemAlgorithm(String jcaName) {
    this.jcaName = jcaName;
  }

  public String jcaName() {
    return jcaName;
  }

  public static KemAlgorithm fromName(String name) {
    for (KemAlgorithm alg : values()) {
      if (alg.jcaName.equals(name)) {
        return alg;
      }
    }
    throw new IllegalArgumentException("unsupported KEM algorithm: " + name);
  }
}

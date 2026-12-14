package dev.seroni.crypto.pq;

import dev.seroni.ValueBased;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import org.jspecify.annotations.Nullable;

/// A post-quantum ML-KEM keypair for sealing and opening [PqEnvelope]s.
@ValueBased
public record PqKeyPair(
    String kid,
    KemAlgorithm algorithm,
    PublicKey publicKey,
    @Nullable PrivateKey privateKey) {

  public static PqKeyPair generate(String kid, KemAlgorithm algorithm) {
    try {
      KeyPair kp = KeyPairGenerator.getInstance(algorithm.jcaName()).generateKeyPair();
      return new PqKeyPair(kid, algorithm, kp.getPublic(), kp.getPrivate());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("failed generating " + algorithm.jcaName() + " keypair", e);
    }
  }

  public PqKeyPair publicOnly() {
    return new PqKeyPair(kid, algorithm, publicKey, null);
  }
}

package dev.seroni.crypto.pq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class PostQuantumCryptoTest {

  private static final InstantSource CLOCK = InstantSource.fixed(Instant.parse("2026-06-01T12:00:00Z"));

  @Test
  void allAlgorithmsSignVerifyAndDetectTampering() {
    byte[] payload = "seroni-post-quantum-payload".getBytes(StandardCharsets.UTF_8);
    byte[] tampered = "seroni-post-quantum-payloaX".getBytes(StandardCharsets.UTF_8);

    for (SigningAlgorithm alg : SigningAlgorithm.values()) {
      SigningKeyPair kp = SigningKeyPair.generate("kid-" + alg.name(), alg, CLOCK);
      byte[] sig = kp.sign(payload);
      assertThat(kp.verify(payload, sig)).as("verify %s", alg).isTrue();
      assertThat(kp.verify(tampered, sig)).as("reject tampered payload %s", alg).isFalse();

      // Verify using public-only JWK round-trip
      SigningKeyPair pub = SigningKeyPair.fromJwk(kp.toJwk());
      assertThat(pub.verify(payload, sig)).as("public JWK verify %s", alg).isTrue();
      assertThatThrownBy(() -> pub.sign(payload)).isInstanceOf(IllegalStateException.class);
    }
  }

  @Test
  void hybridSignatureRejectsTamperingOfEitherHalf() {
    SigningKeyPair hybrid =
        SigningKeyPair.generate("hyb-1", SigningAlgorithm.HYBRID_ED25519_ML_DSA_65, CLOCK);
    byte[] msg = "dual-signed-document".getBytes(StandardCharsets.UTF_8);
    byte[] sig = hybrid.sign(msg);
    assertThat(hybrid.verify(msg, sig)).isTrue();

    // Hybrid wire format: [2-byte big-endian Ed25519 length][Ed25519 sig (64 bytes)][ML-DSA-65 sig]
    byte[] flipEd25519 = sig.clone();
    flipEd25519[10] ^= 0x01;
    assertThat(hybrid.verify(msg, flipEd25519)).isFalse();

    byte[] flipMlDsa = sig.clone();
    flipMlDsa[flipMlDsa.length - 5] ^= 0x01;
    assertThat(hybrid.verify(msg, flipMlDsa)).isFalse();
  }

  @Test
  void keyRingRotatesPublishesJwksAndRevokesOldKey() {
    SigningKeyPair k1 = SigningKeyPair.generate("k1", SigningAlgorithm.ML_DSA_65, CLOCK);
    SigningKeyPair k2 =
        SigningKeyPair.generate("k2", SigningAlgorithm.HYBRID_ED25519_ML_DSA_65, CLOCK);
    SigningKeyRing ring = SigningKeyRing.of(k1).rotate(k2);

    assertThat(ring.active().kid()).isEqualTo("k2");
    assertThat(ring.find("k1")).isNotNull();
    assertThat(ring.all()).hasSize(2);

    // JWKS round-trip restores verify-only keys for both kids
    SigningKeyRing fromJwks = SigningKeyRing.fromJwks(ring.toJwks());
    assertThat(fromJwks.all()).hasSize(2);
    byte[] msg = "hello-jwks".getBytes(StandardCharsets.UTF_8);
    assertThat(fromJwks.find("k1").verify(msg, k1.sign(msg))).isTrue();
    assertThat(fromJwks.find("k2").verify(msg, k2.sign(msg))).isTrue();

    // Cannot revoke active key, can revoke retired key
    assertThatThrownBy(() -> ring.revoke("k2")).isInstanceOf(IllegalArgumentException.class);
    SigningKeyRing revoked = ring.revoke("k1");
    assertThat(revoked.find("k1")).isNull();
    assertThat(revoked.all()).hasSize(1);
  }

  @Test
  void exportSignerSignsAndVerifiesBytesAndFilesOfflineViaJwks(@TempDir Path dir) throws Exception {
    SigningKeyPair pqKey = SigningKeyPair.generate("exp-pq-1", SigningAlgorithm.ML_DSA_65, CLOCK);
    SigningKeyPair hybridKey =
        SigningKeyPair.generate("exp-hyb-1", SigningAlgorithm.HYBRID_ED25519_ML_DSA_65, CLOCK);
    SigningKeyRing publicRing = SigningKeyRing.fromJwks(SigningKeyRing.of(hybridKey, pqKey).toJwks());

    byte[] csv = "id,amount\n1,100.00\n2,250.50\n".getBytes(StandardCharsets.UTF_8);
    ExportSignatureManifest manifest = ExportSigner.signBytes(
        pqKey, "ledger.csv", "text/csv", csv, Map.of("tenant", "acme", "period", "2026-Q2"), CLOCK);

    ExportSignatureManifest roundTripped = ExportSignatureManifest.fromJson(manifest.toJsonBytes());
    assertThat(roundTripped.algorithm()).isEqualTo("ML-DSA-65");
    assertThat(ExportSigner.verifyBytes(publicRing, csv, roundTripped)).isTrue();

    // Tampered file content fails
    byte[] tamperedCsv = "id,amount\n1,999.99\n2,250.50\n".getBytes(StandardCharsets.UTF_8);
    assertThat(ExportSigner.verifyBytes(publicRing, tamperedCsv, roundTripped)).isFalse();

    // Tampered metadata fails
    ExportSignatureManifest tamperedMeta = new ExportSignatureManifest(
        roundTripped.format(),
        roundTripped.kid(),
        roundTripped.algorithm(),
        roundTripped.contentName(),
        roundTripped.contentType(),
        roundTripped.contentLength(),
        roundTripped.sha256(),
        roundTripped.signedAt(),
        Map.of("tenant", "evil", "period", "2026-Q2"),
        roundTripped.signature());
    assertThat(ExportSigner.verifyBytes(publicRing, csv, tamperedMeta)).isFalse();

    // File streaming with hybrid key
    Path exportFile = dir.resolve("audit-export.jsonl");
    Files.writeString(exportFile, "{\"event\":\"invoice.paid\",\"id\":42}\n");
    ExportSignatureManifest fileManifest = ExportSigner.signFile(
        hybridKey, exportFile, "application/x-ndjson", Map.of("auditor", "kpmg"), CLOCK);
    assertThat(ExportSigner.verifyFile(publicRing, exportFile, fileManifest)).isTrue();
  }

  @Test
  void pqEnvelopeSealsAndOpensWithMlKem768And1024AndDetectsTampering() {
    for (KemAlgorithm alg : KemAlgorithm.values()) {
      PqKeyPair recipient = PqKeyPair.generate("kem-" + alg.name(), alg);
      byte[] secret = "confidential-audit-export-body".getBytes(StandardCharsets.UTF_8);
      PqEnvelope sealed = PqEnvelope.seal(recipient.publicOnly(), secret, Map.of("tenant", "t1"));

      PqEnvelope parsed = PqEnvelope.fromJson(sealed.toJsonBytes());
      assertThat(parsed.open(recipient)).isEqualTo(secret);

      // Tampered metadata breaks GCM AAD authentication
      PqEnvelope badMeta = new PqEnvelope(
          parsed.format(),
          parsed.kid(),
          parsed.kemAlgorithm(),
          parsed.contentAlgorithm(),
          parsed.encapsulation(),
          parsed.iv(),
          parsed.ciphertext(),
          Map.of("tenant", "t2"));
      assertThatThrownBy(() -> badMeta.open(recipient)).isInstanceOf(IllegalArgumentException.class);
    }
  }
}

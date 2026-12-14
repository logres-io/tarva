package dev.seroni.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.config.Env;
import dev.seroni.crypto.pq.SigningAlgorithm;
import dev.seroni.crypto.pq.SigningKeyPair;
import dev.seroni.crypto.pq.SigningKeyRing;
import dev.seroni.foundation.Application;
import dev.seroni.http.Response;
import dev.seroni.testing.TestClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class WebhookSigningTest {

  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
  private static final InstantSource CLOCK = InstantSource.fixed(NOW);

  @Test
  void hmacSigningSupportsDualSecretRotationReplayProtectionAndMiddleware() {
    byte[] payload = "{\"event\":\"invoice.paid\",\"id\":42}".getBytes(StandardCharsets.UTF_8);
    WebhookSignature sigOld = WebhookSigner.signHmac("whsec_old", payload, CLOCK);
    WebhookSignature sigNew = WebhookSigner.signHmac("whsec_new", payload, CLOCK);
    WebhookSignature sigExpired =
        WebhookSigner.signHmac("whsec_new", payload, InstantSource.fixed(NOW.minusSeconds(600)));

    assertThat(WebhookSigner.verifyHmac(
            "whsec_new", "whsec_old", payload, sigNew, Duration.ofMinutes(5), CLOCK))
        .isTrue();
    assertThat(WebhookSigner.verifyHmac(
            "whsec_new", "whsec_old", payload, sigOld, Duration.ofMinutes(5), CLOCK))
        .isTrue();
    assertThat(WebhookSigner.verifyHmac(
            "whsec_new", "whsec_old", payload, sigExpired, Duration.ofMinutes(5), CLOCK))
        .isFalse();

    try (Application app = Application.configure(Env.of(Map.of("APP_ENV", "testing")))
        .withRouting(r -> r.post("/hooks/billing", req -> Response.text("accepted"))
            .middleware(VerifyWebhookSignature.hmac(
                "whsec_new", "whsec_old", Duration.ofMinutes(5), CLOCK)))
        .build()) {
      TestClient client = TestClient.of(app);

      // Missing headers -> 401
      client.post("/hooks/billing", new String(payload, StandardCharsets.UTF_8)).assertStatus(401);

      // Valid current & previous rotated secret -> 200
      client.withHeaders(sigNew.toHeaders())
          .post("/hooks/billing", new String(payload, StandardCharsets.UTF_8))
          .assertOk()
          .assertSee("accepted");

      client.withHeaders(sigOld.toHeaders())
          .post("/hooks/billing", new String(payload, StandardCharsets.UTF_8))
          .assertOk();

      // Tampered payload -> 401
      client.withHeaders(sigNew.toHeaders())
          .post("/hooks/billing", "{\"event\":\"invoice.paid\",\"id\":99}")
          .assertStatus(401);

      // Expired timestamp -> 401
      client.withHeaders(sigExpired.toHeaders())
          .post("/hooks/billing", new String(payload, StandardCharsets.UTF_8))
          .assertStatus(401);
    }
  }

  @Test
  void postQuantumAndHybridWebhookSignaturesVerifyThroughKeyRingMiddleware() {
    SigningKeyPair pqKey = SigningKeyPair.generate("wh-pq-1", SigningAlgorithm.ML_DSA_65, CLOCK);
    SigningKeyPair hybridKey =
        SigningKeyPair.generate("wh-hyb-1", SigningAlgorithm.HYBRID_ED25519_ML_DSA_65, CLOCK);
    SigningKeyRing publicRing = SigningKeyRing.fromJwks(SigningKeyRing.of(hybridKey, pqKey).toJwks());

    String body = "{\"event\":\"payout.settled\"}";
    byte[] payload = body.getBytes(StandardCharsets.UTF_8);
    WebhookSignature pqSig = WebhookSigner.signKey(pqKey, payload, CLOCK);
    WebhookSignature hybSig = WebhookSigner.signKey(hybridKey, payload, CLOCK);

    try (Application app = Application.configure(Env.of(Map.of("APP_ENV", "testing")))
        .withRouting(r -> r.post("/hooks/pq", req -> Response.text("verified"))
            .middleware(VerifyWebhookSignature.keys(publicRing, CLOCK)))
        .build()) {
      TestClient client = TestClient.of(app);

      client.withHeaders(pqSig.toHeaders()).post("/hooks/pq", body).assertOk().assertSee("verified");
      client.withHeaders(hybSig.toHeaders()).post("/hooks/pq", body).assertOk().assertSee("verified");
      client.withHeaders(hybSig.toHeaders()).post("/hooks/pq", body + "!").assertStatus(401);
    }
  }
}

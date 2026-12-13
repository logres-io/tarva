package dev.seroni.webhook;

import dev.seroni.crypto.pq.SigningKeyRing;
import dev.seroni.http.Handler;
import dev.seroni.http.HttpException;
import dev.seroni.http.Middleware;
import dev.seroni.http.Request;
import dev.seroni.http.Response;
import java.time.Duration;
import java.time.InstantSource;
import org.jspecify.annotations.Nullable;

/// Route middleware verifying incoming signed webhook requests (`401 Unauthorized` when missing,
/// expired, or invalid), supporting both shared-secret HMAC-SHA256 (with dual-secret rotation) and
/// post-quantum / hybrid / Ed25519 [SigningKeyRing] verification.
public final class VerifyWebhookSignature implements Middleware {

  private final @Nullable String secret;
  private final @Nullable String previousSecret;
  private final @Nullable SigningKeyRing keyRing;
  private final Duration tolerance;
  private final InstantSource clock;

  private VerifyWebhookSignature(
      @Nullable String secret,
      @Nullable String previousSecret,
      @Nullable SigningKeyRing keyRing,
      Duration tolerance,
      InstantSource clock) {
    this.secret = secret;
    this.previousSecret = previousSecret;
    this.keyRing = keyRing;
    this.tolerance = tolerance;
    this.clock = clock;
  }

  public static VerifyWebhookSignature hmac(String secret, InstantSource clock) {
    return hmac(secret, null, WebhookSigner.DEFAULT_TOLERANCE, clock);
  }

  public static VerifyWebhookSignature hmac(
      String secret, @Nullable String previousSecret, Duration tolerance, InstantSource clock) {
    return new VerifyWebhookSignature(secret, previousSecret, null, tolerance, clock);
  }

  public static VerifyWebhookSignature keys(SigningKeyRing keyRing, InstantSource clock) {
    return keys(keyRing, WebhookSigner.DEFAULT_TOLERANCE, clock);
  }

  public static VerifyWebhookSignature keys(
      SigningKeyRing keyRing, Duration tolerance, InstantSource clock) {
    return new VerifyWebhookSignature(null, null, keyRing, tolerance, clock);
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    String rawTs = request.header(WebhookSignature.TIMESTAMP_HEADER);
    String sig = request.header(WebhookSignature.SIGNATURE_HEADER);
    String alg = request.header(WebhookSignature.ALGORITHM_HEADER);
    String kid = request.header(WebhookSignature.KEY_ID_HEADER);
    if (rawTs == null || sig == null || alg == null) {
      throw new HttpException(401, "Missing webhook signature headers.");
    }
    long ts;
    try {
      ts = Long.parseLong(rawTs.strip());
    } catch (NumberFormatException e) {
      throw new HttpException(401, "Invalid webhook timestamp.");
    }
    WebhookSignature parsed = new WebhookSignature(ts, alg.strip(), kid, sig.strip());
    boolean valid;
    if (keyRing != null) {
      valid = WebhookSigner.verifyKey(keyRing, request.body(), parsed, tolerance, clock);
    } else if (secret != null) {
      valid = WebhookSigner.verifyHmac(secret, previousSecret, request.body(), parsed, tolerance, clock);
    } else {
      valid = false;
    }
    if (!valid) {
      throw new HttpException(401, "Invalid webhook signature.");
    }
    return next.handle(request);
  }
}

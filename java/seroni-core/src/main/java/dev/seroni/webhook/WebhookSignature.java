package dev.seroni.webhook;

import dev.seroni.ValueBased;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Outgoing or incoming webhook signature headers (`X-Seroni-Timestamp`, `X-Seroni-Signature`,
/// `X-Seroni-Signature-Alg`, and optional `X-Seroni-Key-Id`).
@ValueBased
public record WebhookSignature(
    long timestamp,
    String algorithm,
    @Nullable String keyId,
    String signature) {

  public static final String TIMESTAMP_HEADER = "X-Seroni-Timestamp";
  public static final String SIGNATURE_HEADER = "X-Seroni-Signature";
  public static final String ALGORITHM_HEADER = "X-Seroni-Signature-Alg";
  public static final String KEY_ID_HEADER = "X-Seroni-Key-Id";

  /// Returns the HTTP headers to attach to an outbound webhook request.
  public Map<String, String> toHeaders() {
    Map<String, String> headers = new LinkedHashMap<>(4);
    headers.put(TIMESTAMP_HEADER, Long.toString(timestamp));
    headers.put(SIGNATURE_HEADER, signature);
    headers.put(ALGORITHM_HEADER, algorithm);
    if (keyId != null && !keyId.isEmpty()) {
      headers.put(KEY_ID_HEADER, keyId);
    }
    return Map.copyOf(headers);
  }
}

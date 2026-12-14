package dev.seroni.crypto.pq;

import dev.seroni.ValueBased;
import dev.seroni.json.Json;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;

/// Detached JSON signature manifest for a signed export (CSV, JSON, archive, audit log, etc.),
/// supporting classical (`Ed25519`), post-quantum (`ML-DSA-44`/`65`/`87`), and hybrid signatures.
@ValueBased
public record ExportSignatureManifest(
    String format,
    String kid,
    String algorithm,
    String contentName,
    String contentType,
    long contentLength,
    String sha256,
    Instant signedAt,
    Map<String, String> metadata,
    String signature) {

  public static final String FORMAT = "seroni-signed-export/v1";

  public ExportSignatureManifest {
    metadata = Map.copyOf(metadata);
  }

  public byte[] toJsonBytes() {
    return Json.bytes(this);
  }

  public static ExportSignatureManifest fromJson(byte[] json) {
    return Json.read(json, ExportSignatureManifest.class);
  }

  byte[] canonicalSigningInput() {
    StringBuilder sb = new StringBuilder(256);
    sb.append(format).append('\n')
        .append(kid).append('\n')
        .append(algorithm).append('\n')
        .append(contentName).append('\n')
        .append(contentType).append('\n')
        .append(contentLength).append('\n')
        .append(sha256).append('\n')
        .append(signedAt).append('\n');
    TreeMap<String, String> sorted = new TreeMap<>(metadata);
    for (Map.Entry<String, String> e : sorted.entrySet()) {
      sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
    }
    return sb.toString().getBytes(StandardCharsets.UTF_8);
  }
}

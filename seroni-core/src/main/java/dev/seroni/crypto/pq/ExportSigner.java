package dev.seroni.crypto.pq;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;

/// Signs and verifies exported files, streams, and byte arrays using classical (`Ed25519`),
/// post-quantum (`ML-DSA-44`/`65`/`87`), or hybrid (`Ed25519+ML-DSA-65`) keys.
///
/// Streaming APIs compute the SHA-256 digest incrementally without buffering the export in memory.
public final class ExportSigner {

  private static final Base64.Encoder B64_URL = Base64.getUrlEncoder().withoutPadding();
  private static final Base64.Decoder B64_URL_DEC = Base64.getUrlDecoder();
  private static final HexFormat HEX = HexFormat.of();

  private ExportSigner() {}

  public static ExportSignatureManifest signBytes(
      SigningKeyPair key,
      String contentName,
      String contentType,
      byte[] data,
      Map<String, String> metadata,
      InstantSource clock) {
    return signStream(
        key, contentName, contentType, new ByteArrayInputStream(data), metadata, clock);
  }

  public static ExportSignatureManifest signFile(
      SigningKeyPair key,
      Path file,
      String contentType,
      Map<String, String> metadata,
      InstantSource clock) {
    Path fileName = file.getFileName();
    String name = fileName == null ? "export" : fileName.toString();
    try (InputStream in = Files.newInputStream(file)) {
      return signStream(key, name, contentType, in, metadata, clock);
    } catch (IOException e) {
      throw new UncheckedIOException("failed reading export file " + file, e);
    }
  }

  public static ExportSignatureManifest signStream(
      SigningKeyPair key,
      String contentName,
      String contentType,
      InputStream data,
      Map<String, String> metadata,
      InstantSource clock) {
    DigestResult digest = digestStream(data);
    Instant signedAt = clock.instant();
    ExportSignatureManifest unsigned = new ExportSignatureManifest(
        ExportSignatureManifest.FORMAT,
        key.kid(),
        key.algorithm().id(),
        contentName,
        contentType,
        digest.length(),
        digest.sha256Hex(),
        signedAt,
        metadata,
        "");
    byte[] sig = key.sign(unsigned.canonicalSigningInput());
    return new ExportSignatureManifest(
        unsigned.format(),
        unsigned.kid(),
        unsigned.algorithm(),
        unsigned.contentName(),
        unsigned.contentType(),
        unsigned.contentLength(),
        unsigned.sha256(),
        unsigned.signedAt(),
        unsigned.metadata(),
        B64_URL.encodeToString(sig));
  }

  public static boolean verifyBytes(
      SigningKeyRing keys, byte[] data, ExportSignatureManifest manifest) {
    return verifyStream(keys, new ByteArrayInputStream(data), manifest);
  }

  public static boolean verifyFile(
      SigningKeyRing keys, Path file, ExportSignatureManifest manifest) {
    try (InputStream in = Files.newInputStream(file)) {
      return verifyStream(keys, in, manifest);
    } catch (IOException e) {
      throw new UncheckedIOException("failed reading export file " + file, e);
    }
  }

  public static boolean verifyStream(
      SigningKeyRing keys, InputStream data, ExportSignatureManifest manifest) {
    if (!ExportSignatureManifest.FORMAT.equals(manifest.format())) {
      return false;
    }
    SigningKeyPair key = keys.find(manifest.kid());
    if (key == null || !key.algorithm().id().equals(manifest.algorithm())) {
      return false;
    }
    DigestResult digest = digestStream(data);
    if (digest.length() != manifest.contentLength()
        || !digest.sha256Hex().equals(manifest.sha256())) {
      return false;
    }
    byte[] sig;
    try {
      sig = B64_URL_DEC.decode(manifest.signature());
    } catch (IllegalArgumentException e) {
      return false;
    }
    return key.verify(manifest.canonicalSigningInput(), sig);
  }

  private static DigestResult digestStream(InputStream in) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      byte[] buf = new byte[8192];
      long total = 0;
      int read;
      while ((read = in.read(buf)) != -1) {
        md.update(buf, 0, read);
        total += read;
      }
      return new DigestResult(total, HEX.formatHex(md.digest()));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    } catch (IOException e) {
      throw new UncheckedIOException("failed hashing export stream", e);
    }
  }
}

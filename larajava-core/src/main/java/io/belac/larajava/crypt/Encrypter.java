package io.belac.larajava.crypt;

import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;
import io.belac.larajava.json.Json;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/// Authenticated AES encryption compatible with Laravel's `APP_KEY` / `APP_PREVIOUS_KEYS` /
/// `APP_CIPHER` model: AES-CBC with HMAC-SHA256 (verified in constant time) or AES-GCM.
///
/// Register once at boot:
/// ```java
/// Application.configure().withServices(Encrypter.KEY, Encrypter::boot)
/// ```
public final class Encrypter {

  /// The service key `Crypt`, `EncryptCookies` and `StartSession` read.
  public static final ServiceKey<Encrypter> KEY = ServiceKey.create("encrypter");

  private static final int GCM_TAG_BITS = 128;
  private static final int GCM_TAG_BYTES = GCM_TAG_BITS / 8;
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final HexFormat HEX = HexFormat.of();

  private final Cipher cipher;
  private final EncryptionKey key;
  private final List<EncryptionKey> previousKeys;

  private Encrypter(Cipher cipher, EncryptionKey key, List<EncryptionKey> previousKeys) {
    this.cipher = cipher;
    this.key = key;
    this.previousKeys = previousKeys;
  }

  /// The service factory: reads [EncryptionConfig] from the app's config.
  public static Encrypter boot(BootContext ctx) {
    return of(EncryptionConfig.from(ctx.config()));
  }

  public static Encrypter of(EncryptionConfig config) {
    return new Encrypter(config.cipher(), config.key(), config.previousKeys());
  }

  /// Generates a random `base64:...` key for the given cipher.
  public static String generateKey(Cipher cipher) {
    byte[] bytes = new byte[cipher.keyBytes()];
    RANDOM.nextBytes(bytes);
    return "base64:" + Base64.getEncoder().encodeToString(bytes);
  }

  /// Generates a random `base64:...` key for the default cipher (`AES-256-CBC`).
  public static String generateKey() {
    return generateKey(Cipher.AES_256_CBC);
  }

  public Cipher cipher() {
    return cipher;
  }

  /// Encrypts a string using the current key and returns the base64-encoded Laravel payload.
  public String encryptString(String plaintext) {
    byte[] iv = new byte[cipher.ivBytes()];
    RANDOM.nextBytes(iv);
    byte[] plain = plaintext.getBytes(StandardCharsets.UTF_8);
    String ivB64 = Base64.getEncoder().encodeToString(iv);
    String valueB64;
    String macHex;
    String tagB64;
    try {
      if (cipher.isGcm()) {
        javax.crypto.Cipher jce = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        jce.init(
            javax.crypto.Cipher.ENCRYPT_MODE, key.aesKey(), new GCMParameterSpec(GCM_TAG_BITS, iv));
        byte[] combined = jce.doFinal(plain);
        int cipherLen = combined.length - GCM_TAG_BYTES;
        byte[] ciphertext = Arrays.copyOf(combined, cipherLen);
        byte[] tag = Arrays.copyOfRange(combined, cipherLen, combined.length);
        valueB64 = Base64.getEncoder().encodeToString(ciphertext);
        macHex = "";
        tagB64 = Base64.getEncoder().encodeToString(tag);
      } else {
        javax.crypto.Cipher jce = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding");
        jce.init(javax.crypto.Cipher.ENCRYPT_MODE, key.aesKey(), new IvParameterSpec(iv));
        byte[] ciphertext = jce.doFinal(plain);
        valueB64 = Base64.getEncoder().encodeToString(ciphertext);
        macHex = mac(ivB64, valueB64, key);
        tagB64 = "";
      }
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("encryption failed", e);
    }
    Map<String, String> envelope = new LinkedHashMap<>(4);
    envelope.put("iv", ivB64);
    envelope.put("value", valueB64);
    envelope.put("mac", macHex);
    envelope.put("tag", tagB64);
    return Base64.getEncoder().encodeToString(Json.bytes(envelope));
  }

  /// Decrypts a string encrypted by [#encryptString(String)], trying the current key then any
  /// previous keys.
  public String decryptString(String payload) {
    return decryptStringResult(payload).value();
  }

  /// Like [#decryptString(String)], also reporting whether a key from `APP_PREVIOUS_KEYS` was used.
  public Decrypted decryptStringResult(String payload) {
    JsonNode node = parseEnvelope(payload);
    String ivB64 = textField(node, "iv");
    String valueB64 = textField(node, "value");
    String macHex = optionalTextField(node, "mac");
    String tagB64 = optionalTextField(node, "tag");
    byte[] iv = decodeBase64(ivB64, "iv");
    if (iv.length != cipher.ivBytes()) {
      throw new DecryptException("the payload IV length is invalid");
    }
    byte[] ciphertext = decodeBase64(valueB64, "value");
    byte[] tag = cipher.isGcm() ? decodeBase64(tagB64, "tag") : new byte[0];
    if (cipher.isGcm() && tag.length != GCM_TAG_BYTES) {
      throw new DecryptException("the payload tag is invalid");
    }
    try {
      return new Decrypted(decryptWith(key, iv, ivB64, ciphertext, valueB64, macHex, tag), false);
    } catch (DecryptException firstFailure) {
      for (EncryptionKey prev : previousKeys) {
        try {
          return new Decrypted(
              decryptWith(prev, iv, ivB64, ciphertext, valueB64, macHex, tag), true);
        } catch (DecryptException ignored) {
          // try next rotated key
        }
      }
      throw firstFailure;
    }
  }

  /// Encrypts any value that encodes to JSON.
  public String encrypt(Object value) {
    return encryptString(Json.string(value));
  }

  /// Decrypts a JSON value encrypted by [#encrypt(Object)].
  public <T> T decrypt(String payload, Class<T> type) {
    String json = decryptString(payload);
    try {
      return Json.read(json.getBytes(StandardCharsets.UTF_8), type);
    } catch (JacksonException e) {
      throw new DecryptException("the decrypted payload could not be read as " + type.getSimpleName(), e);
    }
  }

  /// Computes a hex HMAC-SHA256 using the current key (used to bind cookie values to their names).
  public String hmacHex(String input) {
    return hmacHex(input, key);
  }

  /// Checks whether `prefix` matches the HMAC-SHA256 of `input` under the current key or any
  /// previous key, in constant time.
  public boolean verifyHmacHex(String input, String prefix) {
    byte[] given = prefix.getBytes(StandardCharsets.US_ASCII);
    if (MessageDigest.isEqual(hmacHex(input, key).getBytes(StandardCharsets.US_ASCII), given)) {
      return true;
    }
    for (EncryptionKey prev : previousKeys) {
      if (MessageDigest.isEqual(hmacHex(input, prev).getBytes(StandardCharsets.US_ASCII), given)) {
        return true;
      }
    }
    return false;
  }

  private String decryptWith(
      EncryptionKey candidate,
      byte[] iv,
      String ivB64,
      byte[] ciphertext,
      String valueB64,
      String macHex,
      byte[] tag) {
    try {
      if (cipher.isGcm()) {
        byte[] combined = new byte[ciphertext.length + tag.length];
        System.arraycopy(ciphertext, 0, combined, 0, ciphertext.length);
        System.arraycopy(tag, 0, combined, ciphertext.length, tag.length);
        javax.crypto.Cipher jce = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        jce.init(
            javax.crypto.Cipher.DECRYPT_MODE,
            candidate.aesKey(),
            new GCMParameterSpec(GCM_TAG_BITS, iv));
        return new String(jce.doFinal(combined), StandardCharsets.UTF_8);
      }
      if (macHex.isEmpty()) {
        throw new DecryptException("the MAC is missing");
      }
      String expected = mac(ivB64, valueB64, candidate);
      if (!MessageDigest.isEqual(
          expected.getBytes(StandardCharsets.US_ASCII),
          macHex.getBytes(StandardCharsets.US_ASCII))) {
        throw new DecryptException("the MAC is invalid");
      }
      javax.crypto.Cipher jce = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding");
      jce.init(javax.crypto.Cipher.DECRYPT_MODE, candidate.aesKey(), new IvParameterSpec(iv));
      return new String(jce.doFinal(ciphertext), StandardCharsets.UTF_8);
    } catch (DecryptException e) {
      throw e;
    } catch (GeneralSecurityException e) {
      throw new DecryptException("could not decrypt the payload", e);
    }
  }

  private static String mac(String ivB64, String valueB64, EncryptionKey k)
      throws GeneralSecurityException {
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(k.hmacKey());
    mac.update(ivB64.getBytes(StandardCharsets.US_ASCII));
    mac.update(valueB64.getBytes(StandardCharsets.US_ASCII));
    return HEX.formatHex(mac.doFinal());
  }

  private static String hmacHex(String input, EncryptionKey k) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(k.hmacKey());
      return HEX.formatHex(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HMAC computation failed", e);
    }
  }

  private static JsonNode parseEnvelope(String payload) {
    if (payload.isEmpty()) {
      throw new DecryptException("the payload is empty");
    }
    byte[] jsonBytes;
    try {
      jsonBytes = Base64.getDecoder().decode(payload);
    } catch (IllegalArgumentException e) {
      throw new DecryptException("the payload is not valid base64", e);
    }
    try {
      JsonNode node = Json.tree(jsonBytes);
      if (node == null || !node.isObject()) {
        throw new DecryptException("the payload is invalid");
      }
      return node;
    } catch (JacksonException e) {
      throw new DecryptException("the payload is invalid JSON", e);
    }
  }

  private static String textField(JsonNode node, String name) {
    JsonNode field = node.get(name);
    if (field == null || !field.isString() || field.asString().isEmpty()) {
      throw new DecryptException("the payload field '" + name + "' is missing");
    }
    return field.asString();
  }

  private static String optionalTextField(JsonNode node, String name) {
    JsonNode field = node.get(name);
    return field != null && field.isString() ? field.asString() : "";
  }

  private static byte[] decodeBase64(String encoded, String name) {
    try {
      return Base64.getDecoder().decode(encoded);
    } catch (IllegalArgumentException e) {
      throw new DecryptException("the payload field '" + name + "' is not valid base64", e);
    }
  }
}

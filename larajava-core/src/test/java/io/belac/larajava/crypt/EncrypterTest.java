package io.belac.larajava.crypt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Config;
import io.belac.larajava.config.ConfigException;
import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.json.Json;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class EncrypterTest {

  @ParameterizedTest
  @EnumSource(Cipher.class)
  void encryptsAndDecryptsStringsAndRecordsForEveryCipher(Cipher cipher) {
    String key = Encrypter.generateKey(cipher);
    Encrypter encrypter = Encrypter.of(EncryptionConfig.of(key, cipher));

    String encrypted1 = encrypter.encryptString("hello secret world");
    String encrypted2 = encrypter.encryptString("hello secret world");
    assertThat(encrypted1).isNotEqualTo(encrypted2);
    assertThat(encrypted1).doesNotContain("hello secret world");

    Decrypted decrypted = encrypter.decryptStringResult(encrypted1);
    assertThat(decrypted.value()).isEqualTo("hello secret world");
    assertThat(decrypted.usesPreviousKey()).isFalse();

    SecretPayload payload = new SecretPayload("tok_abc", "ref_xyz", 3600L);
    String encObj = encrypter.encrypt(payload);
    assertThat(encrypter.decrypt(encObj, SecretPayload.class)).isEqualTo(payload);
  }

  @Test
  void supportsKeyRotationWithAppPreviousKeys() {
    String oldKey = Encrypter.generateKey();
    String newKey = Encrypter.generateKey();

    Encrypter oldEnc = Encrypter.of(EncryptionConfig.of(oldKey));
    String oldCiphertext = oldEnc.encryptString("legacy-token");

    Config rotatedConfig = new Config(Env.of(Map.of(
        "APP_KEY", newKey,
        "APP_PREVIOUS_KEYS", oldKey)));
    Encrypter rotated = Encrypter.of(EncryptionConfig.from(rotatedConfig));

    Decrypted fromOld = rotated.decryptStringResult(oldCiphertext);
    assertThat(fromOld.value()).isEqualTo("legacy-token");
    assertThat(fromOld.usesPreviousKey()).isTrue();

    String freshCiphertext = rotated.encryptString("new-token");
    Decrypted fromNew = rotated.decryptStringResult(freshCiphertext);
    assertThat(fromNew.value()).isEqualTo("new-token");
    assertThat(fromNew.usesPreviousKey()).isFalse();

    // Old encrypter cannot decrypt ciphertext produced under the new key.
    assertThatThrownBy(() -> oldEnc.decryptString(freshCiphertext))
        .isInstanceOf(DecryptException.class);
  }

  @ParameterizedTest
  @EnumSource(Cipher.class)
  void rejectsTamperedCiphertextAndInvalidEnvelopes(Cipher cipher) {
    Encrypter encrypter = Encrypter.of(EncryptionConfig.of(Encrypter.generateKey(cipher), cipher));
    String payload = encrypter.encryptString("important");

    // Flip a character inside the decoded JSON value field.
    String decoded = new String(Base64.getDecoder().decode(payload), StandardCharsets.UTF_8);
    int idx = decoded.indexOf("\"value\":\"") + 9;
    char flipped = decoded.charAt(idx) == 'A' ? 'B' : 'A';
    String tamperedJson = decoded.substring(0, idx) + flipped + decoded.substring(idx + 1);
    String tampered = Base64.getEncoder().encodeToString(tamperedJson.getBytes(StandardCharsets.UTF_8));

    assertThatThrownBy(() -> encrypter.decryptString(tampered))
        .isInstanceOf(DecryptException.class);
    assertThatThrownBy(() -> encrypter.decryptString("not-base64!!!"))
        .isInstanceOf(DecryptException.class);
    assertThatThrownBy(() -> encrypter.decryptString(""))
        .isInstanceOf(DecryptException.class);
  }

  @Test
  void encryptedWrapperIsRedactedAndRefusesJsonSerialization() {
    Encrypted<String> secret = Encrypted.of("ghp_super_secret_token");

    assertThat(secret.value()).isEqualTo("ghp_super_secret_token");
    assertThat(secret.usesPreviousKey()).isFalse();
    assertThat(secret.toString()).isEqualTo("Encrypted([redacted])");
    assertThat(secret.toString()).doesNotContain("ghp_");

    assertThatThrownBy(() -> Json.string(secret))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Encrypted values cannot be serialized to JSON");

    EncryptionKey key = EncryptionKey.parse(Encrypter.generateKey(), Cipher.AES_256_CBC, "APP_KEY");
    assertThat(key.toString()).isEqualTo("EncryptionKey([redacted])");
  }

  @Test
  void cryptFacadeWorksInsideBootedApplication() throws Exception {
    Application app = Application.configure(Env.of(Map.of("APP_KEY", Encrypter.generateKey())))
        .withServices(Encrypter.KEY, Encrypter::boot)
        .build();
    try {
      String roundTrip = app.call(() -> {
        String cipher = Crypt.encryptString("api-secret");
        return Crypt.decryptString(cipher);
      });
      assertThat(roundTrip).isEqualTo("api-secret");
    } finally {
      app.close();
    }
  }

  @Test
  void rejectsMissingOrWrongLengthKeysAndUnknownCiphers() {
    assertThatThrownBy(() -> EncryptionConfig.from(new Config(Env.of(Map.of()))))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("APP_KEY");
    assertThatThrownBy(() -> EncryptionConfig.from(new Config(Env.of(Map.of(
            "APP_KEY", "base64:" + Base64.getEncoder().encodeToString(new byte[16]),
            "APP_CIPHER", "AES-256-CBC")))))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("32 bytes");
    assertThatThrownBy(() -> Cipher.parse("DES-EDE"))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("APP_CIPHER");
  }
}

package io.belac.larajava.hash;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.config.ConfigException;
import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class Argon2idTest {

  @Test
  void blake2bMatchesRfc7693TestVector() {
    byte[] digest = Blake2b.hash(64, "abc".getBytes(StandardCharsets.UTF_8));
    assertThat(HexFormat.of().formatHex(digest))
        .isEqualTo(
            "ba80a53f981c4d0d6a2797b69f12f6e94c212f14685ac4b74b12bb6fdbffa2d1"
                + "7d87c5392aab792dc252d5de4533cc9518d38aa8dbf1925ab92386edd4009923");
  }

  @Test
  void argon2idMatchesRfc9106Section53TestVector() {
    byte[] password = new byte[32];
    Arrays.fill(password, (byte) 0x01);
    byte[] salt = new byte[16];
    Arrays.fill(salt, (byte) 0x02);
    byte[] secret = new byte[8];
    Arrays.fill(secret, (byte) 0x03);
    byte[] assocData = new byte[12];
    Arrays.fill(assocData, (byte) 0x04);

    byte[] tag = Argon2id.hashRaw(password, salt, secret, assocData, 32, 3, 4, 32);
    assertThat(HexFormat.of().formatHex(tag))
        .isEqualTo("0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659");
  }

  @Test
  void hasherArgon2idHashesVerifiesAndDetectsRehash() {
    try (Threads threads = Threads.create(1)) {
      Hasher argon = Hasher.argon2id(1024, 1, 1, threads);
      Hasher bcrypt = Hasher.of(4, threads);

      PasswordHash argonHash = argon.make("correct-horse-battery-staple");
      assertThat(argonHash.value()).startsWith("$argon2id$v=19$m=1024,t=1,p=1$");
      assertThat(argon.check("correct-horse-battery-staple", argonHash)).isTrue();
      assertThat(argon.check("wrong-password", argonHash)).isFalse();
      assertThat(argon.needsRehash(argonHash)).isFalse();

      // Cross-driver verification: Argon2id hasher still verifies legacy bcrypt hashes and flags rehash.
      PasswordHash legacyBcrypt = bcrypt.make("legacy-secret");
      assertThat(argon.check("legacy-secret", legacyBcrypt)).isTrue();
      assertThat(argon.check("nope", legacyBcrypt)).isFalse();
      assertThat(argon.needsRehash(legacyBcrypt)).isTrue();

      // And bcrypt hasher still verifies Argon2id hashes while flagging rehash.
      assertThat(bcrypt.check("correct-horse-battery-staple", argonHash)).isTrue();
      assertThat(bcrypt.needsRehash(argonHash)).isTrue();

      // Changing Argon2id cost parameters triggers needsRehash.
      Hasher stronger = Hasher.argon2id(2048, 2, 1, threads);
      assertThat(stronger.check("correct-horse-battery-staple", argonHash)).isTrue();
      assertThat(stronger.needsRehash(argonHash)).isTrue();
    }
  }

  @Test
  void bootsArgon2idFromConfigAndRejectsInvalidDriver() {
    try (Application app =
        Application.configure(
                Env.of(
                    Map.of(
                        "APP_ENV", "testing",
                        "HASH_DRIVER", "argon2id",
                        "ARGON2_MEMORY", "512",
                        "ARGON2_TIME", "2",
                        "ARGON2_THREADS", "1")))
            .withServices(Hasher.KEY, Hasher::boot)
            .build()) {
      app.run(
          () -> {
            Hasher hasher = Hasher.KEY.get();
            assertThat(hasher.driver()).isEqualTo(HashDriver.ARGON2ID);
            assertThat(hasher.argon2MemoryKiB()).isEqualTo(512);
            assertThat(hasher.argon2TimeCost()).isEqualTo(2);
            PasswordHash hashed = hasher.make("s3cr3t");
            assertThat(hasher.check("s3cr3t", hashed)).isTrue();
          });
    }

    assertThatThrownBy(
            () ->
                Application.configure(
                        Env.of(Map.of("APP_ENV", "testing", "HASH_DRIVER", "md5")))
                    .withServices(Hasher.KEY, Hasher::boot)
                    .build())
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("HASH_DRIVER");
  }
}

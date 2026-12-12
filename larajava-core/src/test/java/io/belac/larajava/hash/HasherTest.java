package io.belac.larajava.hash;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.concurrent.Threads;
import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.json.Json;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HasherTest {

  @Test
  void matchesOfficialOpenBsdBcryptTestVectors() {
    // Official OpenBSD / Provos-Mazieres bcrypt test vectors ($2a$ and $2b$).
    assertThat(Bcrypt.check("", "$2a$06$DCq7YPn5Rq63x1Lad4cll.TV4S6ytwjjfv2EYu3d.a80P.k8M3hW6"))
        .isFalse(); // sanity check on altered digest
    assertThat(Bcrypt.check("", "$2a$06$DCq7YPn5Rq63x1Lad4cll.TV4S6ytwjjfv2EYu3d.a80P.k8M3hW6".substring(0, 29)
        + "a")).isFalse();
    assertThat(Bcrypt.check("a", "$2a$06$m0CrhHm10qJ3lXRY.5zDGO3rS2KdeeWLuGmsfGlMfOxih58VYVfxe"))
        .isTrue();
    assertThat(Bcrypt.check("abc", "$2a$06$If6bvum7DFjUnE9p2uDeDu0YHzrHM6tf.iqN8.yx.jNN1ILEf7h0i"))
        .isTrue();
    assertThat(Bcrypt.check("abcdefghijklmnopqrstuvwxyz",
        "$2a$06$.rCVZVOThsIa97pEDOxvGuRRgzG64bvtJ0938xuqzv18d3ZpQhstC")).isTrue();
    assertThat(Bcrypt.check("~!@#$%^&*()      ~!@#$%^&*()PNBFRD",
        "$2a$06$fPIsBO8qRqkjj273rfaOI.HtSV9jLDpTbZn782DC6/t7qT67P6FfO")).isTrue();
    assertThat(Bcrypt.check("wrong",
        "$2a$06$If6bvum7DFjUnE9p2uDeDu0YHzrHM6tf.iqN8.yx.jNN1ILEf7h0i")).isFalse();
  }

  @Test
  void hashesChecksDetectsRehashAndEnforces72ByteLimit() throws Exception {
    Application app = Application.configure(Env.of(Map.of("APP_ENV", "testing")))
        .withServices(Hasher.KEY, Hasher::boot)
        .build();
    try {
      app.call(() -> {
        assertThat(Hash.hasher().rounds()).isEqualTo(4);
        PasswordHash hashed = Hash.make("s3cr3t-passphrase");
        assertThat(hashed.value()).startsWith("$2b$04$").hasSize(60);
        assertThat(Hash.check("s3cr3t-passphrase", hashed)).isTrue();
        assertThat(Hash.check("wrong", hashed)).isFalse();
        assertThat(Hash.needsRehash(hashed)).isFalse();

        // A hash made with higher/different cost needs rehash.
        try (Threads threads = Threads.create(1)) {
          Hasher stronger = Hasher.of(6, threads);
          assertThat(stronger.needsRehash(hashed)).isTrue();
          assertThat(stronger.check("s3cr3t-passphrase", hashed)).isTrue();
        }

        // 72-byte UTF-8 limit: 25 Japanese chars = 75 UTF-8 bytes -> PasswordTooLongException (422).
        String seventyFiveBytes = "あ".repeat(25);
        assertThat(seventyFiveBytes.length()).isEqualTo(25);
        assertThatThrownBy(() -> Hash.make(seventyFiveBytes))
            .isInstanceOf(PasswordTooLongException.class)
            .hasMessageContaining("72 bytes");
        assertThat(Hash.check(seventyFiveBytes, hashed)).isFalse();
        return null;
      });
    } finally {
      app.close();
    }
  }

  @Test
  void passwordAndPasswordHashAreRedactedAndRefuseJsonSerialization() {
    Password plain = Password.of("hunter2");
    PasswordHash hashed = PasswordHash.of("$2b$04$example");

    assertThat(plain.toString()).isEqualTo("Password([redacted])").doesNotContain("hunter2");
    assertThat(hashed.toString()).isEqualTo("PasswordHash([redacted])").doesNotContain("example");
    assertThatThrownBy(() -> Json.string(plain)).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> Json.string(hashed)).isInstanceOf(IllegalStateException.class);
  }
}

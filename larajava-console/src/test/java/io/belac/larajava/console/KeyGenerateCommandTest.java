package io.belac.larajava.console;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.crypt.Cipher;
import io.belac.larajava.crypt.EncryptionKey;
import io.belac.larajava.foundation.Application;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

class KeyGenerateCommandTest {

  @Test
  void writesKeyRefusesOverwriteWithoutForceAndSupportsShow(@TempDir Path dir) throws Exception {
    Path envFile = dir.resolve(".env");
    Files.writeString(envFile, "APP_NAME=Demo\nAPP_KEY=\n");
    Application app = Application.configure(Env.of(Map.of("APP_CIPHER", "AES-256-GCM"))).build();
    try {
      // --show prints a valid base64 key without modifying .env
      StringWriter showOut = new StringWriter();
      CommandLine showCli = new CommandLine(new KeyGenerateCommand(app, envFile))
          .setOut(new PrintWriter(showOut));
      assertThat(showCli.execute("--show")).isZero();
      String shown = showOut.toString().strip();
      assertThat(shown).startsWith("base64:");
      assertThat(EncryptionKey.parse(shown, Cipher.AES_256_GCM, "APP_KEY").length()).isEqualTo(32);
      assertThat(Files.readString(envFile)).contains("APP_KEY=\n");

      // Without --show, writes key into empty APP_KEY=
      StringWriter writeOut = new StringWriter();
      CommandLine writeCli = new CommandLine(new KeyGenerateCommand(app, envFile))
          .setOut(new PrintWriter(writeOut));
      assertThat(writeCli.execute()).isZero();
      String firstContent = Files.readString(envFile);
      assertThat(firstContent).contains("APP_KEY=base64:");

      // Second run without --force fails and preserves existing key
      StringWriter errOut = new StringWriter();
      CommandLine refuseCli = new CommandLine(new KeyGenerateCommand(app, envFile))
          .setErr(new PrintWriter(errOut));
      assertThat(refuseCli.execute()).isEqualTo(1);
      assertThat(errOut.toString()).contains("--force");
      assertThat(Files.readString(envFile)).isEqualTo(firstContent);

      // With --force, replaces the existing key
      CommandLine forceCli = new CommandLine(new KeyGenerateCommand(app, envFile))
          .setOut(new PrintWriter(new StringWriter()));
      assertThat(forceCli.execute("--force")).isZero();
      assertThat(Files.readString(envFile)).isNotEqualTo(firstContent).contains("APP_KEY=base64:");
    } finally {
      app.close();
    }
  }
}

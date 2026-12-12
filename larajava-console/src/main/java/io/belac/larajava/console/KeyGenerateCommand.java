package io.belac.larajava.console;

import io.belac.larajava.crypt.Cipher;
import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.foundation.Application;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/// Generates a random `APP_KEY` for the configured `APP_CIPHER`.
@Command(name = "key:generate", description = "Set the application encryption key")
final class KeyGenerateCommand implements Callable<Integer> {

  private final Application app;
  private final Path envFile;

  @Option(names = "--show", description = "Display the key instead of modifying .env")
  private boolean show;

  @Option(names = "--force", description = "Overwrite an existing APP_KEY in .env")
  private boolean force;

  @Spec
  private CommandSpec spec;

  KeyGenerateCommand(Application app) {
    this(app, Path.of(".env").toAbsolutePath());
  }

  KeyGenerateCommand(Application app, Path envFile) {
    this.app = app;
    this.envFile = envFile;
  }

  @Override
  public Integer call() throws IOException {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    Cipher cipher = Cipher.parse(app.config().string("app.cipher", Cipher.AES_256_CBC.label()));
    String generated = Encrypter.generateKey(cipher);
    if (show) {
      out.println(generated);
      return 0;
    }
    String existing = Files.exists(envFile)
        ? Files.readString(envFile, StandardCharsets.UTF_8)
        : "";
    String updated = updateEnv(existing, generated);
    if (updated == null) {
      err.println("APP_KEY is already set. Pass --force to replace it.");
      return 1;
    }
    Files.writeString(envFile, updated, StandardCharsets.UTF_8);
    out.println("Application key set successfully.");
    return 0;
  }

  private @Nullable String updateEnv(String content, String key) {
    String[] lines = content.isEmpty() ? new String[0] : content.split("\n", -1);
    StringBuilder out = new StringBuilder(content.length() + key.length() + 16);
    boolean found = false;
    for (int i = 0; i < lines.length; i++) {
      String line = lines[i];
      if (line.startsWith("APP_KEY=")) {
        String current = line.substring("APP_KEY=".length()).strip();
        if (!current.isEmpty() && !force) {
          return null;
        }
        out.append("APP_KEY=").append(key);
        found = true;
      } else {
        out.append(line);
      }
      if (i + 1 < lines.length) {
        out.append('\n');
      }
    }
    if (!found) {
      if (!out.isEmpty() && out.charAt(out.length() - 1) != '\n') {
        out.append('\n');
      }
      out.append("APP_KEY=").append(key).append('\n');
    }
    return out.toString();
  }
}

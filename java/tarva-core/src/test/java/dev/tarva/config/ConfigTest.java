package dev.tarva.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigTest {

  @Test
  void parsesTheDotEnvForms() {
    String file = """
        # a comment
        APP_NAME=Tarva
        export APP_ENV=local
        PLAIN = spaced value   # trailing comment
        SINGLE='no ${APP_NAME} here'
        DOUBLE="line one\\nline two \\"quoted\\" ${APP_NAME}"
        FROM_PROCESS=${HOME_DIR}/data
        EMPTY=
        """;
    Map<String, String> env = DotEnv.parse(file, Map.of("HOME_DIR", "/home/ada"));

    assertThat(env)
        .containsEntry("APP_NAME", "Tarva")
        .containsEntry("APP_ENV", "local")
        .containsEntry("PLAIN", "spaced value")
        .containsEntry("SINGLE", "no ${APP_NAME} here")
        .containsEntry("DOUBLE", "line one\nline two \"quoted\" Tarva")
        .containsEntry("FROM_PROCESS", "/home/ada/data")
        .containsEntry("EMPTY", "");
  }

  @Test
  void aQuotedValueMayRunOverSeveralLines() {
    String file =
        """
        KEY="-----BEGIN KEY-----
        abc=#1

          def\\n${NAME}
        -----END KEY-----" # comment
        SINGLE='one
        ${NAME}'
        LAST=1
        """;
    Map<String, String> env = DotEnv.parse(file.replace("\n", "\r\n"), Map.of("NAME", "Ada"));

    assertThat(env)
        .containsEntry("KEY", "-----BEGIN KEY-----\nabc=#1\n\n  def\nAda\n-----END KEY-----")
        .containsEntry("SINGLE", "one\n${NAME}")
        .containsEntry("LAST", "1")
        .hasSize(3);
    assertThatThrownBy(() -> DotEnv.parse("A=1\nB=\"open\nC=2\n", Map.of()))
        .hasMessageContaining("line 2")
        .hasMessageContaining("unclosed double quote");
  }

  @Test
  void rejectsLinesThatAreNotAssignments() {
    assertThatThrownBy(() -> DotEnv.parse("JUST_A_WORD\n", Map.of()))
        .isInstanceOf(ConfigException.class)
        .hasMessageContaining("line 1");
    assertThatThrownBy(() -> DotEnv.parse("A=\"open\n", Map.of()))
        .hasMessageContaining("unclosed double quote");
  }

  @Test
  void realEnvironmentWinsOverTheFile(@TempDir Path dir) throws IOException {
    Files.writeString(dir.resolve(".env"), "APP_NAME=FromFile\nAPP_ENV=local\n");
    Env env = Env.load(dir, Map.of("APP_NAME", "FromProcess"));

    assertThat(env.get("APP_NAME")).isEqualTo("FromProcess");
    assertThat(env.get("APP_ENV")).isEqualTo("local");
  }

  @Test
  void missingFileIsFine(@TempDir Path dir) {
    assertThat(Env.load(dir, Map.of("A", "1")).asMap()).containsExactly(Map.entry("A", "1"));
  }

  @Test
  void mapsDottedKeysToVariables() {
    assertThat(Config.envName("http.max-body")).isEqualTo("HTTP_MAX_BODY");
    assertThat(Config.envName("app.name")).isEqualTo("APP_NAME");
  }

  @Test
  void readsTypedValuesWithDefaults() {
    Config c = new Config(Env.of(Map.of(
        "HTTP_PORT", "9000",
        "APP_DEBUG", "yes",
        "HTTP_IDLE_TIMEOUT", "250ms",
        "QUEUE_RETRY", "5m",
        "HTTP_MAX_BODY", "2mb",
        "BLANK", "  ")));

    assertThat(c.integer("http.port", 8000)).isEqualTo(9000);
    assertThat(c.integer("missing", 7)).isEqualTo(7);
    assertThat(c.debug()).isTrue();
    assertThat(c.duration("http.idle-timeout", Duration.ZERO)).isEqualTo(Duration.ofMillis(250));
    assertThat(c.duration("queue.retry", Duration.ZERO)).isEqualTo(Duration.ofMinutes(5));
    assertThat(c.bytes("http.max-body", 0)).isEqualTo(2L * 1024 * 1024);
    assertThat(c.string("blank", "fallback")).isEqualTo("fallback");
    assertThat(c.environment()).isEqualTo("production");
  }

  @Test
  void badValuesNameTheVariable() {
    Config c = new Config(Env.of(Map.of("HTTP_PORT", "eighty", "APP_DEBUG", "maybe")));

    assertThatThrownBy(() -> c.integer("http.port", 0)).hasMessageContaining("HTTP_PORT");
    assertThatThrownBy(() -> c.bool("app.debug", false)).hasMessageContaining("APP_DEBUG");
    assertThatThrownBy(() -> c.require("api.token")).hasMessage("API_TOKEN must be set");
  }
}

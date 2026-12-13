package dev.seroni.ui;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.json.Json;
import java.io.InputStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

final class UiNativeImageMetadataTest {

  @Test
  void seroniUiNativeImageMetadataIncludesAllPrecompiledJteTemplatesAndResolves() throws Exception {
    try (InputStream res = getClass().getResourceAsStream(
        "/META-INF/native-image/dev.seroni/seroni-ui/resource-config.json")) {
      assertThat(res).isNotNull();
      JsonNode node = Json.tree(res.readAllBytes());
      assertThat(node.path("resources").path("includes").get(0).path("pattern").asString(""))
          .isEqualTo("^seroni-ui/.*");
    }

    try (InputStream ref = getClass().getResourceAsStream(
        "/META-INF/native-image/dev.seroni/seroni-ui/reflect-config.json")) {
      assertThat(ref).isNotNull();
      JsonNode entries = Json.tree(ref.readAllBytes());
      assertThat(entries.isArray()).isTrue();
      // 118 JTE templates + 3 JSON theme/brand records
      assertThat(entries.size()).isGreaterThanOrEqualTo(120);
      for (JsonNode entry : entries) {
        String className = entry.path("name").asString("");
        assertThat(className).isNotBlank();
        Class<?> loaded = Class.forName(className);
        assertThat(loaded).isNotNull();
      }
    }
  }
}

package dev.seroni;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.json.Json;
import java.io.InputStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

final class NativeImageMetadataTest {

  @Test
  void seroniCoreNativeImageMetadataIsValidAndAllClassesResolve() throws Exception {
    try (InputStream res = getClass().getResourceAsStream(
        "/META-INF/native-image/dev.seroni/seroni-core/resource-config.json")) {
      assertThat(res).isNotNull();
      JsonNode node = Json.tree(res.readAllBytes());
      assertThat(node.path("resources").path("includes").size()).isGreaterThanOrEqualTo(2);
    }

    try (InputStream ref = getClass().getResourceAsStream(
        "/META-INF/native-image/dev.seroni/seroni-core/reflect-config.json")) {
      assertThat(ref).isNotNull();
      JsonNode entries = Json.tree(ref.readAllBytes());
      assertThat(entries.isArray()).isTrue();
      assertThat(entries.size()).isGreaterThanOrEqualTo(10);
      for (JsonNode entry : entries) {
        String className = entry.path("name").asString("");
        assertThat(className).isNotBlank();
        Class<?> loaded = Class.forName(className);
        assertThat(loaded).isNotNull();
      }
    }
  }
}

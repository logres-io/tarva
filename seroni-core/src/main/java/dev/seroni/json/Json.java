package dev.seroni.json;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.seroni.crypt.CryptJsonModule;
import dev.seroni.hash.HashJsonModule;
import dev.seroni.http.ByteChunksBody;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/// The one JSON mapper for the whole application. Never build a second one: each mapper keeps
/// its own serializer caches, which is memory paid twice.
///
/// Property names are snake_case, as in Laravel, both ways: a `userId` component is written
/// and read as `user_id`. `Map` keys are written as given. Absent and null values are left
/// out, and unknown properties are ignored when reading. Modules add serializers of their own
/// through [#install(JacksonModule)] (the database installs the one that writes models).
public final class Json {

  private static volatile JsonMapper mapper =
      JsonMapper.builder()
          .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
          .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
          .changeDefaultPropertyInclusion(
              incl -> incl.withValueInclusion(JsonInclude.Include.NON_ABSENT))
          .addModule(TimeJsonModule.INSTANCE)
          .addModule(CryptJsonModule.INSTANCE)
          .addModule(HashJsonModule.INSTANCE)
          .build();

  private Json() {}

  /// The shared mapper. It is replaced when a module is installed, so read it each time
  /// rather than keeping it.
  public static JsonMapper mapper() {
    return mapper;
  }

  /// Adds a module to the shared mapper, once: a module whose registration id is already
  /// installed is ignored. The mapper is rebuilt, so call it while booting, not per request.
  public static void install(JacksonModule module) {
    if (installed(mapper, module)) {
      return;
    }
    synchronized (Json.class) {
      JsonMapper current = mapper;
      if (!installed(current, module)) {
        mapper = current.rebuild().addModule(module).build();
      }
    }
  }

  private static boolean installed(JsonMapper m, JacksonModule module) {
    Object id = module.getRegistrationId();
    for (JacksonModule installed : m.registeredModules()) {
      if (installed.getRegistrationId().equals(id)) {
        return true;
      }
    }
    return false;
  }

  /// Writes a value as UTF-8 bytes.
  public static byte[] bytes(Object value) {
    return mapper.writeValueAsBytes(value);
  }

  /// Writes a value directly into non-copied UTF-8 byte chunks for zero-copy HTTP responses.
  public static ByteChunksBody writeBody(Object value) {
    ChunkedBytesOutputStream out = new ChunkedBytesOutputStream();
    mapper.writeValue(out, value);
    return out.toBody();
  }

  /// Writes a value as a string.
  public static String string(Object value) {
    return mapper.writeValueAsString(value);
  }

  /// Reads bytes as a value of the given type. Throws Jackson's unchecked exception when the
  /// bytes are not valid JSON for that type.
  public static <T> T read(byte[] json, Class<T> type) {
    return mapper.readValue(json, type);
  }

  /// Reads bytes as a tree.
  public static JsonNode tree(byte[] json) {
    return mapper.readTree(json);
  }
}

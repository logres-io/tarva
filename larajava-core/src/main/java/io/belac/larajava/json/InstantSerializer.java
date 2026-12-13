package io.belac.larajava.json;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

/// Writes an [Instant] as the ISO-8601 text Jackson writes by default, without
/// `DateTimeFormatter` ([IsoInstant]). A property that asks for something else with
/// `@JsonFormat` gets Jackson's own serializer.
final class InstantSerializer extends ValueSerializer<Instant> {

  static final InstantSerializer INSTANCE = new InstantSerializer();

  private InstantSerializer() {}

  @Override
  public Class<?> handledType() {
    return Instant.class;
  }

  @Override
  public ValueSerializer<?> createContextual(
      SerializationContext context, @Nullable BeanProperty property) {
    if (property != null) {
      JsonFormat.Value format = property.findPropertyFormat(context.getConfig(), Instant.class);
      if (format != null
          && (format.hasPattern()
              || format.hasShape()
              || format.hasLocale()
              || format.hasTimeZone()
              || format.getFeatures() != JsonFormat.Features.empty())) {
        return tools.jackson.databind.ext.javatime.ser.InstantSerializer.INSTANCE.createContextual(
            context, property);
      }
    }
    return this;
  }

  @Override
  public void serialize(Instant value, JsonGenerator gen, SerializationContext context) {
    char[] text = new char[IsoInstant.MAX_LENGTH];
    int length = IsoInstant.write(value, text);
    if (length < 0) {
      gen.writeString(value.toString());
    } else {
      gen.writeString(text, 0, length);
    }
  }
}

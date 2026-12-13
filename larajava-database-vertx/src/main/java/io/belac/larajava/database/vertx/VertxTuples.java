package io.belac.larajava.database.vertx;

import io.belac.larajava.database.Dialect;
import io.vertx.core.buffer.Buffer;
import io.vertx.sqlclient.Tuple;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/// Binds Larajava statement arguments into a Vert.x [Tuple], matching `Jdbc.bind` semantics.
final class VertxTuples {

  private VertxTuples() {}

  static Tuple bind(@Nullable Object[] args, Dialect dialect) {
    if (args.length == 0) {
      return Tuple.tuple();
    }
    Tuple tuple = Tuple.tuple();
    for (int i = 0; i < args.length; i++) {
      tuple.addValue(convert(args[i], i + 1, dialect));
    }
    return tuple;
  }

  private static Long[] boxed(long[] values) {
    Long[] boxed = new Long[values.length];
    for (int i = 0; i < values.length; i++) {
      boxed[i] = values[i];
    }
    return boxed;
  }

  private static @Nullable Object convert(@Nullable Object value, int position, Dialect dialect) {
    return switch (value) {
      case null -> null;
      case String s -> s;
      case Integer n -> n;
      case Long n -> n;
      case Short n -> n;
      case Byte n -> n;
      case Double n -> n;
      case Float n -> n;
      case BigDecimal n -> n;
      case BigInteger n -> new BigDecimal(n);
      case Number n -> new BigDecimal(n.toString());
      case Boolean b -> b;
      case Instant t -> LocalDateTime.ofInstant(t.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
      case LocalDateTime t -> t;
      case LocalDate t -> t;
      case LocalTime t -> t;
      case UUID u -> dialect == Dialect.POSTGRES ? u : u.toString();
      case byte[] b -> Buffer.buffer(b);
      case long[] a -> boxed(a); // PostgreSQL only: `= any($1::bigint[])`
      case Enum<?> e -> e.name();
      default -> throw new IllegalArgumentException(
          "cannot bind a " + value.getClass().getName() + " (argument " + position + "): bind a "
              + "String, Number, Boolean, Instant, LocalDate, LocalDateTime, LocalTime, UUID, "
              + "byte[], enum, null or DB.in(collection)");
    };
  }
}

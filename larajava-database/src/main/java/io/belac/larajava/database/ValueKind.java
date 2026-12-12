package io.belac.larajava.database;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// The Java types a column can be read as, and how a driver's value becomes each.
enum ValueKind {
  STRING,
  LONG,
  INT,
  SHORT,
  BYTE,
  DOUBLE,
  FLOAT,
  BOOLEAN,
  DECIMAL,
  BIG_INTEGER,
  INSTANT,
  LOCAL_DATE,
  LOCAL_DATE_TIME,
  LOCAL_TIME,
  UUID,
  BYTES,
  /// Read as text; the caller turns the name into the constant.
  ENUM,
  /// The driver's value as is.
  OBJECT,
  UNSUPPORTED;

  private static final Map<Class<?>, ValueKind> KINDS = Map.ofEntries(
      Map.entry(String.class, STRING),
      Map.entry(Long.class, LONG),
      Map.entry(long.class, LONG),
      Map.entry(Integer.class, INT),
      Map.entry(int.class, INT),
      Map.entry(Short.class, SHORT),
      Map.entry(short.class, SHORT),
      Map.entry(Byte.class, BYTE),
      Map.entry(byte.class, BYTE),
      Map.entry(Double.class, DOUBLE),
      Map.entry(double.class, DOUBLE),
      Map.entry(Float.class, FLOAT),
      Map.entry(float.class, FLOAT),
      Map.entry(Boolean.class, BOOLEAN),
      Map.entry(boolean.class, BOOLEAN),
      Map.entry(BigDecimal.class, DECIMAL),
      Map.entry(BigInteger.class, BIG_INTEGER),
      Map.entry(Instant.class, INSTANT),
      Map.entry(LocalDate.class, LOCAL_DATE),
      Map.entry(LocalDateTime.class, LOCAL_DATE_TIME),
      Map.entry(LocalTime.class, LOCAL_TIME),
      Map.entry(java.util.UUID.class, UUID),
      Map.entry(byte[].class, BYTES),
      Map.entry(Object.class, OBJECT));

  static ValueKind of(Class<?> type) {
    ValueKind kind = KINDS.get(type);
    if (kind != null) {
      return kind;
    }
    return type.isEnum() ? ENUM : UNSUPPORTED;
  }

  /// Converts a driver value; throws a runtime exception when it does not fit.
  @Nullable Object convert(@Nullable Object raw) {
    if (raw == null) {
      return null;
    }
    return switch (this) {
      case STRING, ENUM -> text(raw);
      case LONG -> toLong(raw);
      case INT -> Math.toIntExact(toLong(raw));
      case SHORT -> (short) narrow(toLong(raw), Short.MIN_VALUE, Short.MAX_VALUE);
      case BYTE -> (byte) narrow(toLong(raw), Byte.MIN_VALUE, Byte.MAX_VALUE);
      case DOUBLE -> toDouble(raw);
      case FLOAT -> (float) toDouble(raw);
      case BOOLEAN -> toBoolean(raw);
      case DECIMAL -> toDecimal(raw);
      case BIG_INTEGER -> raw instanceof BigInteger b ? b : toDecimal(raw).toBigIntegerExact();
      case INSTANT -> toInstant(raw);
      case LOCAL_DATE -> toLocalDate(raw);
      case LOCAL_DATE_TIME -> toLocalDateTime(raw);
      case LOCAL_TIME -> toLocalTime(raw);
      case UUID -> toUuid(raw);
      case BYTES -> raw instanceof byte[] b ? b : text(raw).getBytes(StandardCharsets.UTF_8);
      case OBJECT -> raw;
      case UNSUPPORTED -> throw new IllegalStateException("unsupported column type");
    };
  }

  private static String text(Object raw) {
    if (raw instanceof String s) {
      return s;
    }
    if (raw instanceof byte[] b) {
      return new String(b, StandardCharsets.UTF_8);
    }
    return raw.toString();
  }

  private static long narrow(long v, long min, long max) {
    if (v < min || v > max) {
      throw new ArithmeticException("out of range");
    }
    return v;
  }

  private static long toLong(Object raw) {
    return switch (raw) {
      case Long n -> n;
      case Integer n -> n;
      case Short n -> n;
      case Byte n -> n;
      case BigDecimal n -> n.longValueExact();
      case BigInteger n -> n.longValueExact();
      case Double n -> new BigDecimal(n).longValueExact();
      case Float n -> new BigDecimal(n).longValueExact();
      case Number n -> n.longValue();
      case Boolean b -> b ? 1L : 0L;
      case String s -> Long.parseLong(s.strip());
      default -> throw new IllegalArgumentException("not a number");
    };
  }

  private static double toDouble(Object raw) {
    return switch (raw) {
      case Number n -> n.doubleValue();
      case String s -> Double.parseDouble(s.strip());
      default -> throw new IllegalArgumentException("not a number");
    };
  }

  private static boolean toBoolean(Object raw) {
    return switch (raw) {
      case Boolean b -> b;
      case Number n -> n.doubleValue() != 0;
      case String s -> switch (s.strip().toLowerCase(Locale.ROOT)) {
        case "1", "true", "t", "yes", "y", "on" -> true;
        case "0", "false", "f", "no", "n", "off" -> false;
        default -> throw new IllegalArgumentException("not a boolean");
      };
      default -> throw new IllegalArgumentException("not a boolean");
    };
  }

  private static BigDecimal toDecimal(Object raw) {
    return switch (raw) {
      case BigDecimal n -> n;
      case BigInteger n -> new BigDecimal(n);
      case Long n -> BigDecimal.valueOf(n);
      case Integer n -> BigDecimal.valueOf(n);
      case Short n -> BigDecimal.valueOf(n);
      case Byte n -> BigDecimal.valueOf(n);
      case Double n -> BigDecimal.valueOf(n);
      case Float n -> BigDecimal.valueOf(n.doubleValue());
      default -> new BigDecimal(text(raw).strip());
    };
  }

  private static Instant toInstant(Object raw) {
    return switch (raw) {
      case Instant t -> t;
      case LocalDateTime t -> t.toInstant(ZoneOffset.UTC);
      case OffsetDateTime t -> t.toInstant();
      case ZonedDateTime t -> t.toInstant();
      case Timestamp t -> t.toInstant();
      case String s -> Temporals.parseInstant(s);
      default -> throw new IllegalArgumentException("not a timestamp");
    };
  }

  private static LocalDate toLocalDate(Object raw) {
    return switch (raw) {
      case LocalDate d -> d;
      case LocalDateTime t -> t.toLocalDate();
      case java.sql.Date d -> d.toLocalDate();
      case String s -> Temporals.parseLocalDate(s);
      default -> throw new IllegalArgumentException("not a date");
    };
  }

  private static LocalDateTime toLocalDateTime(Object raw) {
    return switch (raw) {
      case LocalDateTime t -> t;
      case OffsetDateTime t -> t.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
      case Timestamp t -> t.toLocalDateTime();
      case String s -> Temporals.parseLocalDateTime(s);
      default -> throw new IllegalArgumentException("not a date-time");
    };
  }

  private static LocalTime toLocalTime(Object raw) {
    return switch (raw) {
      case LocalTime t -> t;
      case java.sql.Time t -> t.toLocalTime();
      case String s -> LocalTime.parse(s.strip());
      default -> throw new IllegalArgumentException("not a time");
    };
  }

  private static java.util.UUID toUuid(Object raw) {
    if (raw instanceof java.util.UUID u) {
      return u;
    }
    if (raw instanceof byte[] b && b.length == 16) {
      ByteBuffer buf = ByteBuffer.wrap(b);
      return new java.util.UUID(buf.getLong(), buf.getLong());
    }
    return java.util.UUID.fromString(text(raw).strip());
  }
}

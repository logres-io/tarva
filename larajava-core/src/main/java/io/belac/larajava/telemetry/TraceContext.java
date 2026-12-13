package io.belac.larajava.telemetry;

import io.belac.larajava.ValueBased;
import java.security.SecureRandom;
import java.util.HexFormat;
import org.jspecify.annotations.Nullable;

/// Immutable W3C Trace Context (`traceparent`: `00-<32hex traceId>-<16hex spanId>-<2hex flags>`).
@ValueBased
public record TraceContext(String traceId, String spanId, byte traceFlags, boolean remote) {

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final HexFormat HEX = HexFormat.of();
  private static final String ZERO_TRACE = "00000000000000000000000000000000";
  private static final String ZERO_SPAN = "0000000000000000";

  public static TraceContext createRoot() {
    return new TraceContext(newTraceId(), newSpanId(), (byte) 0x01, false);
  }

  public TraceContext createChild() {
    return new TraceContext(traceId, newSpanId(), traceFlags, false);
  }

  public boolean sampled() {
    return (traceFlags & 0x01) != 0;
  }

  public String toTraceparent() {
    return "00-" + traceId + "-" + spanId + "-" + HEX.toHexDigits(traceFlags);
  }

  /// Parses a W3C `traceparent` header value, returning `null` if missing or malformed.
  public static @Nullable TraceContext parseTraceparent(@Nullable String header) {
    if (header == null) {
      return null;
    }
    String trimmed = header.trim();
    if (trimmed.length() != 55
        || trimmed.charAt(2) != '-'
        || trimmed.charAt(35) != '-'
        || trimmed.charAt(52) != '-') {
      return null;
    }
    String version = trimmed.substring(0, 2);
    if ("ff".equalsIgnoreCase(version) || !isLowerHex(version)) {
      return null;
    }
    String traceId = trimmed.substring(3, 35);
    String spanId = trimmed.substring(36, 52);
    String flagsHex = trimmed.substring(53, 55);
    if (!isLowerHex(traceId)
        || !isLowerHex(spanId)
        || !isLowerHex(flagsHex)
        || ZERO_TRACE.equals(traceId)
        || ZERO_SPAN.equals(spanId)) {
      return null;
    }
    byte flags = (byte) Integer.parseInt(flagsHex, 16);
    return new TraceContext(traceId, spanId, flags, true);
  }

  static String newTraceId() {
    byte[] bytes = new byte[16];
    String hex;
    do {
      RANDOM.nextBytes(bytes);
      hex = HEX.formatHex(bytes);
    } while (ZERO_TRACE.equals(hex));
    return hex;
  }

  static String newSpanId() {
    byte[] bytes = new byte[8];
    String hex;
    do {
      RANDOM.nextBytes(bytes);
      hex = HEX.formatHex(bytes);
    } while (ZERO_SPAN.equals(hex));
    return hex;
  }

  private static boolean isLowerHex(String s) {
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
        return false;
      }
    }
    return true;
  }
}

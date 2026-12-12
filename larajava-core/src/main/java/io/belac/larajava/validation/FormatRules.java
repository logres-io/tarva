package io.belac.larajava.validation;

import java.util.function.Predicate;
import java.util.regex.Pattern;

/// `email`, `url`, `uuid`, `ip`, `ipv4`, `ipv6`, `hexColor`, `regex` and `notRegex`.
final class FormatRules {

  static final Rule EMAIL = format("email", Formats::isEmail,
      "The :attribute field must be a valid email address.");
  static final Rule URL = format("url", Formats::isUrl, "The :attribute field must be a valid URL.");
  static final Rule UUID = format("uuid", Formats::isUuid, Messages.UUID);
  static final Rule IP = format("ip", s -> Formats.isIpv4(s) || Formats.isIpv6(s),
      "The :attribute field must be a valid IP address.");
  static final Rule IPV4 = format("ipv4", Formats::isIpv4,
      "The :attribute field must be a valid IPv4 address.");
  static final Rule IPV6 = format("ipv6", Formats::isIpv6,
      "The :attribute field must be a valid IPv6 address.");
  static final Rule HEX_COLOR = format("hexColor", Formats::isHexColor,
      "The :attribute field must be a valid hexadecimal color.");

  private FormatRules() {}

  /// The pattern is found somewhere in the text (anchor it with `^…$` to match the whole), or
  /// with `negate`, is not.
  static Rule regex(String name, Pattern pattern, boolean negate) {
    return NamedRule.of(name, ctx -> {
      String t = ctx.text();
      if (t == null || pattern.matcher(t).find() == negate) {
        ctx.fail("The :attribute field format is invalid.");
      }
    });
  }

  private static Rule format(String name, Predicate<String> test, String message) {
    return NamedRule.of(name, ctx -> {
      String t = ctx.text();
      if (t == null || !test.test(t)) {
        ctx.fail(message);
      }
    });
  }
}

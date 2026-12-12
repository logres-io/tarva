package io.belac.larajava.validation;

import static io.belac.larajava.validation.Rule.email;
import static io.belac.larajava.validation.Rule.field;
import static io.belac.larajava.validation.Rule.hexColor;
import static io.belac.larajava.validation.Rule.ip;
import static io.belac.larajava.validation.Rule.ipv4;
import static io.belac.larajava.validation.Rule.ipv6;
import static io.belac.larajava.validation.Rule.notRegex;
import static io.belac.larajava.validation.Rule.regex;
import static io.belac.larajava.validation.Rule.url;
import static io.belac.larajava.validation.Rule.uuid;
import static io.belac.larajava.validation.RuleProbe.messages;
import static io.belac.larajava.validation.RuleProbe.one;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class FormatRulesTest {

  private static List<String> name(String value, Rule rule) {
    return messages(one(Probe_.NAME, value), field(Probe_.NAME, rule));
  }

  private static void passes(Rule rule, String... values) {
    for (String v : values) {
      assertThat(name(v, rule)).as(v).isEmpty();
    }
  }

  private static void fails(Rule rule, String message, String... values) {
    for (String v : values) {
      assertThat(name(v, rule)).as(v).containsExactly(message);
    }
  }

  @Test
  void emailAddresses() {
    passes(email(), "ada@example.com", "a.b+c@sub.example.co", "root@localhost");
    fails(email(), "The name field must be a valid email address.",
        "ada", "ada@", "@example.com", "ada@@example.com", "ada @example.com", "ada@-x.com");
  }

  @Test
  void urls() {
    passes(url(), "https://example.com", "http://localhost:8080/a?b=c#d",
        "https://[::1]/", "ftp://user:pw@files.example.org/x");
    fails(url(), "The name field must be a valid URL.",
        "example.com", "https://", "http://exa mple.com", "https//example.com");
  }

  @Test
  void uuids() {
    passes(uuid(), "123e4567-e89b-12d3-a456-426614174000");
    fails(uuid(), "The name field must be a valid UUID.",
        "123e4567e89b12d3a456426614174000", "123e4567-e89b-12d3-a456-42661417400g", "1-1-1-1-1");
  }

  @Test
  void ipAddresses() {
    passes(ip(), "192.168.0.1", "::1", "2001:db8::8a2e:370:7334");
    fails(ip(), "The name field must be a valid IP address.", "256.1.1.1", "1.2.3", "x");
    passes(ipv4(), "0.0.0.0", "255.255.255.255");
    fails(ipv4(), "The name field must be a valid IPv4 address.",
        "::1", "1.2.3.4.5", "01.2.3.4", "1.2.3.");
    passes(ipv6(), "::", "fe80::1", "1:2:3:4:5:6:7:8", "::ffff:192.168.0.1", "1::");
    fails(ipv6(), "The name field must be a valid IPv6 address.",
        "1.2.3.4", "1:2:3:4:5:6:7:8:9", "1::2::3", "12345::", ":1:2", "1:2:");
  }

  @Test
  void hexColors() {
    passes(hexColor(), "#fff", "#FFFA", "#a0b1c2", "#a0b1c2ff");
    fails(hexColor(), "The name field must be a valid hexadecimal color.",
        "fff", "#ff", "#ggg", "#abcde");
  }

  @Test
  void regexFindsThePattern() {
    passes(regex("^[a-z]+$"), "abc");
    fails(regex("^[a-z]+$"), "The name field format is invalid.", "abc1");
    passes(regex(Pattern.compile("\\d")), "a1");
    passes(notRegex("\\d"), "abc");
    fails(notRegex("\\d"), "The name field format is invalid.", "a1");
  }
}

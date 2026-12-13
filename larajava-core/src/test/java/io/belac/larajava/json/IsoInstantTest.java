package io.belac.larajava.json;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class IsoInstantTest {

  private static String write(Instant instant) {
    char[] out = new char[IsoInstant.MAX_LENGTH];
    int length = IsoInstant.write(instant, out);
    return length < 0 ? "(left to Instant.toString)" : new String(out, 0, length);
  }

  @Test
  void writesWhatInstantToStringWrites() {
    List<String> samples = List.of(
        "1970-01-01T00:00:00Z",
        "1969-12-31T23:59:59Z",
        "2026-12-13T09:30:00Z",
        "2026-12-13T09:30:00.120Z",
        "2026-12-13T09:30:00.123456Z",
        "2026-12-13T09:30:00.123456789Z",
        "2026-12-13T09:30:00.000000001Z",
        "2024-02-29T23:59:59.999Z",
        "2100-02-28T12:00:00Z",
        "2000-02-29T00:00:00Z",
        "1900-03-01T00:00:00Z",
        "0000-01-01T00:00:00Z",
        "0001-01-01T00:00:00Z",
        "9999-12-31T23:59:59.999999999Z");
    for (String text : samples) {
      assertThat(write(Instant.parse(text))).isEqualTo(text);
    }
  }

  @Test
  void agreesWithInstantToStringOnRandomInstants() {
    RandomGenerator random = RandomGenerator.of("L64X128MixRandom");
    long from = Instant.parse("0000-01-01T00:00:00Z").getEpochSecond();
    long to = Instant.parse("9999-12-31T23:59:59Z").getEpochSecond();
    for (int i = 0; i < 200_000; i++) {
      long seconds = random.nextLong(from, to + 1);
      int nanos = switch (i % 4) {
        case 0 -> 0;
        case 1 -> random.nextInt(1000) * 1_000_000;
        case 2 -> random.nextInt(1_000_000) * 1000;
        default -> random.nextInt(1_000_000_000);
      };
      Instant instant = Instant.ofEpochSecond(seconds, nanos);
      assertThat(write(instant)).isEqualTo(instant.toString());
    }
  }

  @Test
  void agreesOnEveryDayAcrossFourCenturies() {
    Instant day = Instant.parse("1799-12-31T23:59:59Z");
    Instant end = Instant.parse("2201-01-01T00:00:00Z");
    while (day.isBefore(end)) {
      assertThat(write(day)).isEqualTo(day.toString());
      day = day.plusSeconds(86_400);
    }
  }

  @Test
  void leavesYearsOutsideFourDigitsToInstantToString() {
    char[] out = new char[IsoInstant.MAX_LENGTH];
    assertThat(IsoInstant.write(Instant.parse("0000-01-01T00:00:00Z").minusSeconds(1), out))
        .isEqualTo(-1);
    assertThat(IsoInstant.write(Instant.parse("9999-12-31T23:59:59Z").plusSeconds(1), out))
        .isEqualTo(-1);
    assertThat(Json.string(Instant.parse("+12345-01-01T00:00:00Z")))
        .isEqualTo("\"+12345-01-01T00:00:00Z\"");
  }

  @Test
  void theMapperWritesInstantsAsJacksonDoes() {
    JsonMapper plain = JsonMapper.builder().build();
    for (String text : List.of(
        "2026-12-13T09:30:00Z", "2026-12-13T09:30:00.5Z", "1969-07-20T20:17:40.123456Z")) {
      Instant instant = Instant.parse(text);
      assertThat(Json.string(instant)).isEqualTo(plain.writeValueAsString(instant));
      assertThat(Json.string(Map.of("at", instant)))
          .isEqualTo(plain.writeValueAsString(Map.of("at", instant)));
      assertThat(Json.string(new Stamped(instant))).isEqualTo("{\"at\":" + Json.string(instant) + "}");
    }
  }

  @Test
  void aPropertyWithItsOwnFormatKeepsIt() {
    Instant instant = Instant.parse("2026-12-13T09:30:00Z");
    assertThat(Json.string(new StampedAsNumber(instant)))
        .isEqualTo(JsonMapper.builder().build().writeValueAsString(new StampedAsNumber(instant)))
        .doesNotContain("T09:30");
    assertThat(Json.read(Json.bytes(new Stamped(instant)), Stamped.class).at()).isEqualTo(instant);
  }
}

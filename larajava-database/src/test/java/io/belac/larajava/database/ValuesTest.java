package io.belac.larajava.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.validation.Sometimes;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ValuesTest {

  @Test
  void keepsColumnsAndValuesInOrder() {
    Values v = Values.of("title", "x", "votes", 1, "body", null);

    assertThat(v.size()).isEqualTo(3);
    assertThat(v.columns()).containsExactly("title", "votes", "body");
    assertThat(v.values()).containsExactly("x", 1, null);
    assertThat(v.column(1)).isEqualTo("votes");
    assertThat(v.value(1)).isEqualTo(1);
    assertThat(v.get("title")).isEqualTo("x");
    assertThat(v.has("body")).isTrue();
    assertThat(v.has("nope")).isFalse();
  }

  @Test
  void readsAMapInItsOrder() {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("b", 2);
    m.put("a", 1);

    assertThat(Values.of(m).columns()).containsExactly("b", "a");
    assertThat(Values.of(m)).isEqualTo(Values.of("b", 2, "a", 1));
  }

  @Test
  void mergesWithLaterValuesWinning() {
    Values merged = Values.of("a", 1, "b", 2).with(Values.of("b", 3, "c", 4)).with("d", 5);

    assertThat(merged.columns()).containsExactly("a", "b", "c", "d");
    assertThat(merged.values()).containsExactly(1, 3, 4, 5);
  }

  @Test
  void refusesOddArgumentsDuplicatesAndNonStringColumns() {
    assertThatThrownBy(() -> Values.of("a")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Values.of("a", 1, "a", 2))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("'a'");
    assertThatThrownBy(() -> Values.of(1, "a")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void neverPrintsValues() {
    assertThat(Values.of("password", "hunter2").toString()).doesNotContain("hunter2");
    assertThat(DB.raw("x = ?", "hunter2").toString()).doesNotContain("hunter2");
  }

  @Test
  void rawKeepsItsSqlAndArguments() {
    Raw raw = DB.raw("votes + ?", 1);

    assertThat(raw.sql()).isEqualTo("votes + ?");
    assertThat(raw.args()).containsExactly(1);
    assertThat(DB.raw("coalesce(x, ?)", (Object) null).args()).containsExactly((Object) null);
  }

  @Test
  void inNeedsAtLeastOneValue() {
    assertThatThrownBy(() -> DB.in(List.of())).isInstanceOf(IllegalArgumentException.class);
    assertThat(DB.in(List.of(1, 2)).values()).containsExactly(1, 2);
  }

  @Test
  void ofPresentUnwrapsPresentSometimesValues() {
    Values values = Values.ofPresent("title", Sometimes.of("New"), "votes", Sometimes.of(3));

    assertThat(values.columns()).containsExactly("title", "votes");
    assertThat(values.values()).containsExactly("New", 3);
    assertThat(values).isEqualTo(Values.of("title", "New", "votes", 3));
  }

  @Test
  void ofPresentSkipsAbsentSometimesValues() {
    Values values = Values.ofPresent(
        "title", Sometimes.absent(), "body", Sometimes.of("B"), "votes", Sometimes.absent());

    assertThat(values.columns()).containsExactly("body");
    assertThat(Values.ofPresent("title", Sometimes.absent()).isEmpty()).isTrue();
    assertThat(Values.ofPresent().isEmpty()).isTrue();
  }

  @Test
  void ofPresentKeepsAValueSentAsNull() {
    Values values = Values.ofPresent("body", Sometimes.of(null));

    assertThat(values.has("body")).isTrue();
    assertThat(values.get("body")).isNull();
  }

  @Test
  void ofPresentKeepsPlainValuesAsTheyAre() {
    Values values = Values.ofPresent(
        "title", Sometimes.absent(), "user_id", 7, "body", null, "votes", DB.raw("votes + ?", 1));

    assertThat(values.columns()).containsExactly("user_id", "body", "votes");
    assertThat(values.get("user_id")).isEqualTo(7);
    assertThat(values.get("body")).isNull();
    assertThat(values.get("votes")).isInstanceOf(Raw.class);
  }

  @Test
  void ofPresentRefusesAColumnGivenTwiceEvenWhenOneIsAbsent() {
    assertThatThrownBy(() -> Values.ofPresent("title", Sometimes.of("a"), "title", "b"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("'title' is given twice");
    assertThatThrownBy(() -> Values.ofPresent("title", Sometimes.absent(), "title", "b"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Values.ofPresent("title"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Values.ofPresent(1, "x"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("must be a column name");
  }
}

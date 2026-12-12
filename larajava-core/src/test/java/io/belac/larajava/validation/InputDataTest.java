package io.belac.larajava.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.http.Headers;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Method;
import io.belac.larajava.http.Request;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class InputDataTest {

  private static InputData json(String body) {
    return InputData.json(body.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void keepsAbsentNullAndValuesApart() {
    InputData data = json("{\"a\": null, \"b\": \"\", \"c\": \" x \", \"d\": [], \"e\": 1.50}");
    assertThat(data.get("missing")).isNull();
    assertThat(data.get("a").isNull()).isTrue();
    assertThat(data.get("b").isNull()).isTrue();
    assertThat(data.get("c").text()).isEqualTo("x");
    assertThat(data.get("d").isList()).isTrue();
    assertThat(data.get("d").isEmpty()).isTrue();
    assertThat(data.get("e").isNumber()).isTrue();
    assertThat(data.get("e").text()).isEqualTo("1.50");
    assertThat(data.has("a")).isTrue();
    assertThat(data.has("missing")).isFalse();
  }

  @Test
  void readsBracketedFormNames() {
    InputData data = InputData.form(
        "a=1&tags[]=x&tags[]=y&items[0][qty]=2&items[0][sku]=s&items[1][qty]=3"
            + "&author[name]=Ada+L&a=2&blank=");
    assertThat(data.keys()).containsExactly("a", "tags", "items", "author", "blank");
    assertThat(data.get("a").text()).isEqualTo("2");
    assertThat(data.at("tags.1").text()).isEqualTo("y");
    assertThat(data.at("items.0.qty").text()).isEqualTo("2");
    assertThat(data.at("items.0.sku").text()).isEqualTo("s");
    assertThat(data.at("items.1.qty").text()).isEqualTo("3");
    assertThat(data.get("items").size()).isEqualTo(2);
    assertThat(data.at("author.name").text()).isEqualTo("Ada L");
    assertThat(data.get("blank").isNull()).isTrue();
    assertThat(data.get("a").isString()).isTrue();
    assertThat(data).hasToString("{a, tags, items, author, blank}");
  }

  @Test
  void aMalformedNameIsAPlainName() {
    InputData data = InputData.form("a[b=1&c]=2&[d]=3");
    assertThat(data.get("a[b").text()).isEqualTo("1");
    assertThat(data.get("c]").text()).isEqualTo("2");
    assertThat(data.get("[d]").text()).isEqualTo("3");
  }

  @Test
  void malformedJsonAnswers400() {
    assertThatThrownBy(() -> json("{\"a\": "))
        .isInstanceOfSatisfying(HttpException.class, e -> assertThat(e.status()).isEqualTo(400))
        .hasMessage("The JSON body is malformed.");
    assertThatThrownBy(() -> json("{\"a\": 1} {"))
        .hasMessage("The JSON body is malformed.");
    assertThatThrownBy(() -> json("[1, 2]"))
        .isInstanceOfSatisfying(HttpException.class, e -> assertThat(e.status()).isEqualTo(400))
        .hasMessage("The JSON body must be an object.");
  }

  @Test
  void readsTheRequestsBodyByContentType() {
    byte[] body = "{\"a\": 1}".getBytes(StandardCharsets.UTF_8);
    Request json = Request.of(Method.POST, "/?q=1",
        Headers.of("Content-Type", "application/json; charset=utf-8"), body, null);
    assertThat(InputData.of(json).keys()).containsExactly("a");
    Request getJson = Request.of(Method.GET, "/?q=1&a=0",
        Headers.of("Content-Type", "application/json"), body, null);
    assertThat(InputData.of(getJson).keys()).containsExactly("q", "a");
    assertThat(InputData.of(getJson).get("a").text()).isEqualTo("1");
    Request text = Request.of(Method.POST, "/",
        Headers.of("Content-Type", "text/plain"), "a=1".getBytes(StandardCharsets.UTF_8), null);
    assertThat(InputData.of(text).keys()).isEmpty();
  }
}

package io.belac.larajava.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.belac.larajava.http.Headers;
import io.belac.larajava.http.Method;
import io.belac.larajava.http.Request;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/// Every supported type, from JSON, form bodies and query strings, through the generated
/// binders; and the message for each wrong type.
class BindingTest {

  private static final String JSON = """
      {"text": "  Hi  ", "count": 12, "small": "7", "ratio": 1.5, "flag": "on",
       "boxed": 9000000000, "maybe_int": null, "price": "19.99",
       "at": "2026-12-11T09:30:00+01:00", "on": "2026-12-11",
       "id": "123e4567-e89b-12d3-a456-426614174000", "mood": "grumpy",
       "tags": ["a", " b "], "numbers": [1, "2"], "moods": ["HAPPY"],
       "nick": "ada", "note": null, "scores": [1, 2], "e-mail": "x@y.z"}
      """;

  private static final String FORM = "text=+Hi+&count=12&small=7&ratio=1.5&flag=on"
      + "&boxed=9000000000&maybe_int=&price=19.99&at=2026-12-11T09%3A30%3A00%2B01%3A00"
      + "&on=2026-12-11&id=123e4567-e89b-12d3-a456-426614174000&mood=grumpy"
      + "&tags[]=a&tags[]=+b+&numbers[0]=1&numbers[1]=2&moods[]=HAPPY"
      + "&nick=ada&note=&scores[]=1&scores[]=2&e-mail=x%40y.z";

  private static Request request(Method method, String target, String body, String type) {
    return Request.of(method, target, Headers.of("Content-Type", type),
        body.getBytes(StandardCharsets.UTF_8), null);
  }

  private static void assertBound(AllTypes t) {
    assertThat(t.text()).isEqualTo("Hi");
    assertThat(t.count()).isEqualTo(12L);
    assertThat(t.small()).isEqualTo(7);
    assertThat(t.ratio()).isEqualTo(1.5);
    assertThat(t.flag()).isTrue();
    assertThat(t.boxed()).isEqualTo(9_000_000_000L);
    assertThat(t.maybeInt()).isNull();
    assertThat(t.maybeFlag()).isNull();
    assertThat(t.price()).isEqualByComparingTo(new BigDecimal("19.99"));
    assertThat(t.at()).isEqualTo(Instant.parse("2026-12-11T08:30:00Z"));
    assertThat(t.on()).isEqualTo(LocalDate.of(2026, 12, 11));
    assertThat(t.id()).isEqualTo(UUID.fromString("123e4567-e89b-12d3-a456-426614174000"));
    assertThat(t.mood()).isEqualTo(Mood.GRUMPY);
    assertThat(t.tags()).containsExactly("a", "b");
    assertThat(t.numbers()).containsExactly(1L, 2L);
    assertThat(t.moods()).containsExactly(Mood.HAPPY);
    assertThat(t.nick()).isEqualTo(Sometimes.of("ada"));
    assertThat(t.note()).isEqualTo(Sometimes.of(null));
    assertThat(t.scores().get()).containsExactly(1, 2);
    assertThat(t.email()).isEqualTo("x@y.z");
  }

  @Test
  void bindsEveryTypeFromJson() {
    assertBound(Validate.input(
        request(Method.POST, "/", JSON, "application/json"), AllTypes.class));
  }

  @Test
  void bindsEveryTypeFromAFormBody() {
    assertBound(Validate.input(
        request(Method.POST, "/", FORM, "application/x-www-form-urlencoded"), AllTypes.class));
  }

  @Test
  void bindsEveryTypeFromAQueryString() {
    assertBound(Validate.input(Request.of(Method.GET, "/?" + FORM), AllTypes.class));
  }

  @Test
  void aBodyOverridesTheQueryStringOnGetOnly() {
    Request get = request(Method.GET, "/?" + FORM, "text=Body", "application/x-www-form-urlencoded");
    assertThat(Validate.input(get, AllTypes.class).text()).isEqualTo("Body");
    Request post = request(Method.POST, "/?" + FORM, "text=Body",
        "application/x-www-form-urlencoded");
    assertThatThrownBy(() -> Validate.input(post, AllTypes.class))
        .isInstanceOf(ValidationException.class);
  }

  @Test
  void eachWrongTypeIsAMessageNotAnException() {
    String json = """
        {"text": 5, "count": "x", "small": 3000000000, "ratio": "abc", "flag": "maybe",
         "boxed": 1.5, "maybe_int": true, "price": "1,5", "at": "yesterday", "on": "2026-13-01",
         "id": "nope", "mood": "sad", "tags": "a", "numbers": [1, "x"], "moods": "HAPPY",
         "nick": ["x"], "scores": [1, "y"], "e-mail": {"a": 1}}
        """;
    ValidationException e = catchThrowableOfType(ValidationException.class, () ->
        Validate.input(InputData.json(json.getBytes(StandardCharsets.UTF_8)), AllTypes.class));
    assertThat(e.errors().asMap()).containsExactly(
        Map.entry("text", List.of("The text field must be a string.")),
        Map.entry("count", List.of("The count field must be an integer.")),
        Map.entry("small", List.of("The small field must be an integer.")),
        Map.entry("ratio", List.of("The ratio field must be a number.")),
        Map.entry("flag", List.of("The flag field must be true or false.")),
        Map.entry("boxed", List.of("The boxed field must be an integer.")),
        Map.entry("maybe_int", List.of("The maybe int field must be an integer.")),
        Map.entry("price", List.of("The price field must be a number.")),
        Map.entry("at", List.of("The at field must be a valid date.")),
        Map.entry("on", List.of("The on field must be a valid date.")),
        Map.entry("id", List.of("The id field must be a valid UUID.")),
        Map.entry("mood", List.of("The selected mood is invalid.")),
        Map.entry("tags", List.of("The tags field must be a list.")),
        Map.entry("numbers.1", List.of("The numbers.1 field must be an integer.")),
        Map.entry("moods", List.of("The moods field must be a list.")),
        Map.entry("nick", List.of("The nick field must be a string.")),
        Map.entry("scores.1", List.of("The scores.1 field must be an integer.")),
        Map.entry("e-mail", List.of("The e-mail field must be a string.")));
  }

  @Test
  void missingNonNullableComponentsAreRequired() {
    ValidationException e = catchThrowableOfType(ValidationException.class, () ->
        Validate.input(InputData.of(Map.of("text", "   ")), AllTypes.class));
    assertThat(e.errors().asMap().keySet()).containsExactly(
        "text", "count", "small", "ratio", "flag", "boxed", "price", "at", "on", "id", "mood",
        "tags", "numbers");
    assertThat(e.errors().first("small")).isEqualTo("The small field is required.");
    assertThat(e.getMessage()).isEqualTo("The text field is required. (and 12 more errors)");
  }

  @Test
  void trimsStringsAndTurnsEmptyOnesIntoNull() {
    StorePost post = Validate.input(
        InputData.of(Map.of("title", "  Hello  ", "body", "\tText\n", "votes", "3")),
        StorePost.class);
    assertThat(post).isEqualTo(new StorePost("Hello", "Text", Sometimes.of(3)));
    ValidationException e = catchThrowableOfType(ValidationException.class, () ->
        Validate.input(InputData.of(Map.of("title", "x", "body", "   ", "votes", "1")),
            StorePost.class));
    assertThat(e.errors().asMap())
        .containsExactly(Map.entry("body", List.of("The body field is required.")));
  }

  @Test
  void nestedInputsAndListsUseDottedKeysInFieldOrder() {
    String json = """
        {"author": {"name": "Ada Lovelace the first", "email": "nope"},
         "items": [{"sku": "a b", "quantity": 0}, {"sku": "ok", "quantity": "x"}, {"quantity": 2}],
         "tags": ["one", "two", "three", "four"],
         "reviewer": "bob"}
        """;
    ValidationException e = catchThrowableOfType(ValidationException.class, () ->
        Validate.input(InputData.json(json.getBytes(StandardCharsets.UTF_8)), StoreOrder.class));
    assertThat(e.errors().asMap()).containsExactly(
        Map.entry("author.name",
            List.of("The author.name field must not be greater than 10 characters.")),
        Map.entry("author.email",
            List.of("The author.email field must be a valid email address.")),
        Map.entry("items.0.sku", List.of(
            "The items.0.sku field must only contain letters, numbers, dashes, and underscores.")),
        Map.entry("items.0.quantity", List.of("The items.0.quantity field must be at least 1.")),
        Map.entry("items.1.quantity",
            List.of("The items.1.quantity field must be an integer.")),
        Map.entry("items.2.sku", List.of("The items.2.sku field is required.")),
        Map.entry("tags", List.of("The tags field must not have more than 3 items.")),
        Map.entry("reviewer", List.of("The reviewer field must be an array.")));
  }

  @Test
  void bindsNestedInputsFromAFormBody() {
    StoreOrder order = Validate.input(InputData.form(
        "author[name]=Ada&author[email]=ada%40example.com&items[0][sku]=a-1&items[0][quantity]=2"
            + "&items[1][sku]=b&items[1][quantity]=1&tags[]=x"), StoreOrder.class);
    assertThat(order).isEqualTo(new StoreOrder(
        new Author("Ada", "ada@example.com"),
        List.of(new LineItem("a-1", 2), new LineItem("b", 1)),
        List.of("x"),
        null));
  }

  @Test
  void aMissingNestedInputIsRequiredWithoutReportingItsFields() {
    ValidationException e = catchThrowableOfType(ValidationException.class, () ->
        Validate.input(InputData.of(Map.of("items", List.of(Map.of("sku", "a", "quantity", 1)),
            "tags", List.of())), StoreOrder.class));
    assertThat(e.errors().asMap())
        .containsExactly(Map.entry("author", List.of("The author field is required.")));
  }

  @Test
  void eachItemOfAListOfScalarsIsChecked() {
    ValidationException e = catchThrowableOfType(ValidationException.class, () ->
        Validate.input(InputData.of(Map.of("author", Map.of("name", "Ada"),
            "items", List.of(Map.of("sku", "a", "quantity", 1)),
            "tags", List.of("ok", "too-long"))), StoreOrder.class));
    assertThat(e.errors().asMap()).containsExactly(
        Map.entry("tags.1", List.of("The tags.1 field must not be greater than 5 characters.")));
  }

  @Test
  void inputMetaIsFoundOnceAndExplainsAMissingProcessor() {
    assertThat(InputMeta.of(StorePost.class)).isSameAs(StorePost_.META);
    assertThat(InputMeta.of(StorePost.class).field(StorePost_.VOTES))
        .isEqualTo(InputField.of("votes", FieldType.INTEGER).asSometimes());
    assertThatThrownBy(() -> InputMeta.of(String.class))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageStartingWith("no input metadata for java.lang.String: java.lang.String_ was "
            + "not generated. Annotate the record with @Input");
  }
}

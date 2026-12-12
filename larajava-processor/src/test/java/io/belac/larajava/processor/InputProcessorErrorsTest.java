package io.belac.larajava.processor;

import static io.belac.larajava.processor.InputSources.AUTHOR;
import static io.belac.larajava.processor.InputSources.input;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Each mistake in an `@Input` record is a compile error with a short message that says how to
/// fix it, on the line of the component (or of the record) at fault. Bodies start on line 7.
class InputProcessorErrorsTest {

  @TempDir
  Path dir;

  private List<String> errors(String body) {
    return TestCompiler.process(dir, AUTHOR, input("Form", body)).errors();
  }

  @Test
  void inputMustBeARecord() {
    assertThat(errors("""
        @Input
        public final class Form {}
        """))
        .containsExactly("8: @Input goes on a record: declare Form as a record");
  }

  @Test
  void inputMustBeTopLevel() {
    assertThat(errors("""
        public final class Form {
          @Input
          public record Inner(String name) {}
        }
        """))
        .containsExactly("9: @Input record Inner must be top-level: move it to its own file");
  }

  @Test
  void inputCannotBeGeneric() {
    assertThat(errors("""
        @Input
        public record Form<T>(String name) {}
        """))
        .containsExactly("8: @Input record Form cannot be generic: remove its type parameters");
  }

  @Test
  void rulesWithoutFormRequestAreRefused() {
    assertThat(errors("""
        @Input
        public record Form(String name) {
          public Rules rules() {
            return Rules.none();
          }
        }
        """))
        .containsExactly(
            "9: Form declares rules() but does not implement FormRequest: add `implements FormRequest`");
  }

  @Test
  void validatingAPlainRecordDoesNotCompile() {
    Compilation c = TestCompiler.compile(dir, true, List.of(), List.of(), List.of(AUTHOR,
        input("Handler", """
            public final class Handler {
              static Author read(io.belac.larajava.http.Request request) {
                return request.validate(Author.class);
              }
            }
            """)));
    assertThat(c.success()).isFalse();
    assertThat(c.errors()).singleElement().asString().startsWith("9: ");
  }

  @Test
  void componentTypeMustBeSupported() {
    assertThat(errors("""
        @Input
        public record Form(
            Object payload,
            List<List<String>> grid,
            java.util.Map<String, String> extras) {}
        """))
        .containsExactly(
            "9: unsupported input type Object for 'payload': use String, long, int, double, "
                + "boolean, their boxes, BigDecimal, Instant, LocalDate, UUID, an enum, an @Input "
                + "record, a List of these, or a Sometimes of any of them",
            "10: unsupported input type List<List<String>> for 'grid': use String, long, int, "
                + "double, boolean, their boxes, BigDecimal, Instant, LocalDate, UUID, an enum, "
                + "an @Input record, a List of these, or a Sometimes of any of them",
            "11: unsupported input type Map<String, String> for 'extras': use String, long, int, "
                + "double, boolean, their boxes, BigDecimal, Instant, LocalDate, UUID, an enum, "
                + "an @Input record, a List of these, or a Sometimes of any of them");
  }

  @Test
  void primitiveCannotBeNullable() {
    assertThat(errors("""
        @Input
        public record Form(
            @Nullable int votes) {}
        """))
        .containsExactly("9: 'votes' cannot be @Nullable because int is primitive: use Integer");
  }

  @Test
  void nestedRecordMustBeAnInput() {
    assertThat(errors("""
        @Input
        public record Form(
            Point at,
            List<Point> path) {
          public record Point(int x, int y) {}
        }
        """))
        .containsExactly(
            "9: Point is not an @Input record: annotate it with @Input",
            "10: Point is not an @Input record: annotate it with @Input");
  }

  @Test
  void fieldNamesMustBeUnique() {
    assertThat(errors("""
        @Input
        public record Form(
            String title,
            @Field("title") String heading) {}
        """))
        .containsExactly(
            "10: field 'title' is already bound by 'title': give one of them another @Field");
  }

  @Test
  void constantsMustBeUnique() {
    assertThat(errors("""
        @Input
        public record Form(
            @Field("e-mail") String email,
            @Field("e_mail") String other) {}
        """))
        .containsExactly(
            "10: fields 'e-mail' and 'e_mail' both make the constant E_MAIL: rename one with @Field");
  }

  @Test
  void aFieldCannotBecomeTheMetaConstant() {
    assertThat(errors("""
        @Input
        public record Form(
            String meta) {}
        """))
        .containsExactly("9: field 'meta' would be the constant META, which the generated class "
            + "cannot have: rename it with @Field");
  }

  @Test
  void fieldNamesCannotLookLikePaths() {
    assertThat(errors("""
        @Input
        public record Form(
            @Field("author.name") String name) {}
        """))
        .containsExactly(
            "9: 'author.name' is not a valid field name: leave out dots, brackets, * and spaces");
  }

  @Test
  void sometimesIsNeverNullable() {
    assertThat(errors("""
        @Input
        public record Form(
            @Nullable Sometimes<String> nick,
            List<@Nullable String> tags) {}
        """))
        .containsExactly(
            "9: 'nick' is a Sometimes, which is never null: drop @Nullable "
                + "(write Sometimes<@Nullable T> to allow a null value)",
            "10: the items of 'tags' cannot be null: drop @Nullable from the item type");
  }

  @Test
  void anEnumNeedsAConstant() {
    assertThat(errors("""
        @Input
        public record Form(
            Empty kind) {
          public enum Empty {}
        }
        """))
        .containsExactly("9: enum Empty has no constants, so 'kind' cannot be bound");
  }
}

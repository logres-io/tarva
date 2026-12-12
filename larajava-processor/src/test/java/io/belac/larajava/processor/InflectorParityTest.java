package io.belac.larajava.processor;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/// The processor's [Inflector] is a copy of the runtime one; both must give the same answers.
class InflectorParityTest {

  private static final List<String> WORDS = List.of(
      "", "post", "Post", "BlogPost", "blog_post", "blog_posts", "userId", "HTMLPage",
      "httpURLValue", "address2", "line2Text", "user_Id", "URL", "category", "categories", "day",
      "days", "key", "status", "statuses", "box", "boxes", "bus", "buses", "quiz", "quizzes",
      "buzz", "church", "wish", "address", "addresses", "house", "houses", "photo", "hero",
      "heroes", "person", "people", "Person", "child", "children", "man", "woman", "tooth",
      "foot", "mouse", "goose", "ox", "leaf", "leaves", "wolf", "knife", "life", "movie",
      "movies", "index", "matrix", "criterion", "analysis", "sheep", "fish", "news", "data",
      "series", "species", "information", "sales_person", "api_token", "ApiToken",
      "PersonalAccessToken", "role_user", "tag", "Tag", "comment", "virus", "viruses", "alias");

  @Test
  void bothInflectorsAgreeOnEveryWord() {
    for (String w : WORDS) {
      assertThat(Inflector.snake(w)).as("snake(%s)", w)
          .isEqualTo(io.belac.larajava.database.model.Inflector.snake(w));
      assertThat(Inflector.plural(w)).as("plural(%s)", w)
          .isEqualTo(io.belac.larajava.database.model.Inflector.plural(w));
      assertThat(Inflector.singular(w)).as("singular(%s)", w)
          .isEqualTo(io.belac.larajava.database.model.Inflector.singular(w));
      assertThat(Inflector.tableName(w)).as("tableName(%s)", w)
          .isEqualTo(io.belac.larajava.database.model.Inflector.tableName(w));
    }
  }
}

package io.belac.larajava.database.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class InflectorTest {

  @Test
  void snakeSplitsWordsAndAcronyms() {
    assertThat(Inflector.snake("BlogPost")).isEqualTo("blog_post");
    assertThat(Inflector.snake("userId")).isEqualTo("user_id");
    assertThat(Inflector.snake("HTMLPage")).isEqualTo("html_page");
    assertThat(Inflector.snake("httpURLValue")).isEqualTo("http_url_value");
    assertThat(Inflector.snake("id")).isEqualTo("id");
    assertThat(Inflector.snake("address2")).isEqualTo("address2");
    assertThat(Inflector.snake("already_snake")).isEqualTo("already_snake");
  }

  @Test
  void pluralFollowsRegularRules() {
    assertThat(Inflector.plural("blog_post")).isEqualTo("blog_posts");
    assertThat(Inflector.plural("category")).isEqualTo("categories");
    assertThat(Inflector.plural("day")).isEqualTo("days");
    assertThat(Inflector.plural("status")).isEqualTo("statuses");
    assertThat(Inflector.plural("box")).isEqualTo("boxes");
    assertThat(Inflector.plural("bus")).isEqualTo("buses");
    assertThat(Inflector.plural("church")).isEqualTo("churches");
    assertThat(Inflector.plural("wish")).isEqualTo("wishes");
    assertThat(Inflector.plural("address")).isEqualTo("addresses");
    assertThat(Inflector.plural("photo")).isEqualTo("photos");
  }

  @Test
  void pluralKnowsIrregularAndUncountableWords() {
    assertThat(Inflector.plural("person")).isEqualTo("people");
    assertThat(Inflector.plural("child")).isEqualTo("children");
    assertThat(Inflector.plural("quiz")).isEqualTo("quizzes");
    assertThat(Inflector.plural("leaf")).isEqualTo("leaves");
    assertThat(Inflector.plural("sheep")).isEqualTo("sheep");
    assertThat(Inflector.plural("news")).isEqualTo("news");
    assertThat(Inflector.plural("sales_person")).isEqualTo("sales_people");
    assertThat(Inflector.plural("people")).isEqualTo("people");
  }

  @Test
  void pluralKeepsTheCaseOfTheWord() {
    assertThat(Inflector.plural("Person")).isEqualTo("People");
    assertThat(Inflector.plural("Category")).isEqualTo("Categories");
    assertThat(Inflector.plural("URL")).isEqualTo("URLS");
  }

  @Test
  void singularUndoesCommonPlurals() {
    assertThat(Inflector.singular("blog_posts")).isEqualTo("blog_post");
    assertThat(Inflector.singular("categories")).isEqualTo("category");
    assertThat(Inflector.singular("people")).isEqualTo("person");
    assertThat(Inflector.singular("children")).isEqualTo("child");
    assertThat(Inflector.singular("statuses")).isEqualTo("status");
    assertThat(Inflector.singular("status")).isEqualTo("status");
    assertThat(Inflector.singular("boxes")).isEqualTo("box");
    assertThat(Inflector.singular("buses")).isEqualTo("bus");
    assertThat(Inflector.singular("houses")).isEqualTo("house");
    assertThat(Inflector.singular("quizzes")).isEqualTo("quiz");
    assertThat(Inflector.singular("leaves")).isEqualTo("leaf");
    assertThat(Inflector.singular("movies")).isEqualTo("movie");
    assertThat(Inflector.singular("sheep")).isEqualTo("sheep");
    assertThat(Inflector.singular("addresses")).isEqualTo("address");
  }

  @Test
  void tableNameIsTheSnakePluralOfARecordName() {
    assertThat(Inflector.tableName("Post")).isEqualTo("posts");
    assertThat(Inflector.tableName("BlogPost")).isEqualTo("blog_posts");
    assertThat(Inflector.tableName("Category")).isEqualTo("categories");
    assertThat(Inflector.tableName("Person")).isEqualTo("people");
    assertThat(Inflector.tableName("HTMLPage")).isEqualTo("html_pages");
  }
}

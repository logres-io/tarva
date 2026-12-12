package io.belac.larajava.database.model;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.json.Json;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/// Models written as JSON the way Laravel writes them: columns by column name with explicit
/// nulls, then only the loaded relationships and counts.
class ModelJsonTest {

  private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

  @BeforeAll
  static void install() {
    Json.install(ModelJsonModule.INSTANCE);
  }

  private static User ada() {
    return new User(7, "Ada", "ada@x.test", false, new BigDecimal("1.50"), AT, AT,
        null, null, null, null);
  }

  private static Post post(
      long id, @Nullable User user, @Nullable List<Comment> comments,
      @Nullable Integer commentsCount) {
    return new Post(id, 7, "Hello", null, PostStatus.PUBLISHED, 3, null, null, AT, AT,
        user, comments, null, commentsCount);
  }

  private static JsonNode tree(Object value) {
    return Json.tree(Json.bytes(value));
  }

  @Test
  void aModelIsWrittenWithColumnNamesNullsLoadedRelationshipsAndCounts() {
    Post post = post(1, ada(), null, 3);

    assertThat(Json.string(post)).isEqualTo("{\"id\":1,\"user_id\":7,\"title\":\"Hello\","
        + "\"body\":null,\"status\":\"PUBLISHED\",\"votes\":3,\"rating\":null,"
        + "\"published_at\":null,\"created_at\":\"2026-12-01T10:00:00Z\","
        + "\"updated_at\":\"2026-12-01T10:00:00Z\","
        + "\"user\":{\"id\":7,\"name\":\"Ada\",\"email\":\"ada@x.test\",\"admin\":false,"
        + "\"credit\":1.50,\"created_at\":\"2026-12-01T10:00:00Z\","
        + "\"updated_at\":\"2026-12-01T10:00:00Z\"},"
        + "\"comments_count\":3}");
  }

  @Test
  void unloadedRelationshipsAndUncountedCountsAreLeftOut() {
    JsonNode json = tree(post(1, null, null, null));

    assertThat(json.has("body")).isTrue();
    assertThat(json.get("body").isNull()).isTrue();
    assertThat(json.get("published_at").isNull()).isTrue();
    assertThat(json.has("user")).isFalse();
    assertThat(json.has("comments")).isFalse();
    assertThat(json.has("tags")).isFalse();
    assertThat(json.has("comments_count")).isFalse();
    assertThat(json.propertyNames()).containsExactly("id", "user_id", "title", "body",
        "status", "votes", "rating", "published_at", "created_at", "updated_at");
  }

  @Test
  void aLoadedEmptyListIsAnEmptyArrayAndAZeroCountIsWritten() {
    Post post = new Post(1, 7, "Hello", "Text", PostStatus.DRAFT, 0, 4.5, AT, AT, AT,
        null, List.of(), List.of(), 0);

    assertThat(Json.string(post)).endsWith(
        ",\"comments\":[],\"tags\":[],\"comments_count\":0}");
    assertThat(Json.string(post))
        .contains("\"rating\":4.5", "\"published_at\":\"2026-12-01T10:00:00Z\"");
  }

  @Test
  void nestedLoadedModelsAreWrittenTheSameWay() {
    Comment comment = new Comment(4, 1, 7, "Nice", AT, null, ada());
    JsonNode json = tree(post(1, ada(), List.of(comment), null));

    JsonNode first = json.get("comments").get(0);
    assertThat(first.get("content").asString()).isEqualTo("Nice");
    assertThat(first.get("author_id").asLong()).isEqualTo(7);
    assertThat(first.has("post")).isFalse();
    assertThat(first.get("writer").get("name").asString()).isEqualTo("Ada");
    assertThat(first.get("writer").has("posts_count")).isFalse();
    assertThat(json.get("user").get("email").asString()).isEqualTo("ada@x.test");
  }

  @Test
  void aSelfReferencingModelNestsItsChildren() {
    Category leaf = new Category(4, 2L, "a1", null, List.of());
    Category root = new Category(2, null, "a", null, List.of(leaf));

    assertThat(Json.string(root)).isEqualTo("{\"id\":2,\"parent_id\":null,\"name\":\"a\","
        + "\"children\":[{\"id\":4,\"parent_id\":2,\"name\":\"a1\",\"children\":[]}]}");
  }

  @Test
  void twoWordRelationshipsAndCountsAreSnakeCase() {
    Author author = new Author(1, "Q", List.of(new BlogPost(5, 1, "Hi", null)), 1);

    assertThat(Json.string(author)).isEqualTo("{\"id\":1,\"pen_name\":\"Q\","
        + "\"blog_posts\":[{\"id\":5,\"author_id\":1,\"title\":\"Hi\"}],\"blog_posts_count\":1}");
  }

  @Test
  void aUuidKeyedModelWritesItsValuesWithTheMappersSerializers() {
    UUID id = UUID.fromString("0190a6a8-7a3e-7cc1-8e5b-2f0d3c4b5a69");
    ApiToken token = new ApiToken(id, 7, "ci", "key".getBytes(StandardCharsets.UTF_8),
        TokenScope.WRITE, 2, 0.5, null, 9L, null,
        LocalDateTime.parse("2027-01-01T08:00:00"), null, null, null);

    assertThat(Json.string(token)).isEqualTo("{\"id\":\"" + id + "\",\"user_id\":7,"
        + "\"name\":\"ci\",\"secret\":\"a2V5\",\"scope\":\"WRITE\",\"uses\":2,\"weight\":0.5,"
        + "\"rate_limit\":null,\"last_ip\":9,\"revoked\":null,"
        + "\"expires_at\":\"2027-01-01T08:00:00\",\"replaced_by\":null,\"fingerprint\":null}");
  }

  @Test
  void modelsInsideOtherValuesUseTheModelSerializer() {
    Map<String, Object> wrapped = Map.of("posts", List.of(post(1, null, null, 2)));

    JsonNode json = tree(wrapped);

    assertThat(json.get("posts").get(0).get("user_id").asLong()).isEqualTo(7);
    assertThat(json.get("posts").get(0).get("body").isNull()).isTrue();
    assertThat(json.get("posts").get(0).get("comments_count").asInt()).isEqualTo(2);
  }

  @Test
  void aRecordWithoutModelMetadataIsWrittenByJackson() {
    assertThat(ModelMetas.find(NotAModel.class)).isNull();
    assertThat(ModelMetas.find(NotAModel.class)).isNull();
    assertThat(ModelMetas.find(String.class)).isNull();
    assertThat(ModelMetas.find(Post.class)).isSameAs(Post_.META);

    assertThat(Json.string(new NotAModel(3))).isEqualTo("{\"id\":3}");
  }

  @Test
  void installingTheModuleTwiceIsHarmless() {
    JsonMapper before = Json.mapper();

    Json.install(ModelJsonModule.INSTANCE);
    Json.install(ModelJsonModule.INSTANCE);

    assertThat(Json.mapper()).isSameAs(before);
    long installed = 0;
    for (JacksonModule m : Json.mapper().registeredModules()) {
      if (m.getRegistrationId().equals(ModelJsonModule.INSTANCE.getRegistrationId())) {
        installed++;
      }
    }
    assertThat(installed).isEqualTo(1);
    assertThat(Json.string(post(1, null, null, null))).contains("\"user_id\":7");
  }
}

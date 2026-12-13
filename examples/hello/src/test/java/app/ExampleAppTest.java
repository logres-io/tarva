package app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/// The web routes, the CPU pool, the token and the console.
class ExampleAppTest {

  private TestApp t;

  @BeforeEach
  void boot() {
    t = new TestApp();
  }

  @AfterEach
  void close() {
    t.close();
  }

  @Test
  void greetsByTimeOfDay() {
    t.http.get("/hello/Ada").assertOk().assertSee("Good morning, Ada, from Hello.");
    t.clock.set(Instant.parse("2026-12-11T19:00:00Z"));
    t.http.get("/hello/Ada").assertSee("Good evening, Ada");
  }

  @Test
  void namesAreLettersOnly() {
    t.http.get("/hello/R2D2").assertNotFound();
  }

  @Test
  void redirectsByRouteName() {
    t.http.get("/hi/Grace").assertRedirect("/hello/Grace");
  }

  @Test
  void countsPrimesOnTheCpuPool() {
    t.api.getJson("/api/primes/100").assertOk().assertJsonPath("primes", 25);
    t.api.getJson("/api/primes/99999999").assertUnprocessable();
  }

  @Test
  void primesNeedTheToken() {
    t.http.getJson("/api/primes/100")
        .assertUnauthorized()
        .assertJsonPath("message", "Unauthenticated.");
    t.http.withHeader("Authorization", "Bearer wrong").getJson("/api/primes/100")
        .assertUnauthorized();
  }

  @Test
  void listsRoutes() {
    CommandResult result = t.run("route:list");

    assertThat(result.code()).isZero();
    assertThat(result.out())
        .contains("GET|HEAD  /api/posts")
        .contains("api.posts.show")
        .contains("POST      /api/posts/{post}/comments")
        .contains("PUT       /api/posts/{post}")
        .contains("Showing [12] routes");
  }

  @Test
  void rendersInertiaPageAndLoadsDeferredProps() {
    t.http.get("/inertia")
        .assertOk()
        .assertInertia("Hello")
        .assertProp("greeting", "Hello from Seroni")
        .assertPropMissing("stats")
        .assertDeferred("stats")
        .loadDeferredProps()
        .assertOk()
        .assertProp("stats.java", Runtime.version().feature());
  }

  @Test
  void migrateStatusListsEveryMigrationAsRan() {
    CommandResult result = t.run("migrate:status");

    assertThat(result.code()).isZero();
    assertThat(result.out().lines().toList()).containsSubsequence(
        "MIGRATION                                BATCH  STATUS",
        "2026_12_01_000000_create_users_table     1      ran",
        "2026_12_01_000001_create_posts_table     1      ran",
        "2026_12_01_000002_create_comments_table  1      ran");
  }

  @Test
  void migrateFreshStartsOverWithEmptyTables() {
    t.post("Hello", null);

    CommandResult result = t.run("migrate:fresh");

    assertThat(result.code()).isZero();
    assertThat(result.out()).contains("Dropped all tables.");
    t.api.postJson("/api/posts/1/publish", Map.of()).assertNotFound();
  }
}

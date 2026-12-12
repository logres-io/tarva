package io.belac.larajava.database.pagination;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Response;
import io.belac.larajava.json.Json;
import io.belac.larajava.routing.Router;
import io.belac.larajava.testing.TestClient;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PaginatorTest {

  private final List<Application> apps = new ArrayList<>();

  @AfterEach
  void close() {
    apps.forEach(Application::close);
  }

  /// A client for an app with `APP_URL` set to `appUrl` (none when empty) and `routes`.
  private TestClient client(String appUrl, Consumer<Router> routes) {
    Map<String, String> env = appUrl.isEmpty() ? Map.of() : Map.of("APP_URL", appUrl);
    Application app = Application.configure(Env.of(env)).withRouting(routes).build();
    apps.add(app);
    return TestClient.of(app);
  }

  private static List<String> labels(Paginator<?> paginator) {
    return paginator.links().stream().map(PageLink::label).toList();
  }

  // ---- JSON ------------------------------------------------------------------------------

  @Test
  void aMiddlePageIsWrittenInLaravelsShapeAndKeyOrder() {
    TestClient http = client("https://example.com/", r -> r.get("/users", request ->
        Response.json(Paginator.of(List.of("e", "f"), 10, Page.fromRequest(2)))));

    String json = http.get("/users?page=3").assertOk().text();

    String u = "https://example.com/users?page=";
    assertThat(json).isEqualTo("{\"current_page\":3,\"data\":[\"e\",\"f\"],"
        + "\"first_page_url\":\"" + u + "1\",\"from\":5,\"last_page\":5,"
        + "\"last_page_url\":\"" + u + "5\",\"links\":["
        + "{\"url\":\"" + u + "2\",\"label\":\"&laquo; Previous\",\"page\":2,\"active\":false},"
        + "{\"url\":\"" + u + "1\",\"label\":\"1\",\"page\":1,\"active\":false},"
        + "{\"url\":\"" + u + "2\",\"label\":\"2\",\"page\":2,\"active\":false},"
        + "{\"url\":\"" + u + "3\",\"label\":\"3\",\"page\":3,\"active\":true},"
        + "{\"url\":\"" + u + "4\",\"label\":\"4\",\"page\":4,\"active\":false},"
        + "{\"url\":\"" + u + "5\",\"label\":\"5\",\"page\":5,\"active\":false},"
        + "{\"url\":\"" + u + "4\",\"label\":\"Next &raquo;\",\"page\":4,\"active\":false}],"
        + "\"next_page_url\":\"" + u + "4\",\"path\":\"https://example.com/users\","
        + "\"per_page\":2,\"prev_page_url\":\"" + u + "2\",\"to\":6,\"total\":10}");
  }

  @Test
  void anEmptyPageWritesItsNullsExplicitly() {
    Paginator<String> empty = Paginator.of(List.of(), 0, Page.of(1, 15));

    assertThat(Json.string(empty)).isEqualTo("{\"current_page\":1,\"data\":[],"
        + "\"first_page_url\":\"?page=1\",\"from\":null,\"last_page\":1,"
        + "\"last_page_url\":\"?page=1\",\"links\":["
        + "{\"url\":null,\"label\":\"&laquo; Previous\",\"page\":null,\"active\":false},"
        + "{\"url\":\"?page=1\",\"label\":\"1\",\"page\":1,\"active\":true},"
        + "{\"url\":null,\"label\":\"Next &raquo;\",\"page\":null,\"active\":false}],"
        + "\"next_page_url\":null,\"path\":\"\",\"per_page\":15,\"prev_page_url\":null,"
        + "\"to\":null,\"total\":0}");
  }

  @Test
  void aSimplePaginatorIsWrittenWithoutTotalsOrLinks() {
    TestClient http = client("", r -> r.get("/tags", request -> Response.json(
        SimplePaginator.of(List.of("c", "d"), true, Page.fromRequest(2)))));

    String json = http.get("/tags?page=2").assertOk().text();

    String u = "http://localhost/tags?page=";
    assertThat(json).isEqualTo("{\"current_page\":2,\"current_page_url\":\"" + u + "2\","
        + "\"data\":[\"c\",\"d\"],\"first_page_url\":\"" + u + "1\",\"from\":3,"
        + "\"next_page_url\":\"" + u + "3\",\"path\":\"http://localhost/tags\",\"per_page\":2,"
        + "\"prev_page_url\":\"" + u + "1\",\"to\":4}");
  }

  @Test
  void theLastSimplePageHasNoNextUrl() {
    SimplePaginator<String> last = SimplePaginator.of(List.of("e"), false, Page.of(3, 2));
    assertThat(last.hasMorePages()).isFalse();
    assertThat(last.nextPageUrl()).isNull();
    assertThat(last.previousPageUrl()).isEqualTo("?page=2");
    assertThat(last.from()).isEqualTo(5L);
    assertThat(last.to()).isEqualTo(5L);
    assertThat(Json.string(last)).contains("\"next_page_url\":null");
  }

  // ---- Page maths ------------------------------------------------------------------------

  @Test
  void pageMathsAtTheEdges() {
    Paginator<String> exact = Paginator.of(List.of("u", "v"), 6, Page.of(3, 2));
    assertThat(exact.lastPage()).isEqualTo(3);
    assertThat(exact.hasMorePages()).isFalse();
    assertThat(exact.from()).isEqualTo(5L);
    assertThat(exact.to()).isEqualTo(6L);
    assertThat(exact.nextPageUrl()).isNull();

    Paginator<String> partial = Paginator.of(List.of("w"), 7, Page.of(4, 2));
    assertThat(partial.lastPage()).isEqualTo(4);
    assertThat(partial.to()).isEqualTo(7L);

    Paginator<String> beyond = Paginator.of(List.of(), 7, Page.of(9, 2));
    assertThat(beyond.lastPage()).isEqualTo(4);
    assertThat(beyond.hasMorePages()).isFalse();
    assertThat(beyond.from()).isNull();
    assertThat(beyond.previousPageUrl()).isEqualTo("?page=8");
    assertThat(beyond.nextPageUrl()).isNull();

    Paginator<Integer> mapped = exact.map(String::length);
    assertThat(mapped.items()).containsExactly(1, 1);
    assertThat(mapped.total()).isEqualTo(6);
    assertThat(mapped.items()).isUnmodifiable();
  }

  @Test
  void pageChecksItsNumbersAndKnowsItsOffset() {
    assertThat(Page.of(3, 15).offset()).isEqualTo(30);
    assertThat(Page.of(3, 15).parameter()).isEqualTo("page");
    assertThat(new Page(Integer.MAX_VALUE, Integer.MAX_VALUE, "p").offset())
        .isEqualTo((long) (Integer.MAX_VALUE - 1) * Integer.MAX_VALUE);
    assertThatThrownBy(() -> Page.of(0, 15)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Page.of(1, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Page(1, 1, "")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void thePageNumberIsReadFromTheRequest() {
    TestClient http = client("", r -> {
      r.get("/a", request -> Response.text(Integer.toString(Page.fromRequest(5).number())));
      r.get("/b", request -> Response.text(
          Integer.toString(Page.fromRequest("users", 5).number())));
    });

    assertThat(http.get("/a?page=4").text()).isEqualTo("4");
    assertThat(http.get("/a").text()).isEqualTo("1");
    assertThat(http.get("/a?page=abc").text()).isEqualTo("1");
    assertThat(http.get("/a?page=0").text()).isEqualTo("1");
    assertThat(http.get("/a?page=-3").text()).isEqualTo("1");
    assertThat(http.get("/a?page=99999999999").text()).isEqualTo("1");
    assertThat(http.get("/b?users=2&page=7").text()).isEqualTo("2");
    assertThatThrownBy(() -> Page.fromRequest(5)).isInstanceOf(IllegalStateException.class);
  }

  // ---- Links -----------------------------------------------------------------------------

  @Test
  void theLinkWindowShowsTheEndsAndTheCurrentPagesNeighbours() {
    List<String> none = List.of();
    Paginator<String> middle = Paginator.of(none, 200, Page.of(10, 10));
    assertThat(labels(middle)).containsExactly("&laquo; Previous", "1", "2", "...",
        "7", "8", "9", "10", "11", "12", "13", "...", "19", "20", "Next &raquo;");
    PageLink gap = middle.links().get(3);
    assertThat(gap).isEqualTo(new PageLink(null, "...", null, false));
    assertThat(middle.links().get(7)).isEqualTo(new PageLink("?page=10", "10", 10, true));

    assertThat(labels(Paginator.of(none, 200, Page.of(1, 10)))).containsExactly(
        "&laquo; Previous", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "...",
        "19", "20", "Next &raquo;");
    assertThat(labels(Paginator.of(none, 200, Page.of(20, 10)))).containsExactly(
        "&laquo; Previous", "1", "2", "...", "11", "12", "13", "14", "15", "16", "17", "18",
        "19", "20", "Next &raquo;");
    assertThat(labels(Paginator.of(none, 130, Page.of(5, 10)))).containsExactly(
        "&laquo; Previous", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12",
        "13", "Next &raquo;");
  }

  @Test
  void onEachSideNarrowsTheWindow() {
    Paginator<String> page = Paginator.<String>of(List.of(), 200, Page.of(10, 10)).onEachSide(1);
    assertThat(labels(page)).containsExactly("&laquo; Previous", "1", "2", "...",
        "9", "10", "11", "...", "19", "20", "Next &raquo;");
    assertThat(labels(page.onEachSide(0))).containsExactly("&laquo; Previous", "1", "2", "...",
        "10", "...", "19", "20", "Next &raquo;");
    assertThat(labels(Paginator.of(List.of(), 200, Page.of(3, 10)).onEachSide(1)))
        .containsExactly("&laquo; Previous", "1", "2", "3", "4", "5", "6", "...", "19", "20",
            "Next &raquo;");
    assertThatThrownBy(() -> page.onEachSide(-1)).isInstanceOf(IllegalArgumentException.class);
  }

  // ---- URLs ------------------------------------------------------------------------------

  @Test
  void urlsUseAppUrlTheHostOrNothing() {
    TestClient withAppUrl = client("https://example.com", r -> r.get("/posts", request ->
        Response.text(Paginator.of(List.of(), 0, Page.fromRequest(10)).url(2))));
    assertThat(withAppUrl.get("/posts").text()).isEqualTo("https://example.com/posts?page=2");

    TestClient withHost = client("", r -> r.get("/posts", request ->
        Response.text(Paginator.of(List.of(), 0, Page.fromRequest(10)).url(2))));
    assertThat(withHost.get("/posts?page=4").text()).isEqualTo("http://localhost/posts?page=2");

    assertThat(Paginator.of(List.of(), 0, Page.of(1, 10)).url(0)).isEqualTo("?page=1");
    assertThat(Paginator.of(List.of(), 0, new Page(1, 10, "users")).url(3))
        .isEqualTo("?users=3");
  }

  @Test
  void urlsCanKeepTheQueryStringAppendParametersAndChangeThePath() {
    TestClient http = client("https://example.com", r -> r.get("/users", request -> {
      Paginator<String> page = Paginator.of(List.of(), 30, Page.fromRequest(10));
      Map<String, String> extra = new LinkedHashMap<>();
      extra.put("q", "a b&c");
      extra.put("empty", "");
      extra.put("page", "9");
      return Response.text(String.join("\n",
          page.url(3),
          page.withQueryString().url(3),
          page.withQueryString().appends(extra).url(3),
          page.appends(Map.of("sort", "new")).withQueryString().url(3),
          page.withPath("/admin/users").url(1),
          page.withPath("https://other.test/list/").url(1),
          page.withPath("/admin/users").path()));
    }));

    List<String> urls = http.get("/users?sort=name&page=2&tag=a&tag=b").text().lines().toList();

    assertThat(urls).containsExactly(
        "https://example.com/users?page=3",
        "https://example.com/users?sort=name&tag=a&tag=b&page=3",
        "https://example.com/users?sort=name&tag=a&tag=b&q=a+b%26c&page=3",
        "https://example.com/users?sort=name&tag=a&tag=b&page=3",
        "https://example.com/admin/users?page=1",
        "https://other.test/list?page=1",
        "https://example.com/admin/users");
  }

  @Test
  void aPaginatorCapturesItsUrlsSoItCanBeWrittenOutsideTheRequest() {
    List<Paginator<String>> kept = new ArrayList<>();
    TestClient http = client("", r -> r.get("/later", request -> {
      kept.add(Paginator.of(List.of("x"), 5, Page.fromRequest(1)).withQueryString());
      return Response.text("ok");
    }));
    http.get("/later?page=2&q=z");

    Paginator<String> paginator = kept.getFirst();
    assertThat(paginator.nextPageUrl()).isEqualTo("http://localhost/later?q=z&page=3");
    assertThat(Json.string(paginator)).contains("\"path\":\"http://localhost/later\"");
  }
}

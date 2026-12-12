import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.*;
import java.lang.management.ManagementFactory;
import java.util.Map;

public class AllocProbe {
  static final com.sun.management.ThreadMXBean TM =
      (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

  static long measure(Application app, Request r, int n) {
    for (int i = 0; i < 60_000; i++) app.handle(r);
    long id = Thread.currentThread().threadId();
    long before = TM.getThreadAllocatedBytes(id);
    for (int i = 0; i < n; i++) app.handle(r);
    return (TM.getThreadAllocatedBytes(id) - before) / n;
  }

  public static void main(String[] a) throws Exception {
    byte[] hello = "hello".getBytes();
    Response fixed = Response.bytes(200, hello, "text/plain");
    Application app = Application.configure(Env.of(Map.of()))
        .withMiddleware(m -> m.append((req, next) -> next.handle(req)))
        .withRouting(r -> {
          r.get("/plain", req -> fixed);
          r.get("/text", req -> Response.text("hello"));
          r.get("/users/{id}/posts/{post}", req -> Response.text(req.param("post")));
          r.get("/json", req -> Response.json(Map.of("id", 1, "name", "Ada")));
        }).build();
    Headers h = Headers.of("Host", "localhost", "Accept", "*/*", "User-Agent", "probe");
    System.out.println("literal, prebuilt response : " + measure(app, Request.of(Method.GET, "/plain", h, new byte[0], null), 200_000) + " B/req");
    System.out.println("literal, text response     : " + measure(app, Request.of(Method.GET, "/text", h, new byte[0], null), 200_000) + " B/req");
    System.out.println("two params                 : " + measure(app, Request.of(Method.GET, "/users/42/posts/7", h, new byte[0], null), 200_000) + " B/req");
    System.out.println("json                       : " + measure(app, Request.of(Method.GET, "/json", h, new byte[0], null), 200_000) + " B/req");
    System.out.println("404 (html)                 : " + measure(app, Request.of(Method.GET, "/nope", h, new byte[0], null), 200_000) + " B/req");
    // JSON on fresh virtual threads: does the mapper's buffer pool survive thread-per-request?
    Request jr = Request.of(Method.GET, "/json", h, new byte[0], null);
    for (int i = 0; i < 20_000; i++) { Thread t = Thread.startVirtualThread(() -> app.handle(jr)); t.join(); }
    long b = TM.getTotalThreadAllocatedBytes(); int n = 50_000;
    for (int i = 0; i < n; i++) { Thread t = Thread.startVirtualThread(() -> app.handle(jr)); t.join(); }
    System.out.println("json, one fresh VT each    : " + (TM.getTotalThreadAllocatedBytes() - b) / n + " B/req (includes the thread itself)");
    Request pr = Request.of(Method.GET, "/plain", h, new byte[0], null);
    b = TM.getTotalThreadAllocatedBytes();
    for (int i = 0; i < n; i++) { Thread t = Thread.startVirtualThread(() -> app.handle(pr)); t.join(); }
    System.out.println("plain, one fresh VT each   : " + (TM.getTotalThreadAllocatedBytes() - b) / n + " B/req (includes the thread itself)");
    app.close();
  }
}

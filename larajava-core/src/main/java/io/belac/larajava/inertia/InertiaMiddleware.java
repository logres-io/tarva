package io.belac.larajava.inertia;

import io.belac.larajava.foundation.Current;
import io.belac.larajava.foundation.DefaultExceptionHandler;
import io.belac.larajava.head.Head;
import io.belac.larajava.http.Cookie;
import io.belac.larajava.http.Handler;
import io.belac.larajava.http.Header;
import io.belac.larajava.http.HttpException;
import io.belac.larajava.http.Method;
import io.belac.larajava.http.Middleware;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import io.belac.larajava.session.Session;
import io.belac.larajava.validation.ValidationErrors;
import io.belac.larajava.vite.Vite;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Turns on Inertia for the routes it wraps: shared props, asset versioning, validation
/// errors and the protocol's headers. Add it to the `web` group, after the session:
///
/// ```java
/// .withMiddleware(m -> m.webDefaults()
///     .alias("inertia", InertiaMiddleware.builder()
///         .share(request -> Map.of("auth", Map.of("user", Inertia.lazy(Auth::user))))
///         .errorPage("Error")
///         .build())
///     .appendToGroup("web", "inertia"))
/// ```
///
/// After a `PUT`, `PATCH` or `DELETE` visit it turns a `302` into a `303`, so the client
/// follows the redirect with a `GET`.
public final class InertiaMiddleware implements Middleware {

  private static final Logger LOG = LoggerFactory.getLogger(InertiaMiddleware.class);

  private final String rootView;
  private final String rootId;
  private final @Nullable SharedProps share;
  private final @Nullable AssetVersion version;
  private final @Nullable String errorPage;
  private final boolean encryptHistory;
  private final boolean allErrors;

  // Read from the configuration on the first request; the same for every one after.
  private volatile boolean ssrRead;
  private volatile @Nullable InertiaSsr ssr;

  InertiaMiddleware(
      String rootView,
      String rootId,
      @Nullable SharedProps share,
      @Nullable AssetVersion version,
      @Nullable String errorPage,
      boolean encryptHistory,
      boolean allErrors) {
    this.rootView = rootView;
    this.rootId = rootId;
    this.share = share;
    this.version = version;
    this.errorPage = errorPage;
    this.encryptHistory = encryptHistory;
    this.allErrors = allErrors;
  }

  /// With every option at its default: root view `app`, mount element `app`, the Vite
  /// manifest's hash as the asset version, no shared props and no error page.
  public static InertiaMiddleware defaults() {
    return builder().build();
  }

  public static InertiaMiddlewareBuilder builder() {
    return new InertiaMiddlewareBuilder();
  }

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    boolean visit = request.header(InertiaHeaders.INERTIA) != null;
    AssetVersion versioned = version;
    String current = versioned == null ? Vite.current().version() : versioned.current(request);
    if (visit && request.method() == Method.GET) {
      String sent = request.header(InertiaHeaders.VERSION);
      if (!current.equals(sent == null ? "" : sent)) {
        return versionChanged(request, current);
      }
    }

    InertiaState state = new InertiaState(
        rootView, rootId, current, shared(request), ssr(), encryptHistory);
    Current.setAttribute(InertiaState.ATTR, state);

    Response response = vary(errorPage(request, next.handle(request)));
    if (isRedirect(response.status()) && request.hasSession()) {
      Session session = request.session();
      if (session.has(InertiaPage.FLASH_KEY)) {
        // Flash data the visitor hasn't seen yet survives another redirect.
        session.keep(InertiaPage.FLASH_KEY);
      }
    }
    return visit ? visitRedirect(request, response) : response;
  }

  /// The props of every page: the validation errors, the application's shared props, and
  /// the head.
  private Map<String, @Nullable Object> shared(Request request) throws Exception {
    Map<String, @Nullable Object> shared = new LinkedHashMap<>();
    PropSupplier errors = () -> validationErrors(request);
    shared.put("errors", Inertia.always(errors));
    SharedProps sharing = share;
    if (sharing != null) {
      Map<String, ?> props = sharing.share(request);
      InertiaPage.guardHead("shared", props);
      shared.putAll(props);
    }
    // The head resolves when the page renders, after the handler merged its own. A partial
    // reload leaves it out, and the client keeps the last.
    PropSupplier head = Head::tags;
    shared.put(InertiaPage.HEAD_PROP, head);
    return shared;
  }

  private @Nullable InertiaSsr ssr() {
    if (!ssrRead) {
      ssr = InertiaSsr.from(Current.app().config());
      ssrRead = true;
    }
    return ssr;
  }

  /// The errors the previous request flashed, as Inertia's form helpers read them: each
  /// field's first message, or all of them with `allErrors`, under the error bag the visit
  /// names when it names one.
  private Map<String, Object> validationErrors(Request request) {
    Map<String, Object> errors = new LinkedHashMap<>();
    if (!request.hasSession()) {
      return errors;
    }
    ValidationErrors flashed = request.session().errors();
    if (flashed.isEmpty()) {
      return errors;
    }
    Map<String, Object> fields = new LinkedHashMap<>();
    for (Map.Entry<String, List<String>> entry : flashed.asMap().entrySet()) {
      List<String> messages = entry.getValue();
      if (!messages.isEmpty()) {
        fields.put(entry.getKey(), allErrors ? messages : messages.get(0));
      }
    }
    String bag = request.header(InertiaHeaders.ERROR_BAG);
    if (bag != null && !bag.isEmpty()) {
      errors.put(bag, fields);
      return errors;
    }
    return fields;
  }

  /// Sends the client to load the page in full, which picks up the new assets, without
  /// running the handler. The session keeps its flash data for that visit.
  private static Response versionChanged(Request request, String version) {
    if (request.hasSession()) {
      request.session().reflash();
    }
    return Response.status(409)
        .withHeader(InertiaHeaders.LOCATION, request.fullUrl())
        .withHeader(InertiaHeaders.VERSION, version);
  }

  /// Renders an error response as the error page component, when the application names one.
  private Response errorPage(Request request, Response response) {
    String component = errorPage;
    Throwable cause = Current.failure();
    int status = response.status();
    if (component == null || cause == null || status < 400 || request.wantsJson()) {
      return response;
    }
    if (status >= 500 && Current.app().debug()) {
      return response;
    }
    String reason = DefaultExceptionHandler.reason(status);
    String message = reason;
    if (status == 403 && cause instanceof HttpException http && http.getMessage() != null) {
      // A 403 may say why access was refused.
      message = http.getMessage();
    }
    try {
      Head.setTitle(reason);
      // One nested prop leaves shared props named status or message as they are.
      Map<String, Object> error = new LinkedHashMap<>(4);
      error.put("status", status);
      error.put("message", message);
      Response page = Inertia.render(component, Map.of("error", error)).withStatus(status);
      for (Header header : response.headers()) {
        String name = header.name();
        if (!name.equalsIgnoreCase("Content-Type") && !name.equalsIgnoreCase("Content-Length")) {
          page = page.withAddedHeader(name, header.value());
        }
      }
      return page;
    } catch (RuntimeException e) {
      LOG.atError()
          .setMessage("the Inertia error page failed to render, so the plain error stands")
          .addKeyValue("component", component)
          .addKeyValue("status", status)
          .setCause(e)
          .log();
      return response;
    }
  }

  /// Adapts a redirect for Inertia's client: one after a `PUT`, `PATCH` or `DELETE` visit
  /// follows with a `GET`, and one to a URL with a fragment goes back to the client, which
  /// visits it and keeps the fragment.
  private static Response visitRedirect(Request request, Response response) {
    Response adapted = response;
    Method method = request.method();
    if (adapted.status() == 302
        && (method == Method.PUT || method == Method.PATCH || method == Method.DELETE)) {
      adapted = adapted.withStatus(303);
    }
    String location = adapted.header("Location");
    if (!isRedirect(adapted.status())
        || location == null
        || location.indexOf('#') < 0
        || isPrefetch(request)) {
      return adapted;
    }
    Response redirect = Response.status(409).withHeader(InertiaHeaders.REDIRECT, location);
    for (Cookie cookie : adapted.cookies()) {
      redirect = redirect.withCookie(cookie);
    }
    return vary(redirect);
  }

  private static boolean isPrefetch(Request request) {
    return "prefetch".equalsIgnoreCase(request.header("Purpose"))
        || "prefetch".equalsIgnoreCase(request.header("Sec-Purpose"));
  }

  private static boolean isRedirect(int status) {
    return status >= 300 && status < 400;
  }

  /// Adds `Vary: X-Inertia`, so a cache keeps the page and its JSON apart.
  private static Response vary(Response response) {
    for (Header header : response.headers()) {
      if (header.name().equalsIgnoreCase("Vary")) {
        for (String name : header.value().split(",")) {
          if (name.strip().equalsIgnoreCase(InertiaHeaders.INERTIA)) {
            return response;
          }
        }
      }
    }
    return response.withAddedHeader("Vary", InertiaHeaders.INERTIA);
  }
}

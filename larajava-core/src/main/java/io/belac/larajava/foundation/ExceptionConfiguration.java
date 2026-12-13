package io.belac.larajava.foundation;

import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/// Configures exception reporting, ignoring, custom rendering, and custom HTML error views
/// (matching Laravel's `withExceptions(...)` in `bootstrap/app.php`).
public final class ExceptionConfiguration {

  private final List<Class<? extends Throwable>> ignored = new ArrayList<>();
  private final List<ExceptionReporter> reporters = new ArrayList<>();
  private final List<ExceptionRenderer> renderers = new ArrayList<>();
  private final Map<Integer, String> errorViews = new LinkedHashMap<>();

  public ExceptionConfiguration() {}

  /// Marks exception types as non-reportable (neither logged nor passed to custom reporters).
  @SafeVarargs
  public final ExceptionConfiguration dontReport(Class<? extends Throwable>... types) {
    for (Class<? extends Throwable> t : types) {
      ignored.add(t);
    }
    return this;
  }

  /// Registers a custom reporter invoked for matching reportable exceptions.
  @SuppressWarnings("unchecked")
  public <E extends Throwable> ExceptionConfiguration reportable(
      Class<E> type, Consumer<E> reporter) {
    reporters.add(new ExceptionReporter(type, t -> reporter.accept((E) t)));
    return this;
  }

  /// Registers a custom reporter invoked for any reportable exception.
  public ExceptionConfiguration reportable(Consumer<Throwable> reporter) {
    reporters.add(new ExceptionReporter(Throwable.class, reporter));
    return this;
  }

  /// Registers a custom renderer for matching exceptions. Returning `null` falls through to the
  /// next renderer or the default handler.
  @SuppressWarnings("unchecked")
  public <E extends Throwable> ExceptionConfiguration renderable(
      Class<E> type, BiFunction<Request, E, @Nullable Response> renderer) {
    renderers.add(new ExceptionRenderer(type, (req, t) -> renderer.apply(req, (E) t)));
    return this;
  }

  /// Renders a named view (via `Views.of`) for HTML responses with HTTP status `status` (for
  /// example `errorView(404, "errors.404")`).
  public ExceptionConfiguration errorView(int status, String viewName) {
    errorViews.put(status, viewName);
    return this;
  }

  boolean isIgnored(Throwable error) {
    for (Class<? extends Throwable> t : ignored) {
      if (t.isInstance(error)) {
        return true;
      }
    }
    return false;
  }

  void report(Throwable error) {
    for (ExceptionReporter r : reporters) {
      if (r.type.isInstance(error)) {
        r.callback.accept(error);
      }
    }
  }

  @Nullable Response renderCustom(Request request, Throwable error) {
    for (ExceptionRenderer r : renderers) {
      if (r.type.isInstance(error)) {
        Response out = r.renderer.apply(request, error);
        if (out != null) {
          return out;
        }
      }
    }
    return null;
  }

  @Nullable String errorViewFor(int status) {
    return errorViews.get(status);
  }
}

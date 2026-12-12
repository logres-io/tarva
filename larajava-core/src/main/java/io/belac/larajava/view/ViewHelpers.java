package io.belac.larajava.view;

import io.belac.larajava.auth.Ability;
import io.belac.larajava.auth.Auth;
import io.belac.larajava.auth.Authenticatable;
import io.belac.larajava.foundation.Current;
import io.belac.larajava.head.Head;
import io.belac.larajava.json.Json;
import io.belac.larajava.routing.Urls;
import io.belac.larajava.session.Session;
import io.belac.larajava.validation.ValidationErrors;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Laravel's template helpers bound to the active render (`csrfField`, `methodField`, `old`,
/// `selected`, `checked`, `error`, `errors`, `route`, `url`, `head`, `auth`, `guest`, `user`,
/// `can`, `cannot`, `session`, `shared`, `json`).
public final class ViewHelpers {

  private static final Set<String> PASSWORD_FIELDS =
      Set.of("password", "password_confirmation", "current_password");

  private final @Nullable ValidationErrors inlineErrors;
  private final Map<String, @Nullable Object> sharedData;

  ViewHelpers(@Nullable ValidationErrors inlineErrors, Map<String, @Nullable Object> sharedData) {
    this.inlineErrors = inlineErrors;
    this.sharedData = sharedData;
  }

  /// Renders `<input type="hidden" name="_token" value="...">`, or empty on stateless routes.
  public Html csrfField() {
    String token = csrfToken();
    if (token.isEmpty()) {
      return Html.EMPTY;
    }
    return Html.raw(
        "<input type=\"hidden\" name=\"_token\" value=\"" + Html.escape(token) + "\">");
  }

  /// The current session's CSRF token, or `""` when no session is active.
  public String csrfToken() {
    return Session.isBound() ? Session.current().token() : "";
  }

  /// Renders `<input type="hidden" name="_method" value="PUT">`.
  public Html methodField(String method) {
    return Html.raw(
        "<input type=\"hidden\" name=\"_method\" value=\""
            + Html.escape(method.toUpperCase(Locale.ROOT)) + "\">");
  }

  /// Flashed old input for `field`, or `""`. Password fields are never returned.
  public String old(String field) {
    return old(field, null);
  }

  /// Flashed old input for `field`, falling back to `fallback` (or `""` if null).
  public String old(String field, @Nullable Object fallback) {
    if (isPasswordField(field)) {
      return "";
    }
    if (Session.isBound()) {
      Session session = Session.current();
      if (session.has("_old_input")) {
        Object flashed = session.get("_old_input." + field);
        return flashed == null ? "" : String.valueOf(flashed);
      }
    }
    return fallback == null ? "" : String.valueOf(fallback);
  }

  /// Whether `option` matches the flashed old input (or `current` fallback) for a `<select>`.
  public boolean selected(String field, Object option, @Nullable Object current) {
    return matchesFieldValue(field, option, current);
  }

  /// Whether `option` matches the flashed old input (or `current` fallback) for a checkbox/radio.
  public boolean checked(String field, Object option, @Nullable Object current) {
    return matchesFieldValue(field, option, current);
  }

  /// First validation error message for `field`, or `null`.
  public @Nullable String error(String field) {
    List<String> msgs = errors().get(field);
    return msgs == null || msgs.isEmpty() ? null : msgs.getFirst();
  }

  /// Whether `field` has any validation error.
  public boolean hasError(String field) {
    return error(field) != null;
  }

  /// Every validation error by field, from inline `withErrors(...)` or flashed session `_errors`.
  @SuppressWarnings("unchecked")
  public Map<String, List<String>> errors() {
    if (inlineErrors != null) {
      return inlineErrors.asMap();
    }
    if (!Session.isBound()) {
      return Map.of();
    }
    Object raw = Session.current().get("_errors");
    if (!(raw instanceof Map<?, ?> map)) {
      return Map.of();
    }
    Map<String, List<String>> out = new LinkedHashMap<>(map.size());
    for (Map.Entry<?, ?> e : map.entrySet()) {
      if (e.getKey() instanceof String k && e.getValue() instanceof List<?> list) {
        List<String> strings = new java.util.ArrayList<>(list.size());
        for (Object item : list) {
          if (item != null) {
            strings.add(String.valueOf(item));
          }
        }
        out.put(k, Collections.unmodifiableList(strings));
      }
    }
    return Collections.unmodifiableMap(out);
  }

  /// Builds a full URL for a named route (using `Urls.route`).
  public String route(String name, Object... pairs) {
    return Urls.route(name, pairs);
  }

  /// Builds a full URL for a relative path (using `Urls.to`).
  public String url(String path) {
    return Urls.to(path);
  }

  /// Renders `<head>` metadata for the active request.
  public Html head() {
    return Head.render();
  }

  /// Renders `<head>` metadata with an explicit page title override.
  public Html head(String title) {
    return Head.render(title);
  }

  public boolean auth() {
    return Auth.check();
  }

  public boolean guest() {
    return Auth.guest();
  }

  public <U extends Authenticatable> @Nullable U user(Class<U> type) {
    return Auth.user(type);
  }

  public <U extends Authenticatable> boolean can(Class<U> userType, Ability<U> ability) {
    return Auth.can(userType, ability);
  }

  public <U extends Authenticatable> boolean cannot(Class<U> userType, Ability<U> ability) {
    return Auth.cannot(userType, ability);
  }

  /// Reads a value from the active session, or `null` when absent or stateless.
  public @Nullable Object session(String key) {
    return Session.isBound() ? Session.current().get(key) : null;
  }

  /// Reads a value shared globally or per-request with views, or `null`.
  public @Nullable Object shared(String key) {
    return sharedData.get(key);
  }

  /// Serializes `value` as JSON (for HTML attributes such as Alpine `x-data`).
  public String json(Object value) {
    return Json.string(value);
  }

  /// The application name from config.
  public String appName() {
    return Current.hasApp() ? Current.app().name() : "Larajava";
  }

  private boolean matchesFieldValue(String field, Object option, @Nullable Object current) {
    Object source = current;
    if (!isPasswordField(field) && Session.isBound() && Session.current().has("_old_input")) {
      source = Session.current().get("_old_input." + field);
    }
    if (source == null) {
      return false;
    }
    String target = String.valueOf(option);
    if (source instanceof Collection<?> col) {
      for (Object item : col) {
        if (item != null && String.valueOf(item).equals(target)) {
          return true;
        }
      }
      return false;
    }
    if (source instanceof Boolean b) {
      return b && ("1".equals(target) || "true".equalsIgnoreCase(target) || "on".equalsIgnoreCase(target));
    }
    return String.valueOf(source).equals(target);
  }

  private static boolean isPasswordField(String field) {
    if (PASSWORD_FIELDS.contains(field)) {
      return true;
    }
    int dot = field.lastIndexOf('.');
    return dot >= 0 && PASSWORD_FIELDS.contains(field.substring(dot + 1));
  }
}

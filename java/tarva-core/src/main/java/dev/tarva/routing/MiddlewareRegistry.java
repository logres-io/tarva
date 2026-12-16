package dev.tarva.routing;

import dev.tarva.cookie.EncryptCookies;
import dev.tarva.http.Middleware;
import dev.tarva.http.PreventRequestForgery;
import dev.tarva.session.StartSession;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// Where middleware is declared, like the middleware callback in Laravel's `bootstrap/app.php`.
///
/// - **Global** middleware runs on every request, matched or not, in the order added.
/// - An **alias** names one middleware for routes to ask for: `.middleware("auth")`.
/// - A **group** names a list of aliases or other groups: `group("api", "throttle", "auth")`.
///
/// Names are resolved once, when routes compile, so an unknown name fails at startup, and each
/// route's chain is built once rather than per request.
public final class MiddlewareRegistry {

  private final List<Middleware> global = new ArrayList<>();
  private final Map<String, Middleware> aliases = new LinkedHashMap<>();
  private final Map<String, java.util.function.Function<String, Middleware>> parameterized =
      new LinkedHashMap<>();
  private final Map<String, List<String>> groups = new LinkedHashMap<>();

  /// Adds global middleware that runs after the ones already added.
  public MiddlewareRegistry append(Middleware middleware) {
    global.add(middleware);
    return this;
  }

  /// Adds global middleware that runs before the ones already added.
  public MiddlewareRegistry prepend(Middleware middleware) {
    global.addFirst(middleware);
    return this;
  }

  public MiddlewareRegistry alias(String name, Middleware middleware) {
    checkFree(name);
    aliases.put(name, middleware);
    return this;
  }

  /// Registers a parameterized middleware alias such as `role` (used on routes as `"role:admin"`
  /// or `"throttle:60,1"`). The factory runs once at route-compile time with the argument string.
  public MiddlewareRegistry parameterized(
      String name, java.util.function.Function<String, Middleware> factory) {
    checkFree(name);
    parameterized.put(name, factory);
    return this;
  }

  public MiddlewareRegistry group(String name, String... members) {
    checkFree(name);
    groups.put(name, List.of(members));
    return this;
  }

  /// Adds members to the end of an existing group: `appendToGroup("web", "inertia")`.
  public MiddlewareRegistry appendToGroup(String name, String... members) {
    List<String> existing = groups.get(name);
    if (existing == null) {
      throw new IllegalArgumentException("middleware group '" + name + "' is not registered");
    }
    List<String> all = new ArrayList<>(existing);
    all.addAll(List.of(members));
    groups.put(name, List.copyOf(all));
    return this;
  }

  /// Registers Laravel's default `web` middleware group: `EncryptCookies`, `StartSession` and
  /// `PreventRequestForgery` (aliased as `encrypt_cookies`, `start_session`, and `csrf`).
  public MiddlewareRegistry webDefaults() {
    alias("encrypt_cookies", EncryptCookies.defaults());
    alias("start_session", StartSession.INSTANCE);
    alias("csrf", PreventRequestForgery.defaults());
    group("web", "encrypt_cookies", "start_session", "csrf");
    return this;
  }

  /// Replaces an existing middleware alias with a customized instance (such as `EncryptCookies`
  /// with exclusions or `PreventRequestForgery` with `except(...)`).
  public MiddlewareRegistry replace(String alias, Middleware replacement) {
    if (!aliases.containsKey(alias)) {
      throw new IllegalArgumentException("middleware alias '" + alias + "' is not registered");
    }
    aliases.put(alias, replacement);
    return this;
  }

  /// Replaces every registered middleware of `type` (global or aliased) with `replacement`.
  public MiddlewareRegistry replace(Class<? extends Middleware> type, Middleware replacement) {
    boolean found = false;
    for (int i = 0; i < global.size(); i++) {
      if (type.isInstance(global.get(i))) {
        global.set(i, replacement);
        found = true;
      }
    }
    for (Map.Entry<String, Middleware> entry : aliases.entrySet()) {
      if (type.isInstance(entry.getValue())) {
        entry.setValue(replacement);
        found = true;
      }
    }
    if (!found) {
      throw new IllegalArgumentException(
          "no registered middleware of type " + type.getSimpleName() + " to replace");
    }
    return this;
  }

  public List<Middleware> global() {
    return List.copyOf(global);
  }

  private void checkFree(String name) {
    if (aliases.containsKey(name) || groups.containsKey(name) || parameterized.containsKey(name)) {
      throw new IllegalArgumentException("middleware name '" + name + "' is already taken");
    }
  }

  /// The middleware a route runs, in order, with every name expanded and exclusions removed.
  List<Middleware> resolve(
      List<MiddlewareEntry> entries,
      Set<String> excludedNames,
      Set<Class<? extends Middleware>> excludedTypes,
      String routeLabel) {
    List<ResolvedMiddleware> resolved =
        resolveWithNames(entries, excludedNames, excludedTypes, routeLabel);
    List<Middleware> out = new ArrayList<>(resolved.size());
    for (ResolvedMiddleware rm : resolved) {
      out.add(rm.middleware());
    }
    return out;
  }

  /// Resolves a route's middleware chain while recording the alias/group names through which each
  /// middleware was expanded (used by runtime test bypasses like `TestClient.withoutMiddleware`).
  List<ResolvedMiddleware> resolveWithNames(
      List<MiddlewareEntry> entries,
      Set<String> excludedNames,
      Set<Class<? extends Middleware>> excludedTypes,
      String routeLabel) {
    List<ResolvedMiddleware> out = new ArrayList<>(entries.size());
    for (MiddlewareEntry e : entries) {
      if (e.instance() != null) {
        if (!isExcludedType(e.instance(), excludedTypes)) {
          out.add(new ResolvedMiddleware(e.instance(), Set.of()));
        }
      } else if (e.name() != null) {
        expand(e.name(), routeLabel, excludedNames, excludedTypes, out, new ArrayDeque<>());
      }
    }
    return out;
  }

  private void expand(
      String name,
      String routeLabel,
      Set<String> excludedNames,
      Set<Class<? extends Middleware>> excludedTypes,
      List<ResolvedMiddleware> out,
      Deque<String> path) {
    if (excludedNames.contains(name)) {
      return;
    }
    int colon = name.indexOf(':');
    if (colon > 0) {
      String base = name.substring(0, colon);
      if (excludedNames.contains(base)) {
        return;
      }
      java.util.function.Function<String, Middleware> factory = parameterized.get(base);
      if (factory != null) {
        Middleware built = factory.apply(name.substring(colon + 1));
        if (!isExcludedType(built, excludedTypes)) {
          Set<String> names = new LinkedHashSet<>(path);
          names.add(name);
          names.add(base);
          out.add(new ResolvedMiddleware(built, names));
        }
        return;
      }
    }
    Middleware m = aliases.get(name);
    if (m != null) {
      if (!isExcludedType(m, excludedTypes)) {
        Set<String> names = new LinkedHashSet<>(path);
        names.add(name);
        out.add(new ResolvedMiddleware(m, names));
      }
      return;
    }
    List<String> members = groups.get(name);
    if (members == null) {
      throw new IllegalStateException(
          "route " + routeLabel + " uses middleware '" + name + "', which is not registered");
    }
    if (path.contains(name)) {
      throw new IllegalStateException("middleware group '" + name + "' contains itself");
    }
    path.push(name);
    for (String member : members) {
      expand(member, routeLabel, excludedNames, excludedTypes, out, path);
    }
    path.pop();
  }

  private static boolean isExcludedType(
      Middleware middleware, Set<Class<? extends Middleware>> excludedTypes) {
    for (Class<? extends Middleware> type : excludedTypes) {
      if (type.isInstance(middleware)) {
        return true;
      }
    }
    return false;
  }
}

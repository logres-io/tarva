package dev.tarva.routing;

import dev.tarva.ValueBased;
import dev.tarva.cookie.EncryptCookies;
import dev.tarva.http.Middleware;
import dev.tarva.http.PreventRequestForgery;
import dev.tarva.session.StartSession;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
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
  private final List<PriorityEntry> priorityList = new ArrayList<>();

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

  /// Removes every global middleware whose runtime type is an instance of `type`.
  public MiddlewareRegistry remove(Class<? extends Middleware> type) {
    global.removeIf(type::isInstance);
    return this;
  }

  /// Removes a global middleware instance from the global middleware stack.
  public MiddlewareRegistry remove(Middleware middleware) {
    global.removeIf(m -> m == middleware || m.equals(middleware));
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
    List<String> existing = requireGroup(name);
    List<String> all = new ArrayList<>(existing.size() + members.length);
    all.addAll(existing);
    all.addAll(List.of(members));
    groups.put(name, List.copyOf(all));
    return this;
  }

  /// Adds members to the start of an existing group: `prependToGroup("web", "early")`.
  public MiddlewareRegistry prependToGroup(String name, String... members) {
    List<String> existing = requireGroup(name);
    List<String> all = new ArrayList<>(members.length + existing.size());
    all.addAll(List.of(members));
    all.addAll(existing);
    groups.put(name, List.copyOf(all));
    return this;
  }

  /// Removes one or more members from an existing group: `removeFromGroup("web", "csrf")`.
  public MiddlewareRegistry removeFromGroup(String name, String... members) {
    List<String> existing = requireGroup(name);
    Set<String> toRemove = new HashSet<>(Arrays.asList(members));
    List<String> remaining = new ArrayList<>(existing.size());
    for (String member : existing) {
      if (!toRemove.contains(member)) {
        remaining.add(member);
      }
    }
    groups.put(name, List.copyOf(remaining));
    return this;
  }

  /// Replaces every occurrence of `target` with `replacement` inside an existing group while
  /// keeping its position in the group.
  public MiddlewareRegistry replaceInGroup(String name, String target, String replacement) {
    List<String> existing = requireGroup(name);
    List<String> updated = new ArrayList<>(existing.size());
    boolean found = false;
    for (String member : existing) {
      if (member.equals(target)) {
        updated.add(replacement);
        found = true;
      } else {
        updated.add(member);
      }
    }
    if (!found) {
      throw new IllegalArgumentException(
          "middleware '" + target + "' is not in group '" + name + "'");
    }
    groups.put(name, List.copyOf(updated));
    return this;
  }

  private List<String> requireGroup(String name) {
    List<String> existing = groups.get(name);
    if (existing == null) {
      throw new IllegalArgumentException("middleware group '" + name + "' is not registered");
    }
    return existing;
  }

  /// Sets the middleware execution priority order by middleware class (highest priority first).
  /// When resolving a route's middleware chain, prioritized middleware are stably sorted to run
  /// in this order while preserving the relative order of non-prioritized middleware.
  @SafeVarargs
  public final MiddlewareRegistry priority(Class<? extends Middleware>... types) {
    priorityList.clear();
    for (Class<? extends Middleware> type : types) {
      PriorityEntry entry = new PriorityEntry.ByClass(type);
      if (!priorityList.contains(entry)) {
        priorityList.add(entry);
      }
    }
    return this;
  }

  /// Sets the middleware execution priority order by alias name (highest priority first).
  /// When resolving a route's middleware chain, prioritized middleware are stably sorted to run
  /// in this order while preserving the relative order of non-prioritized middleware.
  public MiddlewareRegistry priority(String... aliases) {
    priorityList.clear();
    for (String alias : aliases) {
      PriorityEntry entry = new PriorityEntry.ByName(alias);
      if (!priorityList.contains(entry)) {
        priorityList.add(entry);
      }
    }
    return this;
  }

  /// Prepends one or more middleware classes to the start of the priority list (highest priority).
  @SafeVarargs
  public final MiddlewareRegistry prependToPriorityList(Class<? extends Middleware>... types) {
    List<PriorityEntry> incoming = new ArrayList<>(types.length);
    for (Class<? extends Middleware> type : types) {
      PriorityEntry entry = new PriorityEntry.ByClass(type);
      if (!incoming.contains(entry)) {
        incoming.add(entry);
      }
    }
    priorityList.removeAll(incoming);
    priorityList.addAll(0, incoming);
    return this;
  }

  /// Prepends one or more middleware alias names to the start of the priority list (highest
  /// priority).
  public MiddlewareRegistry prependToPriorityList(String... aliases) {
    List<PriorityEntry> incoming = new ArrayList<>(aliases.length);
    for (String alias : aliases) {
      PriorityEntry entry = new PriorityEntry.ByName(alias);
      if (!incoming.contains(entry)) {
        incoming.add(entry);
      }
    }
    priorityList.removeAll(incoming);
    priorityList.addAll(0, incoming);
    return this;
  }

  /// Appends one or more middleware classes to the end of the priority list.
  @SafeVarargs
  public final MiddlewareRegistry appendToPriorityList(Class<? extends Middleware>... types) {
    List<PriorityEntry> incoming = new ArrayList<>(types.length);
    for (Class<? extends Middleware> type : types) {
      PriorityEntry entry = new PriorityEntry.ByClass(type);
      if (!incoming.contains(entry)) {
        incoming.add(entry);
      }
    }
    priorityList.removeAll(incoming);
    priorityList.addAll(incoming);
    return this;
  }

  /// Appends one or more middleware alias names to the end of the priority list.
  public MiddlewareRegistry appendToPriorityList(String... aliases) {
    List<PriorityEntry> incoming = new ArrayList<>(aliases.length);
    for (String alias : aliases) {
      PriorityEntry entry = new PriorityEntry.ByName(alias);
      if (!incoming.contains(entry)) {
        incoming.add(entry);
      }
    }
    priorityList.removeAll(incoming);
    priorityList.addAll(incoming);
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
    return sortByPriority(out);
  }

  /// Sorts resolved route middleware according to `priorityList` using Laravel's `SortedMiddleware`
  /// semantics: whenever a prioritized middleware appears after a lower-priority middleware, it is
  /// moved immediately before that earlier lower-priority middleware until all prioritized items
  /// are in priority order, preserving relative order of non-prioritized and equal-priority items.
  private List<ResolvedMiddleware> sortByPriority(List<ResolvedMiddleware> list) {
    if (priorityList.isEmpty() || list.size() <= 1) {
      return list;
    }
    List<ResolvedMiddleware> sorted = new ArrayList<>(list);
    while (true) {
      int lastIndex = -1;
      int lastPriority = -1;
      boolean moved = false;
      for (int i = 0; i < sorted.size(); i++) {
        int priority = priorityIndex(sorted.get(i));
        if (priority < 0) {
          continue;
        }
        if (lastPriority >= 0 && priority < lastPriority) {
          ResolvedMiddleware item = sorted.remove(i);
          sorted.add(lastIndex, item);
          moved = true;
          break;
        }
        lastIndex = i;
        lastPriority = priority;
      }
      if (!moved) {
        return sorted;
      }
    }
  }

  private int priorityIndex(ResolvedMiddleware resolved) {
    for (int i = 0; i < priorityList.size(); i++) {
      if (priorityList.get(i).matches(resolved, aliases)) {
        return i;
      }
    }
    return -1;
  }

  private sealed interface PriorityEntry {
    boolean matches(ResolvedMiddleware resolved, Map<String, Middleware> aliases);

    @ValueBased
    record ByClass(Class<? extends Middleware> type) implements PriorityEntry {
      @Override
      public boolean matches(ResolvedMiddleware resolved, Map<String, Middleware> aliases) {
        return type.isInstance(resolved.middleware());
      }
    }

    @ValueBased
    record ByName(String name) implements PriorityEntry {
      @Override
      public boolean matches(ResolvedMiddleware resolved, Map<String, Middleware> aliases) {
        return resolved.names().contains(name) || aliases.get(name) == resolved.middleware();
      }
    }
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

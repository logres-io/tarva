package io.belac.larajava.routing;

import io.belac.larajava.http.Handler;
import io.belac.larajava.http.Method;
import io.belac.larajava.http.Middleware;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Fluent builder for RESTful `resource`, `apiResource`, `singleton`, and `apiSingleton` routes,
/// supporting dot-nested resources (`photos.comments`), `only`, `except`, custom parameter names,
/// route names, and middleware.
public final class ResourceBuilder {

  private final String resourceName;
  private final boolean singleton;
  private final EnumSet<ResourceAction> allowed;
  private final Map<ResourceAction, Handler> handlers = new EnumMap<>(ResourceAction.class);
  private final Map<String, String> customParams = new LinkedHashMap<>();
  private final Map<ResourceAction, String> customNames = new EnumMap<>(ResourceAction.class);
  private final List<String> middlewareNames = new ArrayList<>();
  private final List<Middleware> middlewareInstances = new ArrayList<>();

  ResourceBuilder(String resourceName, boolean singleton, boolean apiOnly) {
    if (resourceName.isBlank()) {
      throw new IllegalArgumentException("resource name must not be blank");
    }
    this.resourceName = resourceName.strip();
    this.singleton = singleton;
    if (singleton) {
      this.allowed = apiOnly
          ? EnumSet.of(ResourceAction.SHOW, ResourceAction.UPDATE)
          : EnumSet.of(ResourceAction.SHOW, ResourceAction.EDIT, ResourceAction.UPDATE);
    } else {
      this.allowed = apiOnly
          ? EnumSet.of(
              ResourceAction.INDEX,
              ResourceAction.STORE,
              ResourceAction.SHOW,
              ResourceAction.UPDATE,
              ResourceAction.DESTROY)
          : EnumSet.allOf(ResourceAction.class);
    }
  }

  public ResourceBuilder index(Handler handler) {
    handlers.put(ResourceAction.INDEX, handler);
    return this;
  }

  public ResourceBuilder create(Handler handler) {
    handlers.put(ResourceAction.CREATE, handler);
    return this;
  }

  public ResourceBuilder store(Handler handler) {
    handlers.put(ResourceAction.STORE, handler);
    return this;
  }

  public ResourceBuilder show(Handler handler) {
    handlers.put(ResourceAction.SHOW, handler);
    return this;
  }

  public ResourceBuilder edit(Handler handler) {
    handlers.put(ResourceAction.EDIT, handler);
    return this;
  }

  public ResourceBuilder update(Handler handler) {
    handlers.put(ResourceAction.UPDATE, handler);
    return this;
  }

  public ResourceBuilder destroy(Handler handler) {
    handlers.put(ResourceAction.DESTROY, handler);
    return this;
  }

  /// Enables `create` and `store` on a singleton resource.
  public ResourceBuilder creatable() {
    allowed.add(ResourceAction.CREATE);
    allowed.add(ResourceAction.STORE);
    return this;
  }

  /// Enables `destroy` on a singleton resource.
  public ResourceBuilder destroyable() {
    allowed.add(ResourceAction.DESTROY);
    return this;
  }

  public ResourceBuilder only(ResourceAction... actions) {
    allowed.clear();
    for (ResourceAction a : actions) {
      allowed.add(a);
    }
    return this;
  }

  public ResourceBuilder except(ResourceAction... actions) {
    for (ResourceAction a : actions) {
      allowed.remove(a);
    }
    return this;
  }

  /// Overrides the route parameter name for a segment (e.g. `parameter("users", "admin_user")`).
  public ResourceBuilder parameter(String segment, String paramName) {
    customParams.put(segment, paramName);
    return this;
  }

  /// Overrides the route name for an action.
  public ResourceBuilder name(ResourceAction action, String routeName) {
    customNames.put(action, routeName);
    return this;
  }

  public ResourceBuilder middleware(String... names) {
    for (String n : names) {
      middlewareNames.add(n);
    }
    return this;
  }

  public ResourceBuilder middleware(Middleware... instances) {
    for (Middleware m : instances) {
      middlewareInstances.add(m);
    }
    return this;
  }

  void register(Router router) {
    String[] segments = resourceName.split("\\.");
    StringBuilder base = new StringBuilder();
    for (int i = 0; i < segments.length - 1; i++) {
      String seg = segments[i].strip();
      base.append('/').append(seg).append("/{").append(paramFor(seg)).append('}');
    }
    String leaf = segments[segments.length - 1].strip();
    String collectionUri = base + "/" + leaf;
    String memberUri = singleton ? collectionUri : collectionUri + "/{" + paramFor(leaf) + "}";

    registerAction(router, ResourceAction.INDEX, Set.of(Method.GET), collectionUri);
    registerAction(router, ResourceAction.CREATE, Set.of(Method.GET), collectionUri + "/create");
    registerAction(router, ResourceAction.STORE, Set.of(Method.POST), collectionUri);
    registerAction(router, ResourceAction.SHOW, Set.of(Method.GET), memberUri);
    registerAction(router, ResourceAction.EDIT, Set.of(Method.GET), memberUri + "/edit");
    registerAction(router, ResourceAction.UPDATE, Set.of(Method.PUT, Method.PATCH), memberUri);
    registerAction(router, ResourceAction.DESTROY, Set.of(Method.DELETE), memberUri);
  }

  private void registerAction(
      Router router, ResourceAction action, Set<Method> methods, String uri) {
    if (!allowed.contains(action)) {
      return;
    }
    Handler handler = handlers.get(action);
    if (handler == null) {
      return;
    }
    String routeName = customNames.getOrDefault(
        action, resourceName + "." + action.name().toLowerCase(Locale.ROOT));
    RouteBuilder rb = router.match(methods, uri, handler).name(routeName);
    if (!middlewareNames.isEmpty()) {
      rb.middleware(middlewareNames.toArray(new String[0]));
    }
    if (!middlewareInstances.isEmpty()) {
      rb.middleware(middlewareInstances.toArray(new Middleware[0]));
    }
  }

  private String paramFor(String segment) {
    String custom = customParams.get(segment);
    if (custom != null) {
      return custom;
    }
    return singularize(segment.replace('-', '_'));
  }

  private static String singularize(String word) {
    if (word.endsWith("ies") && word.length() > 3) {
      return word.substring(0, word.length() - 3) + "y";
    }
    if (word.endsWith("ses") || word.endsWith("xes") || word.endsWith("zes")
        || word.endsWith("ches") || word.endsWith("shes")) {
      return word.substring(0, word.length() - 2);
    }
    if (word.endsWith("s") && !word.endsWith("ss") && word.length() > 1) {
      return word.substring(0, word.length() - 1);
    }
    return word;
  }
}

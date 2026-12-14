package dev.seroni.inertia;

import dev.seroni.broadcast.Channel;
import dev.seroni.foundation.Current;
import dev.seroni.http.Request;
import dev.seroni.http.Response;
import dev.seroni.json.Json;
import dev.seroni.session.Session;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Renders Inertia pages and sets what the next page carries:
///
/// ```java
/// public static Response show(Request request) {
///   User user = Users.findOrFail(request.paramLong("user"));
///   return Inertia.render("Users/Show", "user", user);
/// }
/// ```
///
/// A full page visit gets the root view with the page inside it; a visit by Inertia's client
/// gets the page as JSON. The routes that render pages need [InertiaMiddleware], which new
/// applications add to the `web` group.
public final class Inertia {

  private Inertia() {}

  /// Renders a compile-time typed [InertiaPageRecord].
  public static Response render(InertiaPageRecord page) {
    return InertiaPage.render(page.component(), page.toProps());
  }

  /// The page for a component, such as `Users/Show` (`resources/js/pages/Users/Show.tsx`).
  public static Response render(String component) {
    return InertiaPage.render(component, Map.of());
  }

  /// The page for a component with its props. A value may be a [Prop], a [PropSupplier] (run
  /// only when the page sends the prop), or a map of nested props; a dotted key such as
  /// `auth.can` joins the shared prop `auth`.
  public static Response render(String component, Map<String, ?> props) {
    return InertiaPage.render(component, props);
  }

  /// The page for a component with props given as `name, value` pairs.
  public static Response render(String component, @Nullable Object... pairs) {
    if (pairs.length % 2 != 0) {
      throw new IllegalArgumentException(
          "Inertia.render takes name, value pairs: " + pairs.length + " arguments were given");
    }
    Map<String, @Nullable Object> props = new LinkedHashMap<>(pairs.length);
    for (int i = 0; i < pairs.length; i += 2) {
      if (!(pairs[i] instanceof String name)) {
        throw new IllegalArgumentException(
            "Inertia.render takes name, value pairs: argument " + i + " is not a name");
      }
      props.put(name, pairs[i + 1]);
    }
    return InertiaPage.render(component, props);
  }

  // ---- props ------------------------------------------------------------------------------

  /// A prop worked out only when the page sends it: left out of a partial reload that asks
  /// for other props. The same as putting a [PropSupplier] among the props.
  public static Prop lazy(PropSupplier supplier) {
    return new Prop(supplier, PropLoad.EAGER);
  }

  /// A prop sent on every visit, even a partial reload that asks for other props.
  public static Prop always(@Nullable Object value) {
    return new Prop(value, PropLoad.ALWAYS);
  }

  /// A prop sent on every visit, worked out by a supplier.
  public static Prop always(PropSupplier supplier) {
    return new Prop(supplier, PropLoad.ALWAYS);
  }

  /// A prop sent only when a partial reload asks for it by name.
  public static Prop optional(PropSupplier supplier) {
    return new Prop(supplier, PropLoad.OPTIONAL);
  }

  /// A prop left out of the first visit, which the client asks for once the page has rendered.
  public static Prop defer(PropSupplier supplier) {
    return new Prop(supplier, PropLoad.DEFERRED);
  }

  /// A deferred prop in a named group. The client fetches each group with one request, so
  /// slow props can load apart from fast ones.
  public static Prop defer(PropSupplier supplier, String group) {
    return new Prop(supplier, PropLoad.DEFERRED).group(group);
  }

  /// A prop whose reloaded items the client appends to the ones it has.
  public static Prop merge(@Nullable Object value) {
    return new Prop(value, PropLoad.EAGER).merge();
  }

  /// A prop whose reloaded value the client merges into the one it has at every depth.
  public static Prop deepMerge(@Nullable Object value) {
    return new Prop(value, PropLoad.EAGER).deepMerge();
  }

  /// A prop the client keeps across visits, so the server works it out once.
  public static Prop once(@Nullable Object value) {
    return new Prop(value, PropLoad.EAGER).once();
  }

  /// A prop the client keeps across visits, worked out by a supplier.
  public static Prop once(PropSupplier supplier) {
    return new Prop(supplier, PropLoad.EAGER).once();
  }

  /// An infinite-scroll prop (Inertia v3) backed by a [Scrollable] paginator (such as `Paginator`
  /// or `CursorPaginator`), emitting `scrollProps` metadata and append/prepend merge directives.
  public static Prop scroll(@Nullable Object value) {
    return new Prop(value, PropLoad.EAGER).scroll(null, "data");
  }

  /// An infinite-scroll prop with explicit [ScrollMetadata].
  public static Prop scroll(@Nullable Object value, ScrollMetadata metadata) {
    return new Prop(value, PropLoad.EAGER).scroll(metadata, metadata.wrapper());
  }

  /// An infinite-scroll prop computed lazily by a supplier returning a [Scrollable].
  public static Prop scroll(PropSupplier supplier) {
    return new Prop(supplier, PropLoad.EAGER).scroll(null, "data");
  }

  /// A live prop subscribed to `channel` and `event`, emitting `liveProps` metadata so the client
  /// triggers a targeted partial reload whenever the broadcast event arrives.
  public static Prop live(Channel channel, String event, PropSupplier supplier) {
    return new Prop(supplier, PropLoad.EAGER).live(channel.name(), event);
  }

  /// A live prop subscribed to `channelName` and `event`.
  public static Prop live(String channelName, String event, PropSupplier supplier) {
    return new Prop(supplier, PropLoad.EAGER).live(channelName, event);
  }

  // ---- this request's pages ---------------------------------------------------------------

  /// Shares a prop with the page this request renders, from middleware or a handler. A page's
  /// own prop of the same name replaces it; a dotted key such as `auth.can` joins `auth`.
  public static void share(String key, @Nullable Object value) {
    InertiaState state = state("share");
    if (InertiaPage.isHeadProp(key)) {
      throw new InertiaException(
          "Inertia.share: the shared prop \"" + key + "\" would replace the page's head, which"
              + " is sent as the prop \"head\": rename it");
    }
    state.shared.put(key, value);
  }

  /// Sets a value for the root view only, read there as `page.data().get("theme")`. It is not
  /// sent to the client, and a visit by Inertia's client, which renders no root view, drops it.
  public static void viewData(String key, @Nullable Object value) {
    state("viewData").viewData().put(key, value);
  }

  /// Encrypts this page's state in the browser's history.
  public static void encryptHistory() {
    encryptHistory(true);
  }

  /// Turns history encryption on or off for this page, whatever the middleware's setting.
  public static void encryptHistory(boolean enabled) {
    state("encryptHistory").encryptHistory = enabled;
  }

  /// Renders this page in the browser even when server-side rendering is on, for a page that
  /// needs browser globals to render.
  public static void withoutSsr() {
    state("withoutSsr").withoutSsr = true;
  }

  // ---- the next page ----------------------------------------------------------------------

  /// Puts a one-time value in the next rendered page's `flash`, not its props: a toast after
  /// saving a form. It survives redirects until a page renders it, and does not come back when
  /// the visitor goes back through history. Needs the session middleware.
  public static void flash(String key, @Nullable Object value) {
    Session session = Session.current();
    Map<String, @Nullable Object> flashed = new LinkedHashMap<>();
    if (session.get(InertiaPage.FLASH_KEY) instanceof Map<?, ?> existing) {
      for (Map.Entry<?, ?> entry : existing.entrySet()) {
        flashed.put(String.valueOf(entry.getKey()), entry.getValue());
      }
    }
    // The session keeps each value's JSON, so a number reaches the page exactly as written.
    flashed.put(key, Json.string(value));
    session.flash(InertiaPage.FLASH_KEY, flashed);
  }

  /// Tells the client to drop its encrypted history on the next rendered page, as after a
  /// sign-out. Survives redirects on the way. Needs the session middleware.
  public static void clearHistory() {
    Session.current().put(InertiaPage.CLEAR_HISTORY_KEY, true);
  }

  /// Tells the client to carry the URL's fragment, such as `#install`, over to the page a
  /// redirect leads to. Needs the session middleware.
  public static void preserveFragment() {
    Session.current().put(InertiaPage.PRESERVE_FRAGMENT_KEY, true);
  }

  /// Sends the browser to `url` with a full page visit, for a destination outside the
  /// application such as a payment provider: `409` with `X-Inertia-Location` for a visit by
  /// Inertia's client, a `302` otherwise.
  public static Response location(String url) {
    Request request = Current.request();
    if (request.header(InertiaHeaders.INERTIA) != null) {
      return Response.status(409).withHeader(InertiaHeaders.LOCATION, url);
    }
    return Response.redirect(url);
  }

  /// The state of the request's pages; fails, naming the caller, on a route without the
  /// middleware.
  static InertiaState state(String caller) {
    if (Current.attribute(InertiaState.ATTR) instanceof InertiaState state) {
      return state;
    }
    String where = Current.inRequest()
        ? Current.request().method() + " " + Current.request().path()
        : "this code runs outside a request and";
    throw new InertiaException(
        "Inertia." + caller + ": " + where
            + " has no Inertia: add InertiaMiddleware to the route's middleware");
  }
}

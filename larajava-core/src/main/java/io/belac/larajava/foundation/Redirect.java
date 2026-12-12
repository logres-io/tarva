package io.belac.larajava.foundation;

import io.belac.larajava.http.Response;
import io.belac.larajava.session.Session;

/// Redirects that know the app's routes.
public final class Redirect {

  private Redirect() {}

  /// `302` to a path or URL.
  public static Response to(String location) {
    return Response.redirect(location);
  }

  /// `302` to a named route: `Redirect.route("posts.show", "post", post.id())`.
  public static Response route(String name, Object... namesAndValues) {
    return Response.redirect(Current.urls().route(name, namesAndValues));
  }

  /// `302` back to the page the request came from (`Referer` on this host, then the session's
  /// previous URL), or `fallback` when neither is available. Never follows a `Referer` to another
  /// host.
  public static Response back(String fallback) {
    String referer = Current.request().header("Referer");
    String host = Current.request().header("Host");
    if (referer != null) {
      if (referer.startsWith("/") && !referer.startsWith("//")) {
        return Response.redirect(referer);
      }
      if (host != null
          && (referer.startsWith("http://" + host + "/")
              || referer.startsWith("https://" + host + "/"))) {
        return Response.redirect(referer);
      }
    }
    if (Session.isBound()) {
      String previous = Session.current().previousUrl();
      if (previous != null && previous.startsWith("/") && !previous.startsWith("//")) {
        return Response.redirect(previous);
      }
    }
    return Response.redirect(fallback);
  }

  /// [#back(String)] with `"/"` as the fallback.
  public static Response back() {
    return back("/");
  }
}

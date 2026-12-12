package io.belac.larajava.inertia;

import org.jspecify.annotations.Nullable;

/// Configures an [InertiaMiddleware]. Every option is optional.
public final class InertiaMiddlewareBuilder {

  private String rootView = "app";
  private String rootId = "app";
  private @Nullable SharedProps share;
  private @Nullable AssetVersion version;
  private @Nullable String errorPage;
  private boolean encryptHistory;
  private boolean allErrors;

  InertiaMiddlewareBuilder() {}

  /// The view rendered on a full page visit, given an [InertiaRoot] as `page`. Defaults to
  /// `app` (`resources/views/app.jte`).
  public InertiaMiddlewareBuilder rootView(String name) {
    this.rootView = name;
    return this;
  }

  /// The id of the element the client mounts on, matching the `id` option given to
  /// `createInertiaApp`. Defaults to `app`.
  public InertiaMiddlewareBuilder rootId(String id) {
    this.rootId = id;
    return this;
  }

  /// The props every page gets, such as the signed-in user. A page's own prop of the same
  /// name replaces a shared one, and a dotted key such as `auth.can` joins a shared `auth`.
  public InertiaMiddlewareBuilder share(SharedProps props) {
    this.share = props;
    return this;
  }

  /// The asset version. When a visit by the client sends another, it gets `409` and loads the
  /// page in full. Defaults to the Vite manifest's hash.
  public InertiaMiddlewareBuilder version(AssetVersion current) {
    this.version = current;
    return this;
  }

  /// A fixed asset version, such as a release's commit.
  public InertiaMiddlewareBuilder version(String fixed) {
    this.version = request -> fixed;
    return this;
  }

  /// The component that renders error responses, such as `Error`. It gets the prop `error`
  /// with `status` and `message`, beside the shared props. Requests that want JSON, and server
  /// errors in debug mode, keep the standard error response.
  public InertiaMiddlewareBuilder errorPage(String component) {
    this.errorPage = component;
    return this;
  }

  /// Encrypts every page's state in the browser's history.
  public InertiaMiddlewareBuilder encryptHistory(boolean enabled) {
    this.encryptHistory = enabled;
    return this;
  }

  /// Sends every validation message of a field as a list, not only the first.
  public InertiaMiddlewareBuilder allErrors(boolean enabled) {
    this.allErrors = enabled;
    return this;
  }

  public InertiaMiddleware build() {
    return new InertiaMiddleware(
        rootView, rootId, share, version, errorPage, encryptHistory, allErrors);
  }
}

package io.belac.larajava.views.jte;

import gg.jte.Content;
import io.belac.larajava.auth.Ability;
import io.belac.larajava.auth.Authenticatable;
import io.belac.larajava.view.Html;
import io.belac.larajava.view.ViewHelpers;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// JTE-ergonomic wrapper around [ViewHelpers]: markup helpers (`head`, `csrfField`, `methodField`,
/// `raw`) return JTE [Content] so `${lv.csrfField()}` and `${lv.head()}` render safely without
/// `$unsafe{...}`, while string helpers (`old`, `error`, `route`) remain automatically escaped.
public final class JteHelpers {

  private final ViewHelpers delegate;

  public JteHelpers(ViewHelpers delegate) {
    this.delegate = delegate;
  }

  public Content csrfField() {
    return JteHtmlContent.of(delegate.csrfField());
  }

  public String csrfToken() {
    return delegate.csrfToken();
  }

  public Content methodField(String method) {
    return JteHtmlContent.of(delegate.methodField(method));
  }

  public Content head() {
    return JteHtmlContent.of(delegate.head());
  }

  public Content head(String title) {
    return JteHtmlContent.of(delegate.head(title));
  }

  public Content raw(Html html) {
    return JteHtmlContent.of(html);
  }

  public String old(String field) {
    return delegate.old(field);
  }

  public String old(String field, @Nullable Object fallback) {
    return delegate.old(field, fallback);
  }

  public boolean selected(String field, Object option, @Nullable Object current) {
    return delegate.selected(field, option, current);
  }

  public boolean checked(String field, Object option, @Nullable Object current) {
    return delegate.checked(field, option, current);
  }

  public @Nullable String error(String field) {
    return delegate.error(field);
  }

  public boolean hasError(String field) {
    return delegate.hasError(field);
  }

  public Map<String, List<String>> errors() {
    return delegate.errors();
  }

  public String route(String name, Object... pairs) {
    return delegate.route(name, pairs);
  }

  public String url(String path) {
    return delegate.url(path);
  }

  /// The tags that load Vite entry points: `${lv.vite("resources/js/app.tsx")}`.
  public Content vite(String... entries) {
    return JteHtmlContent.of(delegate.vite(entries));
  }

  /// The React Fast Refresh script while Vite's development server runs.
  public Content viteReactRefresh() {
    return JteHtmlContent.of(delegate.viteReactRefresh());
  }

  /// The URL of an asset Vite processed.
  public String viteAsset(String path) {
    return delegate.viteAsset(path);
  }

  /// The request's Content Security Policy nonce, or an empty string.
  public String cspNonce() {
    return delegate.cspNonce();
  }

  public boolean auth() {
    return delegate.auth();
  }

  public boolean guest() {
    return delegate.guest();
  }

  public <U extends Authenticatable> @Nullable U user(Class<U> type) {
    return delegate.user(type);
  }

  public <U extends Authenticatable> boolean can(Class<U> userType, Ability<U> ability) {
    return delegate.can(userType, ability);
  }

  public <U extends Authenticatable> boolean cannot(Class<U> userType, Ability<U> ability) {
    return delegate.cannot(userType, ability);
  }

  public @Nullable Object session(String key) {
    return delegate.session(key);
  }

  public @Nullable Object shared(String key) {
    return delegate.shared(key);
  }

  public String json(Object value) {
    return delegate.json(value);
  }

  public String appName() {
    return delegate.appName();
  }
}

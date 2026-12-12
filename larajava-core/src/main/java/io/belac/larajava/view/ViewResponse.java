package io.belac.larajava.view;

import io.belac.larajava.http.Header;
import io.belac.larajava.http.Response;
import io.belac.larajava.http.ViewBody;
import io.belac.larajava.validation.ValidationErrors;
import io.belac.larajava.validation.ValidationException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Fluent builder for an HTML view response (supporting fragments, inline errors, custom status,
/// and extra headers), matching Laravel Go's `web.View(...).Fragment(...).WithErrors(...)` and
/// Rust's `view(...).fragment_if(...)`.
public final class ViewResponse {

  private final String name;
  private final Map<String, @Nullable Object> data;
  private @Nullable String fragment;
  private @Nullable ValidationErrors inlineErrors;
  private int status = 200;
  private final List<Header> extraHeaders = new ArrayList<>(0);

  ViewResponse(String name, Map<String, @Nullable Object> data) {
    this.name = name;
    this.data = new LinkedHashMap<>(data);
  }

  public ViewResponse with(String key, @Nullable Object value) {
    data.put(key, value);
    return this;
  }

  /// Adds trusted raw HTML markup under `key` (matching Laravel Rust's `with_html`).
  public ViewResponse withHtml(String key, Html html) {
    data.put(key, html);
    return this;
  }

  /// Renders only the named fragment/partial of this view (for HTMX or partial updates).
  public ViewResponse fragment(String block) {
    this.fragment = block;
    return this;
  }

  /// Renders only `block` when `condition` is true (matching Laravel Rust's `fragment_if`).
  public ViewResponse fragmentIf(boolean condition, String block) {
    if (condition) {
      this.fragment = block;
    }
    return this;
  }

  /// Supplies inline validation errors without flashing to the session (for HTMX 422 swaps).
  public ViewResponse withErrors(ValidationErrors errors) {
    this.inlineErrors = errors;
    return this;
  }

  /// Supplies inline validation errors from a caught [ValidationException].
  public ViewResponse withErrors(ValidationException exception) {
    this.inlineErrors = exception.errors();
    return this;
  }

  public ViewResponse withStatus(int status) {
    this.status = status;
    return this;
  }

  public ViewResponse withHeader(String name, String value) {
    this.extraHeaders.add(new Header(name, value));
    return this;
  }

  /// Renders the template to trusted [Html].
  public Html render() {
    String target = fragment == null ? name : name + "#" + fragment;
    return Views.registry().render(target, data, inlineErrors);
  }

  /// Renders the view into an HTTP [Response] carrying [ViewBody] metadata for tests.
  public Response toResponse() {
    String target = fragment == null ? name : name + "#" + fragment;
    Html html = Views.registry().render(target, data, inlineErrors);
    byte[] bytes = html.value().getBytes(StandardCharsets.UTF_8);
    List<Header> headers = new ArrayList<>(1 + extraHeaders.size());
    headers.add(new Header("Content-Type", "text/html; charset=utf-8"));
    headers.addAll(extraHeaders);
    return new Response(
        status,
        headers,
        new ViewBody(bytes, target, Collections.unmodifiableMap(new LinkedHashMap<>(data))));
  }
}

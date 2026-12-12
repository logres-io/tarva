package io.belac.larajava.inertia;

import io.belac.larajava.ValueBased;
import io.belac.larajava.view.Html;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// What the root view (`resources/views/app.jte`) gets, as its `page` parameter, on a full
/// page visit:
///
/// ```html
/// @param io.belac.larajava.inertia.InertiaRoot page
/// @param io.belac.larajava.views.jte.JteHelpers lv
/// <!DOCTYPE html>
/// <html lang="en">
///   <head>
///     ${lv.viteReactRefresh()}
///     ${lv.vite("resources/js/app.tsx", "resources/js/pages/" + page.component() + ".tsx")}
///     ${lv.raw(page.head())}
///   </head>
///   <body>${lv.raw(page.body())}</body>
/// </html>
/// ```
///
/// - `component`: the page component's name, such as `Users/Show`.
/// - `props`: the resolved props sent to the component.
/// - `url`: the page's URL, such as `/users/1?tab=posts`.
/// - `version`: the asset version.
/// - `head`: the head tags from `Head.merge`, then any that server-side rendering returned.
/// - `body`: the mount element and the page as JSON, or the markup server-side rendering made.
/// - `ssr`: whether `body` came from the server-side rendering server.
/// - `data`: values set with `Inertia.viewData`, for the root view only; the client never
///   sees them.
@ValueBased
public record InertiaRoot(
    String component,
    Map<String, @Nullable Object> props,
    String url,
    String version,
    Html head,
    Html body,
    boolean ssr,
    Map<String, @Nullable Object> data) {}

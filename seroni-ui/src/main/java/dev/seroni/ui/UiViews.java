package dev.seroni.ui;

import dev.seroni.datastar.Datastar;
import dev.seroni.http.Cookie;
import dev.seroni.http.Request;
import dev.seroni.http.Response;
import dev.seroni.http.SameSite;
import dev.seroni.routing.Router;
import dev.seroni.ui.i18n.Bundle;
import dev.seroni.ui.i18n.LocaleResolver;
import dev.seroni.ui.i18n.Messages;
import dev.seroni.ui.kit.Kit;
import dev.seroni.ui.kit.Markup;
import dev.seroni.ui.kit.Nav;
import dev.seroni.ui.kit.Props;
import dev.seroni.ui.kit.Theme;
import dev.seroni.ui.theme.ThemeFile;
import gg.jte.Content;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Server-rendered Datastar + JTE view helper: one page template answers a browser navigation with
/// a full HTML document (with app shell, theme, flash stack, strict CSP, and security headers) and
/// a `Datastar-Request: true` request with a `text/event-stream` morph of `#seroni-page`.
public final class UiViews {

  public static final String PAGE_ID = "seroni-page";
  public static final String FLASH_STACK_ID = "flash-stack";
  public static final String FLASH_COOKIE = "seroni_flash";
  public static final String CLIENT_THEME_PATH = UiAssets.PREFIX + "client/theme.css";

  static final Pattern FLASH_KEY = Pattern.compile("[a-z0-9-]{1,64}");

  private static final Logger LOG = LoggerFactory.getLogger(UiViews.class);
  private static final Duration FLASH_MAX_AGE = Duration.ofSeconds(60);

  private final UiAssets assets;
  private final String titleSuffix;
  private final @Nullable Function<Request, Props.AppShell> shell;
  private final @Nullable String loginPath;
  private final String loginParam;
  private final Map<String, Props.FlashMessage> flashes;
  private final boolean plainCookies;
  private final String csp;
  private final LocaleResolver locales;
  private final Bundle bundle;
  private final List<String> themeUrls;
  private final @Nullable ClientThemeSource clientTheme;

  UiViews(UiViewsBuilder b) {
    this.locales = b.locales;
    this.bundle = b.bundle;
    this.assets = b.assets;
    this.titleSuffix = b.titleSuffix;
    this.shell = b.shell;
    this.loginPath = b.loginPath;
    this.loginParam = b.loginParam;
    this.flashes = Map.copyOf(b.flashes);
    this.plainCookies = b.plainCookies;
    this.csp = ViewCsp.policy(b.scriptHashes, b.imageSources);
    String theme = b.theme;
    if (theme != null) {
      byte[] css = b.assets.content(theme);
      if (css == null || !theme.endsWith(".css")) {
        throw new IllegalArgumentException(
            "theme "
                + Markup.escape(theme)
                + " is not a CSS asset (assets: "
                + b.assets.names()
                + ")");
      }
      try {
        ThemeFile.check(new String(css, StandardCharsets.UTF_8));
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException("theme " + theme + ": " + e.getMessage(), e);
      }
      this.themeUrls = List.of(b.assets.url(theme));
    } else {
      this.themeUrls = List.of();
    }
    this.clientTheme = b.clientTheme;
  }

  public static UiViewsBuilder builder(UiAssets assets) {
    return new UiViewsBuilder(assets);
  }

  public Messages messages(Request request) {
    return bundle.messages(locales.resolve(request));
  }

  public UiAssets assets() {
    return assets;
  }

  public static boolean isDatastar(Request request) {
    return Datastar.isDatastarRequest(request);
  }

  public Response page(Request request, String title, Content content) {
    return page(request, 200, title, content);
  }

  public Response page(Request request, int status, String title, Content content) {
    return page(request, status, title, content, List.of());
  }

  public Response page(
      Request request, int status, String title, Content content, List<Props.FlashMessage> flashes) {
    return page(request, status, title, content, flashes, List.of());
  }

  public Response page(
      Request request,
      int status,
      String title,
      Content content,
      List<Props.FlashMessage> flashes,
      List<String> scripts) {
    return page(request, status, title, content, flashes, scripts, UnaryOperator.identity());
  }

  public Response page(
      Request request,
      int status,
      String title,
      Content content,
      List<Props.FlashMessage> flashes,
      List<String> scripts,
      UnaryOperator<Props.AppShell> shellEdit) {
    Objects.requireNonNull(shellEdit);
    List<String> urls = scriptUrls(scripts);
    Content wrapped = wrap(content);
    if (isDatastar(request)) {
      return stream(request, patches -> patches.outer(wrapped));
    }
    return document(request, status, title, wrapped, flashes, urls, shellEdit);
  }

  public Response setFlash(Response response, String key) {
    if (!FLASH_KEY.matcher(key).matches()) {
      throw new IllegalArgumentException("a flash key must match [a-z0-9-]{1,64}");
    }
    if (!flashes.containsKey(key)) {
      throw new IllegalArgumentException(
          "flash key " + Markup.escape(key) + " is not registered (UiViewsBuilder.flash)");
    }
    return response.withCookie(flashCookie(key, FLASH_MAX_AGE));
  }

  public Response seeOther(Request request, String path, @Nullable String flashKey) {
    Markup.localPath(path);
    Response answer =
        isDatastar(request)
            ? stream(request, patches -> patches.redirect(path))
            : Response.redirect(path, 303);
    return flashKey == null ? answer : setFlash(answer, flashKey);
  }

  public Response stream(Request request, UiEvents events) {
    Messages messages = messages(request);
    String spriteUrl = assets.url("lucide-sprite.svg");
    return Datastar.stream(
        request,
        sse ->
            Kit.withSpriteUrl(
                spriteUrl,
                () ->
                    Messages.where(
                        messages,
                        () -> {
                          events.run(new Patches(sse, FLASH_STACK_ID));
                          return null;
                        })));
  }

  /// Registers the bundled static asset route (`/seroni-ui/{file}`) and, when a
  /// [ClientThemeSource] is configured, the per-tenant stylesheet route (`/seroni-ui/client/theme.css`).
  public void routes(Router router) {
    if (clientTheme != null) {
      router.get(CLIENT_THEME_PATH, this::clientStylesheet);
    }
    assets.routes(router);
  }

  Response clientStylesheet(Request request) {
    ClientThemeSource source = clientTheme;
    if (source == null) {
      return Response.text("not found").withStatus(404);
    }
    ClientTheme theme;
    try {
      theme = source.theme(request);
    } catch (Exception e) {
      LOG.atWarn()
          .setMessage("client theme source failed; stylesheet unavailable")
          .setCause(e)
          .log();
      return Response.text("the theme is unavailable")
          .withStatus(503)
          .withHeader("Cache-Control", "no-store");
    }
    Optional<String> problem = theme.problem();
    if (problem.isPresent()) {
      LOG.atWarn()
          .setMessage("client theme refused")
          .addKeyValue("reason", problem.get())
          .log();
    }
    if (problem.isPresent() || theme.tokens().isEmpty()) {
      return Response.text("not found")
          .withStatus(404)
          .withHeader("Cache-Control", "private, no-cache");
    }
    String css = theme.tokens().css();
    String[] v = version(css);
    String cache =
        v[0].equals(request.query("v"))
            ? "private, max-age=31536000, immutable"
            : "private, no-cache";
    if (UiAssets.matchesEtag(request.header("If-None-Match"), v[1])) {
      return Response.status(304).withHeader("ETag", v[1]).withHeader("Cache-Control", cache);
    }
    return Response.bytes(200, css.getBytes(StandardCharsets.UTF_8), "text/css; charset=utf-8")
        .withHeader("ETag", v[1])
        .withHeader("Cache-Control", cache)
        .withHeader("X-Content-Type-Options", "nosniff");
  }

  static Content wrap(Content content) {
    return output -> {
      output.writeContent("<div id=\"" + PAGE_ID + "\">");
      content.writeTo(output);
      output.writeContent("</div>");
    };
  }

  private Response document(
      Request request,
      int status,
      String title,
      Content wrapped,
      List<Props.FlashMessage> pageFlashes,
      List<String> scripts,
      UnaryOperator<Props.AppShell> shellEdit) {
    Map<String, String> cookies = request.cookies();
    String flashKey = cookies.get(FLASH_COOKIE);
    List<Props.FlashMessage> allFlashes = new ArrayList<>();
    Messages messages = messages(request);
    if (flashKey != null
        && FLASH_KEY.matcher(flashKey).matches()
        && this.flashes.containsKey(flashKey)) {
      allFlashes.add(localize(messages, flashKey, this.flashes.get(flashKey)));
    }
    allFlashes.addAll(pageFlashes);
    String theme = Theme.normalize(cookies.get(Theme.THEME_COOKIE));
    boolean dark =
        theme.equals("dark")
            || (theme.equals("system") && "dark".equals(cookies.get(Theme.SCHEME_COOKIE)));
    Map<String, Object> shellAttrs = Map.of();
    ClientTheme client = clientThemeFor(request);
    List<String> stylesheets = new ArrayList<>(themeUrls);
    if (!client.tokens().isEmpty()) {
      stylesheets.add(CLIENT_THEME_PATH + "?v=" + version(client.tokens().css())[0]);
    }
    Content body;
    if (shell != null) {
      shellAttrs = Theme.shellHtmlAttrs("collapsed".equals(cookies.get(Theme.SIDEBAR_COOKIE)));
      Props.AppShell s = shellEdit.apply(shell.apply(request));
      Content inside =
          out -> {
            flashStack(allFlashes).writeTo(out);
            wrapped.writeTo(out);
          };
      Props.AppShell withTheme =
          new Props.AppShell(
              s.logoHref(),
              s.nav(),
              s.navOpen() != null && !s.navOpen().isEmpty()
                  ? s.navOpen()
                  : Nav.openFromCookie(cookies.get(Nav.COOKIE)),
              s.navScroll() != 0 ? s.navScroll() : Nav.scrollFromCookie(cookies.get(Nav.SCROLL_COOKIE)),
              s.user(),
              s.version(),
              s.profileHref(),
              s.resetPasswordHref(),
              s.signOutAction(),
              s.signOutAttrs(),
              s.theme() != null ? s.theme() : theme,
              s.brand() != null ? s.brand() : client.brand());
      body = Kit.appShell(withTheme, inside);
    } else {
      body =
          out -> {
            out.writeContent("<main class=\"mx-auto max-w-xl p-[24px]\">");
            flashStack(allFlashes).writeTo(out);
            wrapped.writeTo(out);
            out.writeContent("</main>");
          };
    }
    Map<String, Object> html = Theme.join(Theme.htmlAttrs(theme, dark), shellAttrs);
    Props.Document doc =
        new Props.Document(
            title + titleSuffix,
            html,
            assets.url("kit.css"),
            assets.url("datastar.js"),
            loginPath,
            loginParam,
            scripts,
            messages.locale(),
            stylesheets);
    String markup = render(messages, Kit.document(doc, body));
    Response answer =
        Response.html(markup)
            .withStatus(status)
            .withHeader("Content-Security-Policy", csp)
            .withHeader("Cross-Origin-Opener-Policy", "same-origin")
            .withHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()")
            .withHeader("X-Content-Type-Options", "nosniff")
            .withHeader("Cache-Control", "private, no-cache");
    return flashKey == null ? answer : answer.withCookie(clearFlashCookie());
  }

  private List<String> scriptUrls(List<String> names) {
    List<String> urls = new ArrayList<>();
    for (String name : names) {
      if (!name.endsWith(".js") || !assets.names().contains(name)) {
        throw new IllegalArgumentException(
            "script "
                + Markup.escape(name)
                + " is not a JavaScript asset (assets: "
                + assets.names()
                + ")");
      }
      String url = assets.url(name);
      if (!name.equals("datastar.js") && !urls.contains(url)) {
        urls.add(url);
      }
    }
    return urls;
  }

  private Cookie flashCookie(String value, Duration maxAge) {
    return new Cookie(
        FLASH_COOKIE, value, maxAge, null, "/", null, !plainCookies, true, SameSite.LAX);
  }

  private Cookie clearFlashCookie() {
    return new Cookie(
        FLASH_COOKIE, "", Duration.ZERO, Instant.EPOCH, "/", null, !plainCookies, true, SameSite.LAX);
  }

  private ClientTheme clientThemeFor(Request request) {
    ClientThemeSource source = clientTheme;
    if (source == null) {
      return ClientTheme.NONE;
    }
    ClientTheme theme;
    try {
      theme = source.theme(request);
    } catch (Exception e) {
      LOG.atWarn()
          .setMessage("client theme source failed; falling back to app theme")
          .setCause(e)
          .log();
      return ClientTheme.NONE;
    }
    Optional<String> problem = theme.problem();
    if (problem.isPresent()) {
      LOG.atWarn()
          .setMessage("client theme refused; falling back to app theme")
          .addKeyValue("reason", problem.get())
          .log();
      return ClientTheme.NONE;
    }
    return theme;
  }

  private static Content flashStack(List<Props.FlashMessage> flashes) {
    Content messages =
        out -> {
          for (Props.FlashMessage m : flashes) {
            Kit.flashMessage(m).writeTo(out);
          }
        };
    return Kit.flashStack(new Props.FlashStack(FLASH_STACK_ID), messages);
  }

  private static Props.FlashMessage localize(Messages messages, String key, Props.FlashMessage m) {
    String summary = messages.has("flash." + key) ? messages.t("flash." + key) : m.summary();
    String detail =
        messages.has("flash." + key + ".detail") ? messages.t("flash." + key + ".detail") : m.detail();
    return new Props.FlashMessage(m.kind(), summary, detail, m.persistent(), m.attrs());
  }

  private String render(Messages messages, Content content) {
    try {
      return Kit.withSpriteUrl(
          assets.url("lucide-sprite.svg"), () -> Messages.where(messages, () -> Markup.render(content)));
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("rendering failed", e);
    }
  }

  private static String[] version(String css) {
    try {
      String hex =
          HexFormat.of()
              .formatHex(MessageDigest.getInstance("SHA-256").digest(css.getBytes(StandardCharsets.UTF_8)));
      return new String[] {hex.substring(0, 12), "\"" + hex.substring(0, 32) + "\""};
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }
}

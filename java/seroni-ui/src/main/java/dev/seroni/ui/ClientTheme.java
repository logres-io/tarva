package dev.seroni.ui;

import dev.seroni.ui.kit.Props;
import dev.seroni.ui.theme.ThemeValues;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/// A tenant/client's runtime override of the application's theme (light/dark token values and the
/// shell's brand logo).
public record ClientTheme(ThemeValues tokens, Props.@Nullable Brand brand) {

  public static final ClientTheme NONE = new ClientTheme(ThemeValues.NONE, null);
  public static final int MAX_BRAND_NAME = 100;
  public static final int MAX_LOGO_URL = 2048;
  public static final int MAX_LOGO_SVG = 32 * 1024;
  public static final int MAX_LOGO_HEIGHT = 128;

  public ClientTheme {
    if (tokens == null) {
      tokens = ThemeValues.NONE;
    }
  }

  public Optional<String> problem() {
    Optional<String> p = tokens.problem();
    if (p.isPresent() || brand == null) {
      return p;
    }
    String name = brand.name();
    if (name != null && name.codePointCount(0, name.length()) > MAX_BRAND_NAME) {
      return Optional.of("the brand name has more than " + MAX_BRAND_NAME + " characters");
    }
    String url = brand.logoUrl();
    if (url != null && !url.isEmpty() && !brandUrl(url)) {
      return Optional.of(
          "the brand logo URL must be a local path or an absolute http or https URL");
    }
    String svg = brand.logoSvg();
    if (svg != null
        && !svg.isEmpty()
        && (svg.getBytes(StandardCharsets.UTF_8).length > MAX_LOGO_SVG || !svg.contains("<svg"))) {
      return Optional.of(
          "the brand logo SVG must contain <svg and have at most " + MAX_LOGO_SVG + " bytes");
    }
    if (brand.logoHeight() < 0 || brand.logoHeight() > MAX_LOGO_HEIGHT) {
      return Optional.of("the brand logo height must be 0 to " + MAX_LOGO_HEIGHT);
    }
    return Optional.empty();
  }

  private static boolean brandUrl(String s) {
    if (s.length() > MAX_LOGO_URL) {
      return false;
    }
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c <= 0x20 || c == 0x7f) {
        return false;
      }
    }
    if (s.startsWith("/") && !s.startsWith("//")) {
      return s.indexOf('\\') < 0;
    }
    try {
      URI u = new URI(s);
      String scheme = u.getScheme();
      return ("http".equals(scheme) || "https".equals(scheme))
          && u.getHost() != null
          && u.getRawUserInfo() == null;
    } catch (URISyntaxException e) {
      return false;
    }
  }
}

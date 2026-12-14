package dev.seroni.ui;

import dev.seroni.http.Request;
import dev.seroni.ui.i18n.Bundle;
import dev.seroni.ui.i18n.LocaleResolver;
import dev.seroni.ui.kit.Flash;
import dev.seroni.ui.kit.Markup;
import dev.seroni.ui.kit.Props;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/// Fluent builder for [UiViews].
public final class UiViewsBuilder {

  final UiAssets assets;
  String titleSuffix = "";
  @Nullable Function<Request, Props.AppShell> shell;
  @Nullable String loginPath;
  String loginParam = Props.Document.DEFAULT_LOGIN_PARAM;
  final Map<String, Props.FlashMessage> flashes = new LinkedHashMap<>();
  boolean plainCookies;
  final List<String> scriptHashes = new ArrayList<>();
  final List<String> imageSources = new ArrayList<>();
  LocaleResolver locales = LocaleResolver.englishOnly();
  Bundle bundle = Bundle.kit();
  @Nullable String theme;
  @Nullable ClientThemeSource clientTheme;

  UiViewsBuilder(UiAssets assets) {
    this.assets = assets;
  }

  public UiViewsBuilder titleSuffix(String suffix) {
    this.titleSuffix = suffix;
    return this;
  }

  public UiViewsBuilder shell(Function<Request, Props.AppShell> shell) {
    this.shell = shell;
    return this;
  }

  public UiViewsBuilder sessionExpiredLogin(String path) {
    return sessionExpiredLogin(path, Props.Document.DEFAULT_LOGIN_PARAM);
  }

  public UiViewsBuilder sessionExpiredLogin(String path, String param) {
    this.loginPath = Markup.path(path);
    this.loginParam = Props.Document.loginParam(param);
    return this;
  }

  public UiViewsBuilder flash(String key, Props.FlashMessage message) {
    if (!UiViews.FLASH_KEY.matcher(key).matches()) {
      throw new IllegalArgumentException("a flash key must match [a-z0-9-]{1,64}");
    }
    Flash.kind(message.kind());
    this.flashes.put(key, message);
    return this;
  }

  public UiViewsBuilder locales(LocaleResolver locales) {
    this.locales = locales;
    return this;
  }

  public UiViewsBuilder catalogs(Bundle bundle) {
    this.bundle = bundle;
    return this;
  }

  public UiViewsBuilder plainHttpCookies() {
    this.plainCookies = true;
    return this;
  }

  public UiViewsBuilder scriptHash(String hash) {
    this.scriptHashes.add(hash);
    return this;
  }

  public UiViewsBuilder imageSource(String source) {
    this.imageSources.add(source);
    return this;
  }

  public UiViewsBuilder theme(String assetName) {
    this.theme = assetName;
    return this;
  }

  public UiViewsBuilder clientTheme(ClientThemeSource source) {
    this.clientTheme = source;
    return this;
  }

  public UiViews build() {
    return new UiViews(this);
  }
}

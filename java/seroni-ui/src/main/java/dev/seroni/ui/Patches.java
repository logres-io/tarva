package dev.seroni.ui;

import dev.seroni.datastar.ElementPatchMode;
import dev.seroni.datastar.PatchElementsOptions;
import dev.seroni.datastar.ServerSentEventGenerator;
import dev.seroni.json.Json;
import dev.seroni.ui.kit.Kit;
import dev.seroni.ui.kit.Markup;
import dev.seroni.ui.kit.Props;
import gg.jte.Content;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// The patches of one Datastar answer: JTE UI kit [Content] rendered to HTML and streamed as
/// `datastar-patch-elements` events, plus flash message, signal, focus, dialog, and navigation
/// helpers.
public final class Patches {

  private final ServerSentEventGenerator sse;
  private final String flashStackId;

  Patches(ServerSentEventGenerator sse, String flashStackId) {
    this.sse = sse;
    this.flashStackId = flashStackId;
  }

  public void ping() {
    sse.ping();
  }

  public void outer(Content content) {
    sse.patchElements(Markup.render(content));
  }

  public void page(Content content) {
    outer(UiViews.wrap(content));
  }

  public void replace(String selector, Content content) {
    patch(selector, ElementPatchMode.REPLACE, content);
  }

  public void focus(String id) {
    String attrs =
        Markup.attrs(
            Map.of(
                "data-init",
                "requestAnimationFrame(() => document.getElementById('"
                    + Markup.id(id)
                    + "')?.focus()); el.remove()"));
    append("body", Markup.raw("<span hidden" + attrs + "></span>"));
  }

  public void closeDialog(String dialogId) {
    String attrs =
        Markup.attrs(
            Map.of(
                "data-init",
                "document.getElementById('" + Markup.id(dialogId) + "').close(); el.remove()"));
    append("body", Markup.raw("<span hidden" + attrs + "></span>"));
  }

  public void redirect(String path) {
    runOnce("window.location.assign(", path, ")");
  }

  public void replaceURL(String path) {
    runOnce("history.replaceState(history.state, '', ", path, "); el.remove()");
  }

  public void inner(String selector, Content content) {
    patch(selector, ElementPatchMode.INNER, content);
  }

  public void append(String selector, Content content) {
    patch(selector, ElementPatchMode.APPEND, content);
  }

  public void prepend(String selector, Content content) {
    patch(selector, ElementPatchMode.PREPEND, content);
  }

  public void remove(String selector) {
    sse.remove(selector);
  }

  public void flash(String kind, String summary, @Nullable String detail) {
    append(
        "#" + flashStackId,
        Kit.flashMessage(new Props.FlashMessage(kind, summary, detail, false, null)));
  }

  public void signals(Map<String, Object> signals) {
    sse.patchSignals(Json.string(signals));
  }

  private void patch(String selector, ElementPatchMode mode, Content content) {
    sse.patchElements(
        Markup.render(content), PatchElementsOptions.defaults().selector(selector).mode(mode));
  }

  private void runOnce(String prefix, String path, String suffix) {
    String target = Json.string(Markup.localPath(path));
    append(
        "body",
        Markup.raw("<span hidden" + Markup.attrs(Map.of("data-init", prefix + target + suffix)) + "></span>"));
  }
}

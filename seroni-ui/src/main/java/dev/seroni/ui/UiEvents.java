package dev.seroni.ui;

/// Callback writing Datastar patches for a single streamed response via [UiViews#stream].
@FunctionalInterface
public interface UiEvents {

  void run(Patches patches) throws Exception;
}

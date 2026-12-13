package dev.seroni.foundation;

import dev.seroni.http.Request;
import dev.seroni.http.Response;
import java.util.function.BiFunction;
import org.jspecify.annotations.Nullable;

/// Typed exception renderer registered via [ExceptionConfiguration#renderable].
final class ExceptionRenderer {

  final Class<? extends Throwable> type;
  final BiFunction<Request, Throwable, @Nullable Response> renderer;

  ExceptionRenderer(
      Class<? extends Throwable> type,
      BiFunction<Request, Throwable, @Nullable Response> renderer) {
    this.type = type;
    this.renderer = renderer;
  }
}

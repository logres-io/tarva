package io.belac.larajava.telemetry;

import io.belac.larajava.context.Context;
import io.belac.larajava.http.Handler;
import io.belac.larajava.http.Middleware;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;

/// HTTP middleware that extracts an incoming W3C `traceparent` header (or starts a root trace),
/// opens a `SERVER` [Span], binds [Tracer#CURRENT], enriches [Context] with `trace_id` /
/// `span_id`, and attaches `traceparent` to the HTTP response.
public final class TracingMiddleware implements Middleware {

  public static final TracingMiddleware INSTANCE = new TracingMiddleware();

  public TracingMiddleware() {}

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    if (!Tracer.KEY.isBound()) {
      return next.handle(request);
    }
    Tracer tracer = Tracer.KEY.get();
    TraceContext incoming = TraceContext.parseTraceparent(request.header("traceparent"));
    String spanName = "HTTP " + request.method() + " " + request.path();
    try (Span span = tracer.startSpan(spanName, SpanKind.SERVER, incoming)) {
      span.setAttribute("http.request.method", request.method().name());
      span.setAttribute("url.path", request.path());
      if (Context.isBound()) {
        Context.add("trace_id", span.context().traceId());
        Context.add("span_id", span.context().spanId());
      }
      return ScopedValue.where(Tracer.CURRENT, span.context())
          .call(
              () -> {
                try {
                  Response response = next.handle(request);
                  span.setAttribute("http.response.status_code", response.status());
                  if (response.status() >= 500) {
                    span.setStatus(SpanStatus.ERROR, "HTTP " + response.status());
                  } else {
                    span.setStatus(SpanStatus.OK);
                  }
                  return response.withHeader("traceparent", span.context().toTraceparent());
                } catch (Throwable t) {
                  span.recordException(t);
                  throw t;
                }
              });
    }
  }
}

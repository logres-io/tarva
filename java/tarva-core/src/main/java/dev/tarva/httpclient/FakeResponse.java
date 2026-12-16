package dev.tarva.httpclient;

import dev.tarva.ValueBased;
import dev.tarva.http.Header;
import dev.tarva.http.Headers;
import dev.tarva.http.HeadersBuilder;
import dev.tarva.json.Json;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/// A canned HTTP response returned by [HttpFake].
@ValueBased
public record FakeResponse(int status, List<Header> headers, byte[] body) implements FakeAnswer {

  public FakeResponse {
    headers = List.copyOf(headers);
  }

  public static FakeResponse status(int status) {
    return new FakeResponse(status, List.of(), new byte[0]);
  }

  public static FakeResponse text(String body) {
    return new FakeResponse(
        200,
        List.of(new Header("Content-Type", "text/plain; charset=utf-8")),
        body.getBytes(StandardCharsets.UTF_8));
  }

  public static FakeResponse json(Object value) {
    return new FakeResponse(
        200,
        List.of(new Header("Content-Type", "application/json")),
        Json.bytes(value));
  }

  public FakeResponse withStatus(int newStatus) {
    return new FakeResponse(newStatus, headers, body);
  }

  public FakeResponse withHeader(String name, String value) {
    List<Header> next = new ArrayList<>(headers.size() + 1);
    for (Header h : headers) {
      if (!h.name().equalsIgnoreCase(name)) {
        next.add(h);
      }
    }
    next.add(new Header(name, value));
    return new FakeResponse(status, next, body);
  }

  /// Appends a header without replacing existing headers of the same name (useful for `Set-Cookie`).
  public FakeResponse withAddedHeader(String name, String value) {
    List<Header> next = new ArrayList<>(headers.size() + 1);
    next.addAll(headers);
    next.add(new Header(name, value));
    return new FakeResponse(status, next, body);
  }

  public FakeResponse withBody(byte[] newBody) {
    return new FakeResponse(status, headers, newBody);
  }

  public FakeResponse withBody(String newBody) {
    return new FakeResponse(status, headers, newBody.getBytes(StandardCharsets.UTF_8));
  }

  ClientResponse toClientResponse(String url) {
    HeadersBuilder hb = Headers.builder(headers.size());
    for (Header h : headers) {
      hb.add(h.name(), h.value());
    }
    return new ClientResponse(status, hb.build(), body, url);
  }
}

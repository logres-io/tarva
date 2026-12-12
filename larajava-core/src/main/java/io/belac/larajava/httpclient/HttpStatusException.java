package io.belac.larajava.httpclient;

/// Thrown when an outbound HTTP response has a non-2xx status and `ensureSuccessful()` or `retry`
/// is active.
public final class HttpStatusException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final transient ClientResponse response;

  public HttpStatusException(ClientResponse response) {
    super(buildMessage(response));
    this.response = response;
  }

  public ClientResponse response() {
    return response;
  }

  public int status() {
    return response.status();
  }

  private static String buildMessage(ClientResponse response) {
    String snippet = response.text();
    if (snippet.length() > 200) {
      snippet = snippet.substring(0, 200) + "...";
    }
    return "httpclient: request to " + response.url() + " returned " + response.status()
        + (snippet.isEmpty() ? "" : ": " + snippet);
  }
}

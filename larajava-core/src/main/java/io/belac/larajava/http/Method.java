package io.belac.larajava.http;

import org.jspecify.annotations.Nullable;

/// The HTTP methods a route can answer.
public enum Method {
  GET,
  HEAD,
  POST,
  PUT,
  PATCH,
  DELETE,
  OPTIONS;

  /// The method for a request line's token, or null when it is not one of these.
  public static @Nullable Method parse(String token) {
    return switch (token) {
      case "GET" -> GET;
      case "HEAD" -> HEAD;
      case "POST" -> POST;
      case "PUT" -> PUT;
      case "PATCH" -> PATCH;
      case "DELETE" -> DELETE;
      case "OPTIONS" -> OPTIONS;
      default -> null;
    };
  }
}

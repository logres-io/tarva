package io.belac.larajava.http;

import io.belac.larajava.routing.Urls;

/// Rejects requests whose signed URL signature is missing, invalid or expired with `403 Forbidden`.
public final class ValidateSignature implements Middleware {

  public static final ValidateSignature INSTANCE = new ValidateSignature();

  public ValidateSignature() {}

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    if (!Urls.hasValidSignature(request)) {
      throw new HttpException(403, "Invalid signature.");
    }
    return next.handle(request);
  }
}

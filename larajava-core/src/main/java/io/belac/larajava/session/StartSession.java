package io.belac.larajava.session;

import io.belac.larajava.http.Cookie;
import io.belac.larajava.http.Handler;
import io.belac.larajava.http.Method;
import io.belac.larajava.http.Middleware;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;

/// Loads the request's session from the configured [SessionManager], binds it to [Session#CURRENT]
/// for the handler and inner middleware, then ages flash data, saves the session and attaches the
/// session cookie to the response.
public final class StartSession implements Middleware {

  public static final StartSession INSTANCE = new StartSession();

  public StartSession() {}

  @Override
  public Response handle(Request request, Handler next) throws Exception {
    SessionManager manager = SessionManager.KEY.get();
    String incoming = request.cookie(manager.config().cookieName());
    Session session = manager.load(incoming);
    Response response = ScopedValue.where(Session.CURRENT, session)
        .call(() -> next.handle(request));
    if (request.method() == Method.GET && !request.wantsJson()) {
      String url = request.rawQuery() == null
          ? request.path()
          : request.path() + "?" + request.rawQuery();
      session.setPreviousUrl(url);
    }
    Cookie cookie = manager.save(session, request);
    manager.maybeCollectGarbage();
    return response.withCookie(cookie);
  }
}

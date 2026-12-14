package dev.seroni.inertia;

import dev.seroni.http.Request;
import java.util.Map;

/// The props of every page, such as the signed-in user. Runs before the handler; an exception
/// fails the request.
@FunctionalInterface
public interface SharedProps {

  Map<String, ?> share(Request request) throws Exception;
}

package dev.tarva.inertia;

import dev.tarva.http.Request;
import java.util.Map;

/// The props of every page, such as the signed-in user. Runs before the handler; an exception
/// fails the request.
@FunctionalInterface
public interface SharedProps {

  Map<String, ?> share(Request request) throws Exception;
}

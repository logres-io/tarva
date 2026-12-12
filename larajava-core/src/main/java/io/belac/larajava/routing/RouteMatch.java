package io.belac.larajava.routing;

/// The outcome of matching a request against the routes.
public sealed interface RouteMatch permits RouteFound, MethodNotAllowed, RouteNotFound {}

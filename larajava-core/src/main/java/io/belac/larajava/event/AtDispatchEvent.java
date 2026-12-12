package io.belac.larajava.event;

/// Marker interface for events whose listeners must always execute immediately at dispatch time —
/// even inside a database transaction — so their work commits or rolls back with the transaction.
public interface AtDispatchEvent {}

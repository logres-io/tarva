package io.belac.larajava.queue;

/// Marker interface for job payloads that should be pushed immediately at dispatch time even when
/// inside a database transaction, overriding the default `after_commit` deferral unless
/// [PendingDispatch#afterCommit()] is explicitly called.
public interface AtDispatchJob {}

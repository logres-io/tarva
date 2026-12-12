package io.belac.larajava.notification;

/// Marker interface for [Notification] implementations whose delivery should wait until the
/// outermost database transaction commits (and be discarded on rollback).
public interface AfterCommitNotification {}

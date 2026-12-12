# Design: Events & Listeners (phase 6b)

Reference: Laravel Go (`go.laravel.com/event`, `eventtest`) and Laravel Rust (`laravel::events`).

All house rules apply: Java 27 no preview; one top-level type per file, no nested/inner/local/anonymous
classes; `@NullMarked`; `@ValueBased` records; `ScopedValue`; no `ThreadLocal`; no mocks.

## Transaction Bridge (`larajava-core`, `io.belac.larajava.foundation.AfterCommit`)

- `AfterCommit.HOOK` (`ScopedValue<Consumer<Runnable>>`), bound by `Database.outermost(...)` in
  `larajava-database` to `this::afterCommit`.
- `AfterCommit.isActive()` and `AfterCommit.runOrDefer(Runnable)`: runs immediately outside a
  transaction, or defers until the outermost transaction commits (discarded on rollback).

## Events (`larajava-core`, package `io.belac.larajava.event`)

1. **`EventListener<E>`** (`@FunctionalInterface`: `void handle(E event) throws Exception`).
2. **`AtDispatchEvent`** (marker interface: events implementing this always run listeners at dispatch
   time even inside a database transaction).
3. **`ListenerRegistration<E>`** (`@ValueBased` record `(Class<E> eventType, EventListener<E> listener, boolean atDispatch)`):
   - Supports concrete event classes AND super-interfaces / `Object.class` (matching Go's interface
     listeners like `Auditable` and wildcard `any`!).
4. **`EventDispatcher`** (`ServiceKey<EventDispatcher> KEY`, auto-booted in `ApplicationBuilder`,
   configurable via `EventDispatcher.builder().listen(...).listenAtDispatch(...).boot()`):
   - Holds registered listeners and a `volatile @Nullable EventFake` slot.
   - `dispatch(Object event)`:
     - Checks `EventFake` first (respecting `only` / `except` filters!).
     - Runs `atDispatch` listeners (or all listeners when event implements `AtDispatchEvent` or no
       DB transaction is open) immediately in registration order; if a listener throws, remaining
       listeners do not run and the exception propagates.
     - Defers remaining non-`atDispatch` listeners via `AfterCommit.defer(...)` when inside a DB
       transaction.
   - `dispatchInBackground(Object event)`: runs via `Tasks.background(...)` (after commit if in a TX).
5. **`Events`** static facade: `Events.dispatch(Object)`, `Events.dispatchInBackground(Object)`.
6. **`EventFake`** (per-app test fake):
   - `EventFake.on(Application)` (fakes all events), `EventFake.only(Application, Class<?>...)`,
     `EventFake.except(Application, Class<?>...)`.
   - `assertDispatched(Class<E>)`, `assertDispatched(Class<E>, Predicate<E>)`,
     `assertDispatchedTimes(Class<E>, int)`, `assertNotDispatched(Class<E>)`,
     `assertNotDispatched(Class<E>, Predicate<E>)`, `assertNothingDispatched()`,
     `dispatched(Class<E>)` -> `List<E>`.

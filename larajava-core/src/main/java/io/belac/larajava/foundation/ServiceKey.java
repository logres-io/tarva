package io.belac.larajava.foundation;

/// A typed handle on an app's shared services, bound for every request, command and task.
///
/// Laravel Go keeps services in `services/services.go` and reads them with `services.From(ctx)`.
/// The Java equivalent is a record plus a key; there is no container:
///
/// ```java
/// public record Services(Greeter greeter, InstantSource clock) {
///   public static final ServiceKey<Services> KEY = ServiceKey.create("services");
///   public static Services from() { return KEY.get(); }
/// }
/// ```
///
/// Backed by a `ScopedValue`, so reading it is a field lookup and nothing is stored per thread.
public final class ServiceKey<S> {

  private final String name;
  private final ScopedValue<S> value = ScopedValue.newInstance();

  private ServiceKey(String name) {
    this.name = name;
  }

  public static <S> ServiceKey<S> create(String name) {
    return new ServiceKey<>(name);
  }

  /// The bound services. Fails outside a request, command, task or `Application.call`.
  public S get() {
    if (!value.isBound()) {
      throw new IllegalStateException(
          "services '" + name + "' are not bound here: read them inside a request, a command, "
              + "a task or Application.call");
    }
    return value.get();
  }

  public boolean isBound() {
    return value.isBound();
  }

  public String name() {
    return name;
  }

  ScopedValue<S> scoped() {
    return value;
  }

  @Override
  public String toString() {
    return "ServiceKey[" + name + "]";
  }
}

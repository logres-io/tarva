package dev.seroni.inertia;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Strongly typed Inertia page descriptor implemented by page records so component names and prop
/// shapes are checked at compile time without reflection:
///
/// ```java
/// public record ShowUserPage(User user, List<Post> posts) implements InertiaPageRecord {
///   public String component() { return "Users/Show"; }
///   public Map<String, Object> toProps() { return Map.of("user", user, "posts", posts); }
/// }
/// // In a handler:
/// return Inertia.render(new ShowUserPage(user, posts));
/// ```
public interface InertiaPageRecord {

  String component();

  Map<String, @Nullable Object> toProps();
}

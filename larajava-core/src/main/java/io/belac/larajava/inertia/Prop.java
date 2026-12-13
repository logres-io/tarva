package io.belac.larajava.inertia;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// A prop with rules for when the page sends it and how the client keeps it. Made by
/// [Inertia#defer], [Inertia#optional], [Inertia#always], [Inertia#lazy], [Inertia#merge],
/// [Inertia#deepMerge] and [Inertia#once], then refined by chaining:
///
/// ```java
/// Inertia.render("Dashboard",
///     "stats", Inertia.defer(Stats::load),
///     "feed", Inertia.defer(Feed::latest, "sidebar").merge().matchOn("id"),
///     "plans", Inertia.once(Plans::all).expiresAfter(Duration.ofHours(1)));
/// ```
///
/// A prop is made for one page: do not keep one in a field and share it between requests.
public final class Prop {

  private final @Nullable Object value;
  private final PropLoad load;
  private String group = "default";
  private boolean rescue;
  private PropMerge merge = PropMerge.NONE;
  private List<String> appendsAt = List.of();
  private List<String> prependsAt = List.of();
  private List<String> matchOn = List.of();
  private boolean once;
  private @Nullable String onceKey;
  private @Nullable Instant expires;
  private @Nullable Duration ttl;
  private boolean fresh;
  private boolean scroll;
  private @Nullable ScrollMetadata scrollMetadata;
  private String scrollWrapper = "data";
  private @Nullable LivePropConfig live;

  Prop(@Nullable Object value, PropLoad load) {
    this.value = value;
    this.load = load;
  }

  /// A copy with another value, for a dotted key that joins this prop's value.
  Prop withValue(@Nullable Object newValue) {
    Prop copy = new Prop(newValue, load);
    copy.group = group;
    copy.rescue = rescue;
    copy.merge = merge;
    copy.appendsAt = appendsAt;
    copy.prependsAt = prependsAt;
    copy.matchOn = matchOn;
    copy.once = once;
    copy.onceKey = onceKey;
    copy.expires = expires;
    copy.ttl = ttl;
    copy.fresh = fresh;
    copy.scroll = scroll;
    copy.scrollMetadata = scrollMetadata;
    copy.scrollWrapper = scrollWrapper;
    copy.live = live;
    return copy;
  }

  /// Names the group a deferred prop loads in. The client fetches each group with one request.
  Prop group(String name) {
    this.group = name;
    return this;
  }

  /// On a reload the client appends the new items to the ones it has, as for "load more".
  public Prop merge() {
    this.merge = PropMerge.APPEND;
    return this;
  }

  /// On a reload the client puts the new items before the ones it has.
  public Prop prepend() {
    this.merge = PropMerge.PREPEND;
    return this;
  }

  /// Appends only the list at `path` inside the prop, such as `data` in a paginator.
  public Prop appendAt(String path) {
    this.appendsAt = added(appendsAt, path);
    if (merge == PropMerge.NONE) {
      merge = PropMerge.APPEND;
    }
    return this;
  }

  /// Prepends only the list at `path` inside the prop.
  public Prop prependAt(String path) {
    this.prependsAt = added(prependsAt, path);
    if (merge == PropMerge.NONE) {
      merge = PropMerge.APPEND;
    }
    return this;
  }

  /// On a reload the client merges objects inside the prop at every depth.
  public Prop deepMerge() {
    this.merge = PropMerge.DEEP;
    return this;
  }

  /// When merging, an item whose `fields` equal an existing item's replaces it rather than
  /// being added again.
  public Prop matchOn(String... fields) {
    for (String field : fields) {
      this.matchOn = added(matchOn, field);
    }
    return this;
  }

  /// The client keeps the value across visits and the server does not work it out again.
  public Prop once() {
    this.once = true;
    return this;
  }

  /// Keeps the value under `key`, so pages that name the prop differently share one copy.
  public Prop as(String key) {
    this.once = true;
    this.onceKey = key;
    return this;
  }

  /// The kept value expires after `duration`, counted from when the page is sent.
  public Prop expiresAfter(Duration duration) {
    this.once = true;
    this.ttl = duration;
    this.expires = null;
    return this;
  }

  /// The kept value expires at `instant`.
  public Prop until(Instant instant) {
    this.once = true;
    this.expires = instant;
    this.ttl = null;
    return this;
  }

  /// Sends the value even though the client has a copy.
  public Prop fresh() {
    return fresh(true);
  }

  public Prop fresh(boolean when) {
    this.fresh = when;
    return this;
  }

  /// Marks this prop as an Inertia v3 infinite-scroll prop wrapping paginated data.
  Prop scroll(@Nullable ScrollMetadata metadata, String wrapper) {
    this.scroll = true;
    this.scrollMetadata = metadata;
    this.scrollWrapper = wrapper;
    return this;
  }

  /// Associates this prop with a broadcast channel and event so the client reloads it live.
  public Prop live(String channel, String event) {
    this.live = new LivePropConfig(channel, event);
    return this;
  }

  /// If working the value out fails, the failure is logged and the page is sent without the
  /// prop instead of failing as a whole.
  public Prop rescue() {
    this.rescue = true;
    return this;
  }

  private static List<String> added(List<String> list, String item) {
    List<String> out = new ArrayList<>(list.size() + 1);
    out.addAll(list);
    out.add(item);
    return out;
  }

  @Nullable Object value() {
    return value;
  }

  PropLoad load() {
    return load;
  }

  String group() {
    return group;
  }

  boolean rescued() {
    return rescue;
  }

  PropMerge merging() {
    return merge;
  }

  List<String> appendsAt() {
    return appendsAt;
  }

  List<String> prependsAt() {
    return prependsAt;
  }

  List<String> matchesOn() {
    return matchOn;
  }

  boolean isOnce() {
    return once;
  }

  @Nullable String onceKey() {
    return onceKey;
  }

  @Nullable Instant expires() {
    return expires;
  }

  @Nullable Duration ttl() {
    return ttl;
  }

  boolean isFresh() {
    return fresh;
  }

  boolean isScroll() {
    return scroll;
  }

  @Nullable ScrollMetadata scrollMetadata() {
    return scrollMetadata;
  }

  String scrollWrapper() {
    return scrollWrapper;
  }

  @Nullable LivePropConfig live() {
    return live;
  }
}

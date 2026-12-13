package io.belac.larajava.feature;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

final class FeatureFlagsTest {

  @Test
  void resolvesCachesOverridesAndPurgesFeatureFlags() {
    AtomicInteger resolverCalls = new AtomicInteger();

    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing"))).build()) {
      app.run(
          () -> {
            Feature.define(
                "new-checkout",
                scope -> {
                  resolverCalls.incrementAndGet();
                  return "vip".equals(scope);
                });
            Feature.define("banner-variant", scope -> "v2-blue");

            // Resolves once and caches in store
            assertThat(Feature.active("new-checkout", "vip")).isTrue();
            assertThat(Feature.active("new-checkout", "vip")).isTrue();
            assertThat(resolverCalls.get()).isEqualTo(1);

            assertThat(Feature.inactive("new-checkout", "regular")).isTrue();
            assertThat(Feature.value("banner-variant")).isEqualTo("v2-blue");
            assertThat(Feature.active("banner-variant")).isTrue();

            // Scoped interaction & when()
            ScopedFeatureInteraction regular = Feature.forScope("regular");
            assertThat(regular.when("new-checkout", () -> "new", () -> "old")).isEqualTo("old");
            regular.activate("new-checkout");
            assertThat(regular.when("new-checkout", () -> "new", () -> "old")).isEqualTo("new");

            // Forget forces re-resolution
            regular.forget("new-checkout");
            assertThat(regular.active("new-checkout")).isFalse();

            // Purge clears every scope
            Feature.purge("new-checkout");
            Feature.active("new-checkout", "vip");
            assertThat(resolverCalls.get()).isEqualTo(4);
          });
    }
  }

  @Test
  void featureFakeIsolatesOverridesPerTest() {
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing"))).build()) {
      app.run(() -> Feature.define("beta", () -> false));

      try (FeatureFake fake = FeatureFake.on(app)) {
        fake.activate("beta");
        app.run(() -> assertThat(Feature.active("beta")).isTrue());
        fake.assertActive("beta");
        fake.deactivate("beta");
        fake.assertInactive("beta");
      }

      app.run(() -> assertThat(Feature.inactive("beta")).isTrue());
    }
  }
}

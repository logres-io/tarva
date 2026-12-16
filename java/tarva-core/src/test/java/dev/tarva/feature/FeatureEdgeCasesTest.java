package dev.tarva.feature;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

final class FeatureEdgeCasesTest {

  @Test
  void supportsTypedValuesTruthyFalsySemanticsAndDefineForScope() {
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing"))).build()) {
      app.run(() -> {
        // Typed values: String, Integer, Map, Boolean, empty string, "false", null
        Feature.define("tier-limit", scope -> 250);
        Feature.define("theme-config", scope -> Map.of("color", "indigo", "dense", true));
        Feature.define("empty-str", scope -> "");
        Feature.define("false-str", scope -> "false");
        Feature.define("null-val", scope -> null);
        Feature.defineFor("enterprise-only", FeatureScope.class, s -> s.featureScopeKey().startsWith("ent:"));

        assertThat(Feature.value("tier-limit")).isEqualTo(250);
        assertThat(Feature.active("tier-limit")).isTrue();
        assertThat(Feature.value("theme-config")).isEqualTo(Map.of("color", "indigo", "dense", true));
        assertThat(Feature.active("theme-config")).isTrue();

        // Falsy values evaluate as inactive
        assertThat(Feature.active("empty-str")).isFalse();
        assertThat(Feature.inactive("empty-str")).isTrue();
        assertThat(Feature.active("false-str")).isFalse();
        assertThat(Feature.active("null-val")).isFalse();

        // Undefined feature defaults to Boolean.FALSE / inactive
        assertThat(Feature.value("not-defined")).isEqualTo(Boolean.FALSE);
        assertThat(Feature.inactive("not-defined")).isTrue();

        // Custom FeatureScope + defineFor
        FeatureScope enterprise = () -> "ent:acme";
        FeatureScope starter = () -> "free:bob";
        assertThat(Feature.active("enterprise-only", enterprise)).isTrue();
        assertThat(Feature.active("enterprise-only", starter)).isFalse();
        assertThat(Feature.active("enterprise-only", "wrong-type")).isFalse();

        // Activating with a typed override value
        Feature.activate("tier-limit", enterprise, 1000);
        assertThat(Feature.value("tier-limit", enterprise)).isEqualTo(1000);
        assertThat(Feature.value("tier-limit", starter)).isEqualTo(250);
      });
    }
  }

  @Test
  void purgeForgetAndWhenExecuteLazilyAndRespectScopeBoundaries() {
    AtomicInteger callsA = new AtomicInteger();
    AtomicInteger callsB = new AtomicInteger();
    AtomicInteger activeBranchCalls = new AtomicInteger();
    AtomicInteger inactiveBranchCalls = new AtomicInteger();

    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing"))).build()) {
      app.run(() -> {
        Feature.define("feat-a", scope -> {
          callsA.incrementAndGet();
          return "u1".equals(scope);
        });
        Feature.define("feat-b", scope -> {
          callsB.incrementAndGet();
          return true;
        });

        // Prime cache for u1 and u2
        assertThat(Feature.active("feat-a", "u1")).isTrue();
        assertThat(Feature.active("feat-a", "u2")).isFalse();
        assertThat(Feature.active("feat-b", "u1")).isTrue();
        assertThat(callsA.get()).isEqualTo(2);
        assertThat(callsB.get()).isEqualTo(1);

        // forget() clears only the targeted (feature, scope) pair
        Feature.forget("feat-a", "u1");
        Feature.active("feat-a", "u1");
        Feature.active("feat-a", "u2");
        assertThat(callsA.get()).isEqualTo(3);

        // purge("feat-a") clears all scopes of feat-a without touching feat-b
        Feature.purge("feat-a");
        Feature.active("feat-a", "u1");
        Feature.active("feat-a", "u2");
        Feature.active("feat-b", "u1");
        assertThat(callsA.get()).isEqualTo(5);
        assertThat(callsB.get()).isEqualTo(1);

        // purge() with no args clears EVERY feature across EVERY scope
        Feature.purge();
        Feature.active("feat-a", "u1");
        Feature.active("feat-b", "u1");
        assertThat(callsA.get()).isEqualTo(6);
        assertThat(callsB.get()).isEqualTo(2);

        // when() lazily evaluates ONLY the matching branch (both global and scoped)
        String scopedActive = Feature.when(
            "feat-a",
            "u1",
            () -> {
              activeBranchCalls.incrementAndGet();
              return "on";
            },
            () -> {
              inactiveBranchCalls.incrementAndGet();
              return "off";
            });
        assertThat(scopedActive).isEqualTo("on");
        assertThat(activeBranchCalls.get()).isEqualTo(1);
        assertThat(inactiveBranchCalls.get()).isZero();

        String globalInactive = Feature.when(
            "feat-a",
            () -> {
              activeBranchCalls.incrementAndGet();
              return "on";
            },
            () -> {
              inactiveBranchCalls.incrementAndGet();
              return "off";
            });
        assertThat(globalInactive).isEqualTo("off");
        assertThat(activeBranchCalls.get()).isEqualTo(1);
        assertThat(inactiveBranchCalls.get()).isEqualTo(1);
      });
    }
  }
}

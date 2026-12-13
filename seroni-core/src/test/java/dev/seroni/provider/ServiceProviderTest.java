package dev.seroni.provider;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.config.Env;
import dev.seroni.foundation.Application;
import dev.seroni.testing.TestClient;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class ServiceProviderTest {

  @Test
  void runsProviderRegisterThenBootInOrder() {
    List<String> lifecycle = new ArrayList<>();
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withProvider(new SampleBillingProvider(lifecycle))
            .build()) {
      assertThat(lifecycle).containsExactly("register", "boot:stripe-live");
      var res = TestClient.of(app).get("/billing/status");
      res.assertOk();
      assertThat(res.text()).isEqualTo("stripe-live");
    }
  }
}

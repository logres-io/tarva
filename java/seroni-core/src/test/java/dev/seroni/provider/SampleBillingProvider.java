package dev.seroni.provider;

import dev.seroni.foundation.Application;
import dev.seroni.foundation.ApplicationBuilder;
import dev.seroni.foundation.ServiceKey;
import dev.seroni.http.Response;
import java.util.List;

final class SampleBillingProvider implements ServiceProvider {

  static final ServiceKey<String> BILLING_KEY = ServiceKey.create("billing");

  private final List<String> lifecycle;

  SampleBillingProvider(List<String> lifecycle) {
    this.lifecycle = lifecycle;
  }

  @Override
  public void register(ApplicationBuilder builder) {
    lifecycle.add("register");
    builder.withServices(BILLING_KEY, ctx -> "stripe-live");
    builder.withRouting(r -> r.get("/billing/status", req -> Response.text(BILLING_KEY.get())));
  }

  @Override
  public void boot(Application app) {
    lifecycle.add("boot:" + BILLING_KEY.get());
  }
}

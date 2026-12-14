package dev.seroni.oidc;

import dev.seroni.foundation.Application;
import java.util.concurrent.ConcurrentHashMap;

/// Test fake for Enterprise OIDC flows (`OidcFake.on(app)`), allowing deterministic offline B2B
/// Entra / FlowCatalyst / Okta login tests without external HTTP calls.
public final class OidcFake implements AutoCloseable {

  private final OidcManager manager;
  private final ConcurrentHashMap<String, OidcIdentity> responses = new ConcurrentHashMap<>();

  private OidcFake(OidcManager manager) {
    this.manager = manager;
    manager.installFake(this);
  }

  public static OidcFake on(Application app) {
    OidcManager[] holder = new OidcManager[1];
    app.run(() -> holder[0] = OidcManager.KEY.get());
    return new OidcFake(holder[0]);
  }

  public OidcFake respond(String providerCode, OidcIdentity identity) {
    responses.put(providerCode, identity);
    return this;
  }

  OidcIdentity resolve(String providerCode) {
    OidcIdentity id = responses.get(providerCode);
    if (id == null) {
      throw new OidcException("no fake OIDC identity configured for provider '" + providerCode + "'");
    }
    return id;
  }

  @Override
  public void close() {
    manager.installFake(null);
  }
}

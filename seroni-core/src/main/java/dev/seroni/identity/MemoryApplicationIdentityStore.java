package dev.seroni.identity;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// In-memory [ApplicationIdentityStore] for tests and single-node setups.
public final class MemoryApplicationIdentityStore implements ApplicationIdentityStore {

  private final ConcurrentHashMap<String, ApplicationPrincipal> byId = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, String> idByClientId = new ConcurrentHashMap<>();

  @Override
  public void save(ApplicationPrincipal principal) {
    byId.put(principal.principalId(), principal);
    idByClientId.put(principal.clientId(), principal.principalId());
  }

  @Override
  public @Nullable ApplicationPrincipal findById(String id) {
    return byId.get(id);
  }

  @Override
  public @Nullable ApplicationPrincipal findByClientId(String clientId) {
    String id = idByClientId.get(clientId);
    return id == null ? null : byId.get(id);
  }

  @Override
  public List<ApplicationPrincipal> findByTenant(@Nullable String tenantId) {
    List<ApplicationPrincipal> out = new ArrayList<>();
    for (ApplicationPrincipal p : byId.values()) {
      if (Objects.equals(p.tenantId(), tenantId)) {
        out.add(p);
      }
    }
    return List.copyOf(out);
  }

  @Override
  public void delete(String id) {
    ApplicationPrincipal removed = byId.remove(id);
    if (removed != null) {
      idByClientId.remove(removed.clientId());
    }
  }
}

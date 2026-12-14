package dev.seroni.identity;

import java.util.List;
import org.jspecify.annotations.Nullable;

/// Persistence SPI for [ApplicationPrincipal]s.
public interface ApplicationIdentityStore {

  void save(ApplicationPrincipal principal);

  @Nullable ApplicationPrincipal findById(String id);

  @Nullable ApplicationPrincipal findByClientId(String clientId);

  List<ApplicationPrincipal> findByTenant(@Nullable String tenantId);

  void delete(String id);
}

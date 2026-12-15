package dev.tarva.passport;

import dev.tarva.ValueBased;

/// Returned once when creating a Personal Access Token (`tarva_pat_<id>_<secret>`).
@ValueBased
public record IssuedPersonalAccessToken(
    PersonalAccessTokenRecord token,
    String plainTextToken) {}

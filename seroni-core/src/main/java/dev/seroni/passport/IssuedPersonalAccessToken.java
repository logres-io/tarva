package dev.seroni.passport;

import dev.seroni.ValueBased;

/// Returned once when creating a Personal Access Token (`seroni_pat_<id>_<secret>`).
@ValueBased
public record IssuedPersonalAccessToken(
    PersonalAccessTokenRecord token,
    String plainTextToken) {}

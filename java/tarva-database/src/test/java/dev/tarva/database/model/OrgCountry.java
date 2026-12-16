package dev.tarva.database.model;

import java.util.List;
import org.jspecify.annotations.Nullable;

@Model(table = "org_countries")
public record OrgCountry(
    long id,
    String name,
    @HasManyThrough(through = OrgTeam.class, firstKey = "country_id", secondKey = "team_id")
        @Nullable List<OrgDeployment> deployments,
    @HasOneThrough(through = OrgTeam.class, firstKey = "country_id", secondKey = "team_id")
        @Nullable OrgDeployment firstDeployment,
    @Count("deployments") @Nullable Integer deploymentsCount,
    @Sum(relation = "deployments", column = "duration_ms") @Nullable Long totalDurationMs,
    @Exists("deployments") @Nullable Boolean hasDeployments) {}

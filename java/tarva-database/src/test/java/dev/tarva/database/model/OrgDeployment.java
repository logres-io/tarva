package dev.tarva.database.model;

@Model(table = "org_deployments")
public record OrgDeployment(long id, long teamId, String sha, long durationMs) {}

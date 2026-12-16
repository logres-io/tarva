package dev.tarva.database.model;

@Model(table = "org_teams")
public record OrgTeam(long id, long countryId, String name) {}

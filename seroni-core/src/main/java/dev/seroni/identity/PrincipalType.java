package dev.seroni.identity;

/// Kind of authenticated actor: B2C customer, B2B federated workforce user, or M2M application
/// identity.
public enum PrincipalType {
  CUSTOMER,
  WORKFORCE,
  APPLICATION
}

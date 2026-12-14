package dev.seroni.database.query;

/// Vector similarity distance metric for pgvector nearest-neighbor queries.
public enum VectorMetric {
  /// Cosine distance (`<=>`).
  COSINE("<=>"),
  /// Euclidean / L2 distance (`<->`).
  L2("<->"),
  /// Negative inner product (`<#>`).
  INNER_PRODUCT("<#>");

  private final String pgOperator;

  VectorMetric(String pgOperator) {
    this.pgOperator = pgOperator;
  }

  public String pgOperator() {
    return pgOperator;
  }
}

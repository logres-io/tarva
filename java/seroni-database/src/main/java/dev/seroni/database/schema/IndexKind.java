package dev.seroni.database.schema;

/// What an index is for; its suffix ends the default name.
enum IndexKind {
  PRIMARY("primary"),
  UNIQUE("unique"),
  INDEX("index"),
  FULLTEXT("fulltext");

  private final String suffix;

  IndexKind(String suffix) {
    this.suffix = suffix;
  }

  String suffix() {
    return suffix;
  }
}

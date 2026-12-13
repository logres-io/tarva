package dev.seroni.datastar;

/// The XML namespace of patched elements in Datastar 1.0. [#HTML] is the default.
public enum Namespace {
  HTML("html"),
  SVG("svg"),
  MATHML("mathml");

  private final String wire;

  Namespace(String wire) {
    this.wire = wire;
  }

  public String wire() {
    return wire;
  }
}

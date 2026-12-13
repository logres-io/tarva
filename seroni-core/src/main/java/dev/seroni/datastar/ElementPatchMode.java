package dev.seroni.datastar;

/// How patched elements are applied to the page in Datastar 1.0. [#OUTER] is the default.
public enum ElementPatchMode {
  OUTER("outer"),
  INNER("inner"),
  REPLACE("replace"),
  PREPEND("prepend"),
  APPEND("append"),
  BEFORE("before"),
  AFTER("after"),
  REMOVE("remove");

  private final String wire;

  ElementPatchMode(String wire) {
    this.wire = wire;
  }

  public String wire() {
    return wire;
  }
}

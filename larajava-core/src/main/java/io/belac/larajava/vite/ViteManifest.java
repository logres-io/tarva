package io.belac.larajava.vite;

import io.belac.larajava.json.Json;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/// A build manifest as last read from disk.
final class ViteManifest {

  private final Path path;
  private final FileTime modified;
  private final Map<String, ViteChunk> chunks;
  // A chunk names its stylesheets by their files rather than their chunks.
  private final Map<String, String> integrity;
  private final String hash;

  private ViteManifest(
      Path path,
      FileTime modified,
      Map<String, ViteChunk> chunks,
      Map<String, String> integrity,
      String hash) {
    this.path = path;
    this.modified = modified;
    this.chunks = chunks;
    this.integrity = integrity;
    this.hash = hash;
  }

  static ViteManifest read(Path path) {
    byte[] raw;
    FileTime modified;
    try {
      modified = Files.getLastModifiedTime(path);
      raw = Files.readAllBytes(path);
    } catch (IOException e) {
      throw new ViteException(
          "the Vite manifest can't be read: run `npm run build`, or `npm run dev` for the"
              + " development server (" + path + ")",
          e,
          true);
    }
    JsonNode root;
    try {
      root = Json.tree(raw);
    } catch (JacksonException e) {
      throw new ViteException(path + " isn't a Vite manifest: " + e.getOriginalMessage(), e);
    }
    if (!root.isObject()) {
      throw new ViteException(path + " isn't a Vite manifest: it is not a JSON object");
    }
    Map<String, ViteChunk> chunks = new HashMap<>();
    Map<String, String> integrity = new HashMap<>();
    for (Map.Entry<String, JsonNode> entry : root.properties()) {
      JsonNode node = entry.getValue();
      String file = node.path("file").asString("");
      String sri = node.path("integrity").asString("");
      chunks.put(entry.getKey(), new ViteChunk(file, strings(node.path("css")), strings(node.path("imports")), sri));
      if (!sri.isEmpty()) {
        integrity.put(file, sri);
      }
    }
    return new ViteManifest(path, modified, chunks, integrity, fnv64(raw));
  }

  private static List<String> strings(JsonNode array) {
    List<String> out = new ArrayList<>(array.size());
    for (JsonNode item : array) {
      out.add(item.asString(""));
    }
    return out;
  }

  /// FNV-1a 64 of the manifest's bytes as 16 hex digits, the same hash Laravel Go uses.
  private static String fnv64(byte[] raw) {
    long hash = 0xcbf29ce484222325L;
    for (byte b : raw) {
      hash ^= b & 0xff;
      hash *= 0x100000001b3L;
    }
    String hex = Long.toHexString(hash);
    return "0".repeat(16 - hex.length()) + hex;
  }

  boolean isCurrent(Path candidate) {
    try {
      return path.equals(candidate) && modified.equals(Files.getLastModifiedTime(candidate));
    } catch (IOException e) {
      return false;
    }
  }

  Path path() {
    return path;
  }

  Map<String, ViteChunk> chunks() {
    return chunks;
  }

  String integrity(String file) {
    return integrity.getOrDefault(file, "");
  }

  String hash() {
    return hash;
  }
}

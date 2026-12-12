package io.belac.larajava.vite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Response;
import io.belac.larajava.testing.TestClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ViteTest {

  private static final String MANIFEST = """
      {
        "resources/js/app.tsx": {
          "file": "assets/app-4f2a.js",
          "src": "resources/js/app.tsx",
          "isEntry": true,
          "imports": ["_vendor-9c1d.js"],
          "css": ["assets/app-77aa.css"]
        },
        "_vendor-9c1d.js": {
          "file": "assets/vendor-9c1d.js",
          "imports": ["_runtime-11.js"],
          "css": ["assets/vendor-01.css"]
        },
        "_runtime-11.js": { "file": "assets/runtime-11.js" },
        "resources/js/pages/Welcome.tsx": {
          "file": "assets/Welcome-ab12.js",
          "isDynamicEntry": true,
          "imports": ["_vendor-9c1d.js", "resources/js/app.tsx"]
        },
        "resources/css/app.css": { "file": "assets/app-55.css", "isEntry": true },
        "resources/images/logo.png": { "file": "assets/logo-e1.png" }
      }
      """;

  private static Path build(Path publicDir, String manifest) throws Exception {
    Path file = publicDir.resolve("build/.vite/manifest.json");
    Files.createDirectories(file.getParent());
    Files.writeString(file, manifest);
    return file;
  }

  @Test
  void rendersStylesheetsThenPreloadsThenScriptsFromTheBuildManifest(@TempDir Path dir)
      throws Exception {
    build(dir, MANIFEST);
    Vite vite = Vite.of(dir);

    assertThat(vite.hotUrl()).isNull();
    assertThat(vite.reactRefresh().value()).isEmpty();
    // Imported stylesheets come before the entry's own, and nothing is repeated: the page
    // chunk imports the vendor chunk and the entry, which are already there.
    assertThat(vite.tags("resources/js/app.tsx", "resources/js/pages/Welcome.tsx").value())
        .isEqualTo(String.join("\n",
            "<link rel=\"stylesheet\" href=\"/build/assets/vendor-01.css\">",
            "<link rel=\"stylesheet\" href=\"/build/assets/app-77aa.css\">",
            "<link rel=\"modulepreload\" href=\"/build/assets/vendor-9c1d.js\">",
            "<link rel=\"modulepreload\" href=\"/build/assets/runtime-11.js\">",
            "<script type=\"module\" src=\"/build/assets/app-4f2a.js\"></script>",
            "<script type=\"module\" src=\"/build/assets/Welcome-ab12.js\"></script>"));
    assertThat(vite.tags("resources/css/app.css").value())
        .isEqualTo("<link rel=\"stylesheet\" href=\"/build/assets/app-55.css\">");
    assertThat(vite.asset("/resources/images/logo.png")).isEqualTo("/build/assets/logo-e1.png");
  }

  @Test
  void namesTheEntryAndTheManifestWhenAnEntryWasNotBuilt(@TempDir Path dir) throws Exception {
    Path manifest = build(dir, MANIFEST);
    Vite vite = Vite.of(dir);

    assertThatThrownBy(() -> vite.tags("resources/js/admin.tsx"))
        .isInstanceOf(ViteException.class)
        .hasMessageContaining("resources/js/admin.tsx isn't in the manifest " + manifest)
        .hasMessageContaining("add it to the plugin's input and build again");
    assertThatThrownBy(() -> vite.asset("resources/images/none.png"))
        .isInstanceOf(ViteException.class)
        .hasMessageContaining("add it to the plugin's assets");
  }

  @Test
  void saysHowToMakeTheManifestWhenThereIsNoBuild(@TempDir Path dir) {
    Vite vite = Vite.of(dir);

    assertThatThrownBy(() -> vite.tags("resources/js/app.tsx"))
        .isInstanceOf(ViteException.class)
        .hasMessageContaining("run `npm run build`, or `npm run dev`");
    assertThatThrownBy(vite::manifestHash).isInstanceOf(ViteException.class);
    assertThat(vite.version()).isEmpty();
  }

  @Test
  void rejectsAFileThatIsNotAManifest(@TempDir Path dir) throws Exception {
    build(dir, "[1, 2");
    assertThatThrownBy(() -> Vite.of(dir).manifestHash())
        .isInstanceOf(ViteException.class)
        .hasMessageContaining("isn't a Vite manifest");
    build(dir, "[1, 2]");
    assertThatThrownBy(() -> Vite.of(dir).manifestHash())
        .isInstanceOf(ViteException.class)
        .hasMessageContaining("not a JSON object");
  }

  @Test
  void loadsEntriesFromTheDevelopmentServerWhileItRuns(@TempDir Path dir) throws Exception {
    build(dir, MANIFEST);
    Files.writeString(dir.resolve("hot"), "http://localhost:5173/\n");
    Vite vite = Vite.of(dir);

    assertThat(vite.hotUrl()).isEqualTo("http://localhost:5173");
    assertThat(vite.tags("resources/css/app.css", "resources/js/app.tsx").value())
        .isEqualTo(String.join("\n",
            "<script type=\"module\" src=\"http://localhost:5173/@vite/client\"></script>",
            "<link rel=\"stylesheet\" href=\"http://localhost:5173/resources/css/app.css\">",
            "<script type=\"module\" src=\"http://localhost:5173/resources/js/app.tsx\"></script>"));
    assertThat(vite.asset("resources/images/logo.png"))
        .isEqualTo("http://localhost:5173/resources/images/logo.png");
    assertThat(vite.reactRefresh().value())
        .startsWith("<script type=\"module\">\nimport RefreshRuntime from"
            + " 'http://localhost:5173/@react-refresh'\n")
        .contains("window.__vite_plugin_react_preamble_installed__ = true")
        .endsWith("</script>");

    // The server stopped: the build answers again.
    Files.delete(dir.resolve("hot"));
    assertThat(vite.tags("resources/css/app.css").value()).contains("/build/assets/app-55.css");
  }

  @Test
  void hashesTheManifestAsLaravelGoDoesAndReadsItAgainWhenItChanges(@TempDir Path dir)
      throws Exception {
    Path manifest = build(dir, "{}");
    Vite vite = Vite.of(dir);
    // FNV-1a 64 of the bytes "{}".
    assertThat(vite.manifestHash()).isEqualTo("08f44b07b5901a25");
    assertThat(vite.version()).isEqualTo("08f44b07b5901a25");

    Files.writeString(manifest, "a");
    Files.setLastModifiedTime(manifest, FileTime.from(Instant.parse("2030-01-01T00:00:00Z")));
    assertThatThrownBy(vite::manifestHash).hasMessageContaining("isn't a Vite manifest");

    Files.writeString(manifest, MANIFEST);
    Files.setLastModifiedTime(manifest, FileTime.from(Instant.parse("2031-01-01T00:00:00Z")));
    assertThat(vite.manifestHash()).hasSize(16).isNotEqualTo("08f44b07b5901a25");
  }

  @Test
  void aCachedViteKeepsItsFirstReadOfTheHotFileAndTheManifest(@TempDir Path dir)
      throws Exception {
    Path manifest = build(dir, "{}");
    Vite vite = Vite.of(dir).withCache(true);
    assertThat(vite.manifestHash()).isEqualTo("08f44b07b5901a25");
    assertThat(vite.hotUrl()).isNull();

    Files.writeString(manifest, MANIFEST);
    Files.setLastModifiedTime(manifest, FileTime.from(Instant.parse("2030-01-01T00:00:00Z")));
    Files.writeString(dir.resolve("hot"), "http://localhost:5173");
    assertThat(vite.manifestHash()).isEqualTo("08f44b07b5901a25");
    assertThat(vite.hotUrl()).isNull();
  }

  @Test
  void readsThePluginManifestAndABuildDirectoryOfAnotherName(@TempDir Path dir)
      throws Exception {
    Files.createDirectories(dir.resolve("dist"));
    Files.writeString(dir.resolve("dist/manifest.json"),
        "{\"resources/js/app.ts\": {\"file\": \"app.js\", \"integrity\": \"sha384-abc\","
            + " \"css\": [\"app.css\"]}, \"resources/css/x.css\": {\"file\": \"app.css\","
            + " \"integrity\": \"sha384-css\"}}");

    assertThat(Vite.of(dir).withBuildDir("/dist/").tags("resources/js/app.ts").value())
        .isEqualTo(String.join("\n",
            "<link rel=\"stylesheet\" href=\"/dist/app.css\" integrity=\"sha384-css\">",
            "<script type=\"module\" src=\"/dist/app.js\" integrity=\"sha384-abc\"></script>"));

    // Built straight into the public directory: one leading slash, never two.
    Files.writeString(dir.resolve("manifest.json"), "{\"a.ts\": {\"file\": \"a.js\"}}");
    assertThat(Vite.of(dir).withBuildDir("").asset("a.ts")).isEqualTo("/a.js");
  }

  @Test
  void anApplicationHasAViteForItsPublicDirectoryAndPutsTheNonceOnEveryTag(@TempDir Path dir)
      throws Exception {
    build(dir, MANIFEST);
    try (Application app = Application.configure(Env.of(Map.of(
            "APP_ENV", "testing", "APP_PUBLIC_DIR", dir.toString())))
        .withRouting(r -> {
          r.get("/tags", request -> {
            Vite.withCspNonce("n0nce\"");
            return Response.html(Vite.current().tags("resources/css/app.css").value());
          });
          r.get("/plain", request ->
              Response.html(Vite.cspNonce() + Vite.current().tags("resources/css/app.css").value()));
        })
        .build()) {
      TestClient http = TestClient.of(app);
      assertThat(app.publicPath()).isEqualTo(dir);
      http.get("/tags").assertOk().assertSee(
          "<link rel=\"stylesheet\" href=\"/build/assets/app-55.css\" nonce=\"n0nce&quot;\">");
      // The nonce belongs to its request.
      assertThat(http.get("/plain").text())
          .isEqualTo("<link rel=\"stylesheet\" href=\"/build/assets/app-55.css\">");
    }
  }
}

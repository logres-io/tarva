---
title: Deployment
lead: Ship lean JVM jlink + AOT bundles, 7 MB GraalVM native images, Node uWebSockets.js containers, or 18 ms Bun AOT single binaries.
---

## Java 27: `jlink` + JDK 27 AOT Cache Bundle

`seroni build --bundle --aot` links a minimal ~54 MB custom JDK runtime containing only the modules your app uses, records a JDK 27 AOT cache (`app.aot`) via a training pass, and generates a tuned launcher script:

```sh
seroni build --bundle --aot
# Optional: save ~20 MB more idle Linux RAM (disables AOT cache ASLR)
seroni build --bundle --aot --fixed-aot-address
```

## Java 27: GraalVM Native Image (Plain & PGO)

Compile to a single native binary (~7 MB idle, ~29 MB peak under load) with automatic reachability metadata from `seroni-processor`:

```sh
GRAALVM_HOME=/path/to/graalvm-25 seroni build --native --pgo
```

## TypeScript: Bun AOT Single Executable

Compile your TypeScript application into a self-contained native binary (~18 ms cold start, ~8 MB idle footprint) with zero external runtime dependencies:

```sh
seroni build --target=bun-aot
./dist/myapp
```

## TypeScript: Node.js (`uWebSockets.js`) & Bun Bundle

```sh
seroni build --target=node   # Compiles ESM output to dist/ for Node.js
seroni build --target=bun    # Bundles to dist/main.js for Bun
```

:::tip Linux Memory Tuning (JVM)
Seroni's generated launcher automatically sets `MALLOC_ARENA_MAX=2`, `-XX:+UseSerialGC`, `-Xmx64m`, `-Xmn32m`, `-XX:+UseCompactObjectHeaders`, and `-XX:TrimNativeHeapInterval=1000` on Linux for ~60 MB idle RSS.
:::

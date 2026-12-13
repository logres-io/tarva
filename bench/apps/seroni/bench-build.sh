#!/bin/sh
# Builds one variant of the Seroni bench app into out/<variant>/. Each variant has its own
# copy of everything it runs from, so building or cleaning one never touches another.
# The bench*.json manifests call this; see docs/design/benchmarks.md.
#
#   bench-build.sh clean  <variant>
#   bench-build.sh jvm    <variant>   the jars
#   bench-build.sh aot    <variant>   the jars, and an AOT cache recorded from a training run
#   bench-build.sh native <variant>   a GraalVM native image (GRAALVM_HOME must name a GraalVM 25)
#   bench-build.sh docker-jvm|docker-aot|docker-native <variant>
#                                     the same three as a Linux image, seroni-bench:<variant>
#   bench-build.sh docker-native-pgo <variant>
#                                     the native image again, with profile-guided optimisation
#                                     and -march=native
set -eu

mode=$1
variant=$2
cd "$(dirname "$0")"
root=../../..
out=out/$variant
port=${HTTP_PORT:-8101}

gradle() {
  "$root/gradlew" -p "$root" --no-daemon --console=plain -q "$@"
}

# Every route the benchmark uses, the error paths included, then a few seconds of load on each,
# so that what the app loads, links and compiles under the benchmark is what gets recorded.
exercise() {
  sh ./exercise.sh "http://127.0.0.1:$port" "$root/bench/harness/scripts" \
    || { echo "the app did not start; see $out/train.log" >&2; return 1; }
}

case $mode in
  clean)
    gradle clean
    rm -rf "$out"
    ;;

  jvm | aot)
    gradle --no-build-cache :bench:apps:seroni:installDist
    mkdir -p "$out"
    rm -rf "$out/lib"
    cp -Rp build/install/seroni-bench/lib "$out/lib"
    if [ "$mode" = aot ]; then
      # One run under load; the JVM writes the cache when it stops (JEP 483, 514, 515).
      java --enable-native-access=ALL-UNNAMED -XX:+UseSerialGC -Xmx64m -XX:+UseCompactObjectHeaders -XX:AOTCacheOutput="$out/app.aot" -cp "$out/lib/*" app.Main serve \
        >"$out/train.log" 2>&1 &
      pid=$!
      trap 'kill $pid 2>/dev/null || true' EXIT
      exercise
      kill "$pid"
      wait "$pid" || true
      trap - EXIT
      [ -s "$out/app.aot" ] || { echo "no AOT cache was written; see $out/train.log" >&2; exit 1; }
    fi
    ;;

  bundle-aot)
    (cd "$root/cli" && go build -o "$PWD/../../bench/apps/seroni/out/.seroni-cli" ./cmd/seroni)
    out/.seroni-cli build --bundle --aot --out="$out" --exercise="$PWD/exercise.sh" --port="$port"
    rm -f out/.seroni-cli
    ;;

  native-pgo)
    : "${GRAALVM_HOME:?set GRAALVM_HOME to a GraalVM 25 with native-image}"
    (cd "$root/cli" && go build -o "$PWD/../../bench/apps/seroni/out/.seroni-cli" ./cmd/seroni)
    out/.seroni-cli build --native --pgo --out="$out" --exercise="$PWD/exercise.sh" --port="$port" --graalvm-home="$GRAALVM_HOME"
    rm -f out/.seroni-cli
    ;;

  native)
    : "${GRAALVM_HOME:?set GRAALVM_HOME to a GraalVM 25 with native-image}"
    # The newest GraalVM reads Java 25 class files, so this one variant is compiled to that level
    # (into build/release25); the source is the same.
    gradle --no-build-cache -Pseroni.release=25 :bench:apps:seroni:installDist
    mkdir -p "$out"
    "$GRAALVM_HOME/bin/native-image" --no-fallback \
      --initialize-at-run-time=io.netty.internal.tcnative,io.netty.handler.ssl,io.netty.handler.codec.quic,io.netty.handler.codec.http3 \
      -H:+UnlockExperimentalVMOptions -H:+SharedArenaSupport -H:ConfigurationFileDirectories=native \
      -H:-UnlockExperimentalVMOptions \
      -cp 'build/release25/install/seroni-bench/lib/*' \
      -o "$out/seroni-bench" app.Main >"$out/native-image.log" 2>&1 \
      || { tail -40 "$out/native-image.log" >&2; exit 1; }
    ;;

  docker-jvm | docker-aot)
    # The jars are the ones the Mac builds; only what depends on the platform is made in Linux.
    gradle --no-build-cache :bench:apps:seroni:installDist
    rm -rf "$out"
    mkdir -p "$out"
    cp -Rp build/install/seroni-bench/lib "$out/lib"
    # The class path is written out jar by jar: an AOT cache is good only for the class path it
    # was recorded with, in order, and the order `lib/*` expands in differs between file systems.
    (cd "$out" && printf -- '-cp\n%s\n' "$(ls lib/*.jar | sort | paste -sd: -)" >classpath.args)
    if [ "$mode" = docker-aot ]; then
      # An AOT cache is good only for the JDK build, the collector and the class path it was
      # recorded with, so it is recorded by the image's own JDK, on the CPUs the app will get.
      pg=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' seroni-bench-pg)
      docker rm -f lb-train >/dev/null 2>&1 || true
      docker run -d --name lb-train --network host --cpuset-cpus "${APP_CPUS:-0-3}" \
        -v "$PWD/$out:/app" -w /app \
        -e APP_ENV=production -e APP_DEBUG=false -e HTTP_HOST=0.0.0.0 -e HTTP_PORT="$port" \
        -e DATABASE_URL="postgres://postgres@$pg:5432/${DATABASE_URL##*/}" -e DB_MAX_CONNECTIONS="${DB_MAX_CONNECTIONS:-16}" \
        -e BENCH_DB_BACKEND="${BENCH_DB_BACKEND:-}" \
        eclipse-temurin:27-jdk java --enable-native-access=ALL-UNNAMED -XX:+UseSerialGC -Xmx64m -XX:+UseCompactObjectHeaders \
        -XX:AOTCacheOutput=app.aot @classpath.args app.Main serve >/dev/null
      trap 'docker logs lb-train >"$out/train.log" 2>&1; docker rm -f lb-train >/dev/null 2>&1 || true' EXIT
      # Driven from inside the VM, on the load generator's CPUs, as the benchmark drives it.
      docker run --rm --network host --cpuset-cpus "${LOAD_CPUS:-4-7}" \
        -v "$PWD/exercise.sh:/exercise.sh:ro" -v "$PWD/$root/bench/harness/scripts:/scripts:ro" \
        seroni-bench-tools sh /exercise.sh "http://127.0.0.1:$port" /scripts \
        || { echo "the app did not start; see $out/train.log" >&2; exit 1; }
      docker stop -t 60 lb-train >/dev/null
      docker logs lb-train >"$out/train.log" 2>&1 || true
      docker rm -f lb-train >/dev/null 2>&1 || true
      trap - EXIT
      [ -s "$out/app.aot" ] || { echo "no AOT cache was written; see $out/train.log" >&2; exit 1; }
      rm -f "$out/train.log"
    fi
    docker build -q -t "seroni-bench:$variant" -f - "$out" >/dev/null <<'DOCKERFILE'
FROM eclipse-temurin:27-jdk
WORKDIR /app
COPY . .
DOCKERFILE
    ;;

  docker-native | docker-native-pgo)
    # Compiled inside Oracle GraalVM's Linux image from the jars the Mac builds at Java 25
    # class-file level; the result runs on a plain Debian image.
    gradle --no-build-cache -Pseroni.release=25 :bench:apps:seroni:installDist
    rm -rf "$out"
    mkdir -p "$out"
    cp -Rp build/release25/install/seroni-bench/lib "$out/lib"
    cp -Rp native "$out/native"
    # native_build <image tag> <extra native-image flags>
    native_build() {
      docker build --no-cache --progress=plain --build-arg "EXTRA=$2" -t "$1" -f - "$out" >"$out/native-image.log" 2>&1 <<'DOCKERFILE' \
        || { tail -40 "$out/native-image.log" >&2; exit 1; }
FROM container-registry.oracle.com/graalvm/native-image:25 AS build
ARG EXTRA=""
WORKDIR /w
COPY . .
RUN native-image --no-fallback \
      --initialize-at-run-time=io.netty.internal.tcnative,io.netty.handler.ssl,io.netty.handler.codec.quic,io.netty.handler.codec.http3 \
      -H:+UnlockExperimentalVMOptions -H:+SharedArenaSupport -H:ConfigurationFileDirectories=native \
      -H:-UnlockExperimentalVMOptions \
      $EXTRA -cp 'lib/*' -o seroni-bench app.Main
FROM debian:bookworm-slim
WORKDIR /app
COPY --from=build /w/seroni-bench /app/seroni-bench
DOCKERFILE
    }
    if [ "$mode" = docker-native-pgo ]; then
      # Profile-guided: an instrumented binary serves the benchmark's routes on the app's CPUs
      # and writes default.iprof when it stops; the real build reads it. -march=native lets the
      # compiler use every instruction this machine has, so the binary is for this machine only.
      native_build "seroni-bench:$variant-instrumented" "--pgo-instrument"
      pg=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' seroni-bench-pg)
      docker rm -f lb-train >/dev/null 2>&1 || true
      docker run -d --name lb-train --network host --cpuset-cpus "${APP_CPUS:-0-3}" -w /app \
        -e APP_ENV=production -e APP_DEBUG=false -e HTTP_HOST=0.0.0.0 -e HTTP_PORT="$port" \
        -e DATABASE_URL="postgres://postgres@$pg:5432/${DATABASE_URL##*/}" -e DB_MAX_CONNECTIONS="${DB_MAX_CONNECTIONS:-16}" \
        "seroni-bench:$variant-instrumented" /app/seroni-bench -Xmx64m serve >/dev/null
      trap 'docker logs lb-train >"$out/train.log" 2>&1; docker rm -f lb-train >/dev/null 2>&1 || true' EXIT
      docker run --rm --network host --cpuset-cpus "${LOAD_CPUS:-4-7}" \
        -v "$PWD/exercise.sh:/exercise.sh:ro" -v "$PWD/$root/bench/harness/scripts:/scripts:ro" \
        seroni-bench-tools sh /exercise.sh "http://127.0.0.1:$port" /scripts \
        || { echo "the instrumented app did not start; see $out/train.log" >&2; exit 1; }
      docker stop -t 60 lb-train >/dev/null
      docker cp lb-train:/app/default.iprof "$out/default.iprof" >/dev/null \
        || { echo "no profile was written; see $out/train.log" >&2; exit 1; }
      docker rm -f lb-train >/dev/null 2>&1 || true
      trap - EXIT
      native_build "seroni-bench:$variant" "--pgo=default.iprof -march=native"
      docker rmi "seroni-bench:$variant-instrumented" >/dev/null 2>&1 || true
    else
      native_build "seroni-bench:$variant" ""
    fi
    # Keep only the binary beside the image, so the package size is the binary's.
    id=$(docker create "seroni-bench:$variant")
    docker cp "$id:/app/seroni-bench" "$out/seroni-bench" >/dev/null
    docker rm "$id" >/dev/null
    rm -rf "$out/lib" "$out/native" "$out/default.iprof"
    ;;

  *)
    echo "usage: bench-build.sh clean|jvm|aot|native|docker-jvm|docker-aot|docker-native|docker-native-pgo <variant>" >&2
    exit 2
    ;;
esac

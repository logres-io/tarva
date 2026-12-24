# Compiles blood/apps/posts on Linux and copies the binary onto a plain Debian image. Debian 13
# for its Clang 19: Blood 0.0.20 emits an LLVM intrinsic undeclared, which Clang 16 refuses.
FROM debian:trixie-slim AS build
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates clang curl git libc6-dev lld
ARG BLOOD_VERSION=0.0.22
# The installer checks the archive against the release's SHA-256 sums.
RUN curl -fsSL -o /tmp/install.sh "https://raw.githubusercontent.com/anomalyco/blood/v${BLOOD_VERSION}/tools/install/install.sh" \
 && sh /tmp/install.sh --version "$BLOOD_VERSION"
ENV PATH=/root/.blood/bin:$PATH
WORKDIR /src
COPY . .
RUN blood pkg fetch && blood build --release posts.main -o /posts

FROM debian:trixie-slim
WORKDIR /app
COPY --from=build /posts /app/posts
CMD ["/app/posts"]

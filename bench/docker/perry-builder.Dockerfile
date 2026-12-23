# The Perry TypeScript compiler and the C toolchain it links with.
FROM node:24-trixie-slim
ARG PERRY_VERSION=0.5.1665
RUN apt-get update \
 && apt-get install -y --no-install-recommends clang lld gcc g++ libc6-dev binutils ca-certificates \
 && rm -rf /var/lib/apt/lists/*
RUN npm install -g "@perryts/perry@${PERRY_VERSION}"
ENV PERRY_NO_TELEMETRY=1
WORKDIR /work

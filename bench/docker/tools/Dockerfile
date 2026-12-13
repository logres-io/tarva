# The benchmark's helper image: wrk to generate load, curl to wait for an app, and a shell to
# read /proc. One container of it runs wrk on its own CPUs; another owns the PID namespace the
# apps join, so their threads can be counted without running anything on the apps' CPUs.
FROM debian:bookworm-slim
RUN apt-get update \
 && apt-get install -y --no-install-recommends wrk curl ca-certificates procps \
 && rm -rf /var/lib/apt/lists/*

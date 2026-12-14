(() => {
  const mounts = document.querySelectorAll("[data-bench-chart]");
  if (mounts.length === 0) return;

  const base = document.body.dataset.base || "./";
  const fmt = (n) => Number(n).toLocaleString("en-US");

  const FAMILY_CLASS = {
    "seroni-native": "fam-seroni-native",
    "seroni-jvm": "fam-seroni-jvm",
    "seroni-ts": "fam-seroni-ts",
    "seroni-ts-node": "fam-seroni-ts-node",
    "laravel-rust": "fam-rust",
    "laravel-go": "fam-go",
    "laravel-php": "fam-php",
  };

  const FULL_LEGEND = [
    { cls: "fam-seroni-jvm", label: "Seroni Java JVM" },
    { cls: "fam-seroni-native", label: "Seroni Java Native PGO" },
    { cls: "fam-seroni-ts", label: "Seroni TS (Bun / AOT)*" },
    { cls: "fam-seroni-ts-node", label: "Seroni TS (Node uWS)*" },
    { cls: "fam-rust", label: "Laravel Rust" },
    { cls: "fam-go", label: "Laravel Go" },
    { cls: "fam-php", label: "Laravel PHP" },
  ];

  function legendHtml(items) {
    return `<div class="chart-legend">${items
      .map(
        (it) =>
          `<span class="legend-item"><span class="legend-dot ${it.cls}"></span>${it.label}</span>`,
      )
      .join("")}</div>`;
  }

  function renderThroughputChart(el, data, opts = {}) {
    let routeId = el.dataset.defaultRoute || "post";
    let mode = "warm"; // "warm" | "cold"
    let filter = "all"; // "all" | "seroni" | "linux4cpu"

    function draw() {
      const route = data.routes.find((r) => r.id === routeId) || data.routes[0];
      let rows = data.entries.slice();
      if (filter === "seroni") {
        rows = rows.filter((r) => r.family.startsWith("seroni-"));
      } else if (filter === "linux4cpu") {
        rows = rows.filter((r) => r.scope === "linux4cpu");
      }
      const val = (r) => (mode === "cold" ? r.metrics[route.id].cold : r.metrics[route.id].rps);
      rows.sort((a, b) => val(b) - val(a));
      const maxVal = Math.max(...rows.map(val), 1);

      const bars = rows
        .map((r) => {
          const m = r.metrics[route.id];
          const v = val(r);
          const pct = Math.max(2, (v / maxVal) * 100);
          const isSeroni = r.family.startsWith("seroni-");
          return `<div class="bchart-row${isSeroni ? " is-seroni" : ""}" title="${r.name} (${r.badge}): ${fmt(v)} req/s · p50 ${m.p50} · p99 ${m.p99} · ${m.memMb} MB peak">
            <div class="bchart-label">
              <span class="bchart-name">${opts.compact ? r.short : r.name}</span>
              <span class="bchart-sub">${r.badge} · ${m.p50} p50 · ${m.p99} p99 · ${m.memMb} MB</span>
            </div>
            <div class="bchart-track">
              <div class="bchart-bar ${FAMILY_CLASS[r.family]}" style="width:${pct.toFixed(1)}%"></div>
            </div>
            <div class="bchart-val"><strong>${fmt(v)}</strong><span>req/s</span></div>
          </div>`;
        })
        .join("");

      el.innerHTML = `
        <div class="chart-card">
          <div class="chart-header">
            <div>
              <div class="card-kicker">Seroni Java &amp; TypeScript vs Laravel Rust, Go &amp; PHP · PostgreSQL 18.6</div>
              <h3 class="chart-title">${route.label}</h3>
              <p class="chart-desc">${route.desc}</p>
            </div>
            <div class="chart-controls">
              <div class="seg-group" role="group" aria-label="Filter apps">
                <button class="seg-btn${filter === "all" ? " active" : ""}" data-filter="all" type="button">All (8)</button>
                <button class="seg-btn${filter === "seroni" ? " active" : ""}" data-filter="seroni" type="button">Seroni Only (5)</button>
                <button class="seg-btn${filter === "linux4cpu" ? " active" : ""}" data-filter="linux4cpu" type="button">4-CPU Linux Only</button>
              </div>
              <div class="seg-group" role="group" aria-label="Warm vs Cold">
                <button class="seg-btn${mode === "warm" ? " active" : ""}" data-mode="warm" type="button">Warm</button>
                <button class="seg-btn${mode === "cold" ? " active" : ""}" data-mode="cold" type="button">Cold Start</button>
              </div>
            </div>
          </div>

          <div class="route-pills" role="tablist">
            ${data.routes
              .map(
                (rt) =>
                  `<button class="route-pill${rt.id === routeId ? " active" : ""}" data-route="${rt.id}" type="button" role="tab" aria-selected="${rt.id === routeId}">${rt.short}</button>`,
              )
              .join("")}
          </div>

          <div class="bchart-list">${bars}</div>

          <div class="chart-footer">
            ${legendHtml(FULL_LEGEND)}
            <span class="chart-footnote">Higher is better · 0 errors · *TypeScript measured single-core (1 event loop)</span>
          </div>
        </div>`;

      el.querySelectorAll("[data-route]").forEach((b) =>
        b.addEventListener("click", () => {
          routeId = b.dataset.route;
          draw();
        }),
      );
      el.querySelectorAll("[data-mode]").forEach((b) =>
        b.addEventListener("click", () => {
          mode = b.dataset.mode;
          draw();
        }),
      );
      el.querySelectorAll("[data-filter]").forEach((b) =>
        b.addEventListener("click", () => {
          filter = b.dataset.filter;
          draw();
        }),
      );
    }

    draw();
  }

  function renderScatterChart(el, data) {
    let routeId = "post";

    function draw() {
      const route = data.routes.find((r) => r.id === routeId) || data.routes[0];
      const W = 680;
      const H = 330;
      const pad = { top: 24, right: 28, bottom: 48, left: 68 };
      const plotW = W - pad.left - pad.right;
      const plotH = H - pad.top - pad.bottom;

      const pts = data.entries.map((app) => ({
        app,
        xVal: app.metrics[route.id].memMb,
        yVal: app.metrics[route.id].rps,
      }));

      const minLog = Math.log10(10);
      const maxLog = Math.log10(800);
      const xPos = (mb) => pad.left + ((Math.log10(Math.max(10, mb)) - minLog) / (maxLog - minLog)) * plotW;

      const maxY = Math.max(...pts.map((p) => p.yVal)) * 1.14;
      const yPos = (rps) => pad.top + plotH - (rps / maxY) * plotH;

      const xTicks = [15, 30, 60, 120, 250, 500];
      const yTicks = [0, 0.25, 0.5, 0.75, 1].map((f) => Math.round((maxY * f) / 1000) * 1000);

      // Per-route non-overlapping label placements across all 8 entries
      const nudgesByRoute = {
        post: {
          "seroni-default-jvm": { dx: -11, dy: 4, anchor: "end" },
          "seroni-native-pgo":  { dx: 11, dy: 4 },
          "laravel-rust":       { dx: 11, dy: 4 },
          "laravel-go":         { dx: 11, dy: 4 },
          "seroni-ts-bun":      { dx: 11, dy: -6 },
          "seroni-ts-bun-aot":  { dx: 11, dy: 12 },
          "seroni-ts-node":     { dx: 0, dy: -13, anchor: "middle" },
          "laravel-php":        { dx: -11, dy: -8, anchor: "end" },
        },
        posts: {
          "seroni-default-jvm": { dx: -11, dy: 4, anchor: "end" },
          "laravel-rust":       { dx: 11, dy: -6 },
          "seroni-native-pgo":  { dx: 11, dy: 12 },
          "laravel-go":         { dx: 11, dy: -12 },
          "seroni-ts-bun-aot":  { dx: 11, dy: 4 },
          "seroni-ts-bun":      { dx: 11, dy: 18 },
          "seroni-ts-node":     { dx: 0, dy: -13, anchor: "middle" },
          "laravel-php":        { dx: -11, dy: -8, anchor: "end" },
        },
        json: {
          "seroni-default-jvm": { dx: -11, dy: 4, anchor: "end" },
          "laravel-rust":       { dx: 11, dy: -4 },
          "seroni-native-pgo":  { dx: 11, dy: 8 },
          "laravel-go":         { dx: -10, dy: -12, anchor: "start" },
          "seroni-ts-bun":      { dx: 11, dy: -12 },
          "seroni-ts-bun-aot":  { dx: -11, dy: 18, anchor: "start" },
          "seroni-ts-node":     { dx: 11, dy: 4 },
          "laravel-php":        { dx: -11, dy: -8, anchor: "end" },
        },
      };
      const nudges = nudgesByRoute[route.id] || nudgesByRoute.post;

      const svg = `<svg class="scatter-svg" viewBox="0 0 ${W} ${H}" role="img" aria-label="Throughput vs Peak Memory scatter plot">
        <defs>
          <linearGradient id="idealZone" x1="0" y1="0" x2="1" y2="1">
            <stop offset="0%" stop-color="var(--brand-primary)" stop-opacity="0.10" />
            <stop offset="100%" stop-color="var(--brand-primary)" stop-opacity="0.0" />
          </linearGradient>
        </defs>
        <rect x="${pad.left}" y="${pad.top}" width="${plotW * 0.42}" height="${plotH * 0.52}" rx="6" fill="url(#idealZone)" />
        <text x="${pad.left + 10}" y="${pad.top + 16}" class="svg-zone-label">IDEAL ZONE: HIGH THROUGHPUT · LOW RAM</text>

        ${yTicks
          .map((t) => {
            const y = yPos(t);
            return `<line x1="${pad.left}" y1="${y}" x2="${W - pad.right}" y2="${y}" class="svg-grid" />
                    <text x="${pad.left - 10}" y="${y + 4}" text-anchor="end" class="svg-axis">${t >= 1000 ? Math.round(t / 1000) + "k" : t}</text>`;
          })
          .join("")}

        ${xTicks
          .map((mb) => {
            const x = xPos(mb);
            return `<line x1="${x}" y1="${pad.top}" x2="${x}" y2="${pad.top + plotH}" class="svg-grid" />
                    <text x="${x}" y="${pad.top + plotH + 18}" text-anchor="middle" class="svg-axis">${mb} MB</text>`;
          })
          .join("")}

        <text x="${pad.left + plotW / 2}" y="${H - 6}" text-anchor="middle" class="svg-axis-title">Peak Memory Under Load (MB, log scale — lower is better ←)</text>
        <text x="16" y="${pad.top + plotH / 2}" text-anchor="middle" transform="rotate(-90 16 ${pad.top + plotH / 2})" class="svg-axis-title">Throughput (req/s ↑)</text>

        ${pts
          .map(({ app, xVal, yVal }) => {
            const cx = xPos(xVal);
            const cy = yPos(yVal);
            const n = nudges[app.id] || { dx: 10, dy: 4 };
            const isSeroni = app.family.startsWith("seroni-");
            return `<g class="scatter-pt ${FAMILY_CLASS[app.family]}" tabindex="0">
              <title>${app.name} (${app.badge}): ${fmt(yVal)} req/s at ${xVal} MB peak memory</title>
              <circle cx="${cx}" cy="${cy}" r="${isSeroni ? 7.5 : 6}" class="scatter-dot" />
              <text x="${cx + n.dx}" y="${cy + n.dy}" text-anchor="${n.anchor || "start"}" class="scatter-lbl${isSeroni ? " bold" : ""}">${app.short}</text>
            </g>`;
          })
          .join("")}
      </svg>`;

      el.innerHTML = `
        <div class="chart-card">
          <div class="chart-header">
            <div>
              <div class="card-kicker">Efficiency Frontier · Speed vs Memory</div>
              <h3 class="chart-title">Throughput vs Peak Memory (${route.short})</h3>
              <p class="chart-desc">Top-left is best: Seroni Native PGO leads in both speed and low memory (26 MB), Seroni Java Default JVM leads peak throughput, and Seroni TS Bun/AOT sit tightly in the 22–31 MB band on 1 core.</p>
            </div>
            <div class="seg-group">
              <button class="seg-btn${routeId === "post" ? " active" : ""}" data-sroute="post" type="button">1-Row PG</button>
              <button class="seg-btn${routeId === "posts" ? " active" : ""}" data-sroute="posts" type="button">15-Row PG</button>
              <button class="seg-btn${routeId === "json" ? " active" : ""}" data-sroute="json" type="button">Plain JSON</button>
            </div>
          </div>
          ${svg}
          <div class="chart-footer">
            ${legendHtml(FULL_LEGEND)}
            <span class="chart-footnote">Hover any point for exact figures · *TS single-core</span>
          </div>
        </div>`;

      el.querySelectorAll("[data-sroute]").forEach((b) =>
        b.addEventListener("click", () => {
          routeId = b.dataset.sroute;
          draw();
        }),
      );
    }

    draw();
  }

  function renderMemoryChart(el, data) {
    const rows = data.entries.slice().sort((a, b) => a.peakMb - b.peakMb);
    const maxMb = Math.max(...rows.map((r) => r.peakMb), 1);

    const bars = rows
      .map((r) => {
        const idlePct = Math.max(1.2, (r.idleMb / maxMb) * 100);
        const peakPct = Math.max(2, (r.peakMb / maxMb) * 100);
        return `<div class="bchart-row${r.family.startsWith("seroni-") ? " is-seroni" : ""}">
          <div class="bchart-label">
            <span class="bchart-name">${r.short}</span>
            <span class="bchart-sub">${r.badge}</span>
          </div>
          <div class="dual-tracks">
            <div class="bchart-track thin" title="Idle: ${r.idleMb} MB">
              <div class="bchart-bar ${FAMILY_CLASS[r.family]} bar-idle" style="width:${idlePct.toFixed(1)}%"></div>
            </div>
            <div class="bchart-track" title="Peak under load: ${r.peakMb} MB">
              <div class="bchart-bar ${FAMILY_CLASS[r.family]}" style="width:${peakPct.toFixed(1)}%"></div>
            </div>
          </div>
          <div class="bchart-val"><strong>${r.idleMb} / ${r.peakMb}</strong><span>MB idle/peak</span></div>
        </div>`;
      })
      .join("");

    el.innerHTML = `
      <div class="chart-card">
        <div class="chart-header">
          <div>
            <div class="card-kicker">Physical Memory Footprint · Lower Is Better</div>
            <h3 class="chart-title">Idle vs Peak Memory Under Load</h3>
            <p class="chart-desc">Seroni Native PGO (7 / 30 MB) and Seroni TS Bun AOT (8 / 30 MB) match Rust &amp; Go, while untuned Default JVM trades heap headroom for maximum throughput.</p>
          </div>
        </div>
        <div class="bchart-list">${bars}</div>
        <div class="chart-footer">
          <div class="chart-legend">
            <span class="legend-item"><span class="legend-dot fam-seroni-native bar-idle"></span>Top thin bar: Idle MB</span>
            <span class="legend-item"><span class="legend-dot fam-seroni-native"></span>Bottom bar: Peak MB</span>
          </div>
          <span class="chart-footnote">Lower is better</span>
        </div>
      </div>`;
  }

  function renderStartupChart(el, data) {
    const rows = data.entries.slice().sort((a, b) => a.startupMs - b.startupMs);
    const maxMs = Math.max(...rows.map((r) => r.startupMs), 1);

    const bars = rows
      .map((r) => {
        const pct = Math.max(3, (r.startupMs / maxMs) * 100);
        return `<div class="bchart-row${r.family.startsWith("seroni-") ? " is-seroni" : ""}">
          <div class="bchart-label">
            <span class="bchart-name">${r.short}</span>
            <span class="bchart-sub">${r.badge}</span>
          </div>
          <div class="bchart-track">
            <div class="bchart-bar ${FAMILY_CLASS[r.family]}" style="width:${pct.toFixed(1)}%"></div>
          </div>
          <div class="bchart-val"><strong>${r.startupMs}</strong><span>ms to 200</span></div>
        </div>`;
      })
      .join("");

    el.innerHTML = `
      <div class="chart-card">
        <div class="chart-header">
          <div>
            <div class="card-kicker">Time to First HTTP 200 · Lower Is Better</div>
            <h3 class="chart-title">Cold Start-Up Latency</h3>
            <p class="chart-desc">Seroni TS Bun AOT boots in 18 ms; Seroni Java Native PGO boots in 41 ms (matching Rust &amp; Go). Adding a JDK 27 AOT cache cuts Default JVM startup from 426 ms to ~160 ms.</p>
          </div>
        </div>
        <div class="bchart-list">${bars}</div>
        <div class="chart-footer">
          <span class="chart-footnote">Lower is better · median warm-disk launch</span>
        </div>
      </div>`;
  }

  fetch(`${base}assets/bench-data.json`)
    .then((r) => r.json())
    .then((data) => {
      mounts.forEach((el) => {
        const kind = el.dataset.benchChart;
        if (kind === "throughput") renderThroughputChart(el, data, { compact: el.dataset.compact === "true" });
        else if (kind === "scatter") renderScatterChart(el, data);
        else if (kind === "memory") renderMemoryChart(el, data);
        else if (kind === "startup") renderStartupChart(el, data);
      });
    })
    .catch((err) => console.error("Failed to load benchmark data", err));
})();

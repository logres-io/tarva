(() => {
  const mounts = document.querySelectorAll("[data-bench-chart]");
  if (mounts.length === 0) return;

  const base = document.body.dataset.base || "./";
  const benchV = document.body.dataset.benchV || "";
  const fmt = (n) => Number(n).toLocaleString("en-US");

  const FAMILY_CLASS = {
    "tarva-native": "fam-tarva-native",
    "tarva-jvm": "fam-tarva-jvm",
    "tarva-ts": "fam-tarva-ts",
    "tarva-ts-node": "fam-tarva-ts-node",
    "laravel-rust": "fam-rust",
    "laravel-go": "fam-go",
    "laravel-php": "fam-php",
    "seroni-java": "fam-seroni-java",
    "seroni-java-native": "fam-seroni-native",
    "seroni-go": "fam-seroni-go",
    "seroni-rust": "fam-seroni-rust",
    "seroni-ts-bun": "fam-seroni-ts-bun",
    "seroni-ts-node": "fam-seroni-ts-node",
  };

  const BASE_LEGEND = [
    { cls: "fam-tarva-jvm", label: "Tarva Java JVM" },
    { cls: "fam-tarva-native", label: "Tarva Java Native PGO" },
    { cls: "fam-tarva-ts", label: "Tarva TS (Bun AOT)" },
    { cls: "fam-tarva-ts-node", label: "Tarva TS (Node uWS)" },
    { cls: "fam-rust", label: "Laravel Rust" },
    { cls: "fam-go", label: "Laravel Go" },
  ];

  const SERONI_LEGEND = [
    { cls: "fam-seroni-java", label: "Seroni Java JVM" },
    { cls: "fam-seroni-native", label: "Seroni Java Native PGO" },
    { cls: "fam-seroni-go", label: "Seroni Go" },
    { cls: "fam-seroni-rust", label: "Seroni Rust" },
    { cls: "fam-seroni-ts-bun", label: "Seroni TS (Bun AOT)" },
    { cls: "fam-seroni-ts-node", label: "Seroni TS (Node uWS)" },
  ];

  // Shared reactive state across all charts on the page
  let activeArch = "arm64";
  let activeTier = "4";
  let showSeroni = false;
  const listeners = [];
  function notify() {
    listeners.forEach((fn) => fn());
  }
  function setArch(nextArch) {
    activeArch = nextArch;
    notify();
  }
  function setTier(nextTier) {
    activeTier = nextTier;
    notify();
  }
  function toggleSeroni() {
    showSeroni = !showSeroni;
    notify();
  }

  function archMeta(data) {
    const list = data.archs || [];
    return list.find((a) => a.id === activeArch) || list[0] || { id: "amd64", label: "x86_64 (Xeon)", short: "x86_64", chip: "Linux x86_64" };
  }

  function tierMap(data) {
    if (data.byArch && data.byArch[activeArch]) return data.byArch[activeArch];
    return data.byTier || {};
  }

  function visibleRows(data, tierId = activeTier) {
    const all = tierMap(data)[tierId] || [];
    return showSeroni ? all.slice() : all.filter((r) => r.group !== "seroni");
  }

  function activeLegend() {
    return showSeroni ? BASE_LEGEND.concat(SERONI_LEGEND) : BASE_LEGEND;
  }

  function archButtonsHtml(data) {
    const list = data.archs || [];
    if (list.length < 2) return "";
    return `<div class="seg-group" role="group" aria-label="CPU Architecture">
      ${list
        .map(
          (a) =>
            `<button class="seg-btn${a.id === activeArch ? " active" : ""}" data-arch="${a.id}" type="button">${a.label}</button>`,
        )
        .join("")}
    </div>`;
  }

  function tierButtonsHtml(data) {
    return `<div class="seg-group" role="group" aria-label="Pinned Linux CPUs">
      ${data.tiers
        .map(
          (t) =>
            `<button class="seg-btn${t.id === activeTier ? " active" : ""}" data-tier="${t.id}" type="button">${t.label}</button>`,
        )
        .join("")}
    </div>`;
  }

  function seroniToggleHtml() {
    return `<button class="seroni-toggle${showSeroni ? " active" : ""}" data-seroni-toggle type="button" aria-pressed="${showSeroni}">${showSeroni ? "✓ Seroni Shown" : "+ Compare Seroni"}</button>`;
  }

  function seroniCaveatHtml(data) {
    if (!showSeroni) return "";
    const arch = archMeta(data);
    return `<div class="seroni-caveat">
      <strong>Comparison caveats (Seroni vs Tarva / Laravel):</strong>
      Tarva and Laravel run with zero-overhead default middleware (no per-request correlation IDs, tracing hooks, or Prometheus histograms).
      <strong>Seroni runs with its production middleware stack enabled by default</strong> — correlation IDs, W3C <code>traceparent</code>, Prometheus HTTP/DB/pool metrics, health/drain guards, and JDBC/pgx statement instrumentation (only access log output set to <code>WARN</code>).
      All 12 frameworks ran on the same bare-metal GCP Local NVMe host (${arch.chip}, PostgreSQL 18.7 with <code>synchronous_commit=on</code>, <code>HTTP_WORKERS=auto</code> on TypeScript, <code>GOGC=400</code> on both Go variants).
    </div>`;
  }

  function bindSharedControls(el) {
    el.querySelectorAll("[data-arch]").forEach((b) =>
      b.addEventListener("click", () => setArch(b.dataset.arch)),
    );
    el.querySelectorAll("[data-tier]").forEach((b) =>
      b.addEventListener("click", () => setTier(b.dataset.tier)),
    );
    el.querySelectorAll("[data-seroni-toggle]").forEach((b) =>
      b.addEventListener("click", () => toggleSeroni()),
    );
  }

  function legendHtml(items) {
    return `<div class="chart-legend">${items
      .map(
        (it) =>
          `<span class="legend-item"><span class="legend-dot ${it.cls}"></span>${it.label}</span>`,
      )
      .join("")}</div>`;
  }

  function tierMeta(data) {
    return data.tiers.find((t) => t.id === activeTier) || data.tiers[0];
  }

  function renderThroughputChart(el, data, opts = {}) {
    let routeId = el.dataset.defaultRoute || "post";
    let filter = "all"; // "all" | "tarva"

    function draw() {
      const route = data.routes.find((r) => r.id === routeId) || data.routes[0];
      const tier = tierMeta(data);
      const baseVisible = visibleRows(data);
      let rows = baseVisible;
      if (filter === "tarva") {
        rows = rows.filter((r) => r.family.startsWith("tarva-"));
      }
      const val = (r) => r.metrics[route.id].rps;
      rows.sort((a, b) => val(b) - val(a));
      const maxVal = Math.max(...rows.map(val), 1);

      const bars = rows
        .map((r) => {
          const m = r.metrics[route.id];
          const v = val(r);
          const pct = Math.max(2, (v / maxVal) * 100);
          const isTarva = r.family.startsWith("tarva-");
          return `<div class="bchart-row${isTarva ? " is-tarva" : ""}" title="${r.name} (${tier.label}): ${fmt(v)} req/s · p50 ${m.p50} · p99 ${m.p99} · ${m.memMb} MB · ${m.cores} cores used">
            <div class="bchart-label">
              <span class="bchart-name">${opts.compact ? r.short : r.name}</span>
              <span class="bchart-sub">${m.p50} p50 · ${m.p99} p99 · ${m.memMb} MB · ${m.cores}c</span>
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
              <div class="card-kicker">${archMeta(data).chip} · Pinned to ${tier.label} (CPUs ${tier.cpus}) · PostgreSQL 18.7 (Local NVMe)</div>
              <h3 class="chart-title">${route.label}</h3>
              <p class="chart-desc">${route.desc}</p>
            </div>
            <div class="chart-controls">
              ${archButtonsHtml(data)}
              ${tierButtonsHtml(data)}
              <div class="seg-group" role="group" aria-label="Filter apps">
                <button class="seg-btn${filter === "all" ? " active" : ""}" data-filter="all" type="button">All (${baseVisible.length})</button>
                <button class="seg-btn${filter === "tarva" ? " active" : ""}" data-filter="tarva" type="button">Tarva Only</button>
              </div>
              ${seroniToggleHtml()}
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
          ${seroniCaveatHtml(data)}

          <div class="chart-footer">
            ${legendHtml(activeLegend())}
            <span class="chart-footnote">Higher is better · 0 errors · ${baseVisible.length} variants in pinned Linux containers</span>
          </div>
        </div>`;

      bindSharedControls(el);
      el.querySelectorAll("[data-route]").forEach((b) =>
        b.addEventListener("click", () => {
          routeId = b.dataset.route;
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

    listeners.push(draw);
    draw();
  }

  function renderScatterChart(el, data) {
    let routeId = "post";

    function draw() {
      const route = data.routes.find((r) => r.id === routeId) || data.routes[0];
      const tier = tierMeta(data);
      const entries = visibleRows(data);
      const W = 680;
      const H = 350;
      const pad = { top: 24, right: 32, bottom: 48, left: 68 };
      const plotW = W - pad.left - pad.right;
      const plotH = H - pad.top - pad.bottom;

      const pts = entries.map((app) => ({
        app,
        xVal: app.metrics[route.id].memMb,
        yVal: app.metrics[route.id].rps,
      }));

      const minMb = showSeroni ? 3 : 8;
      const maxMb = 900;
      const minLog = Math.log10(minMb);
      const maxLog = Math.log10(maxMb);
      const xPos = (mb) =>
        pad.left + ((Math.log10(Math.max(minMb, mb)) - minLog) / (maxLog - minLog)) * plotW;

      const maxY = Math.max(...pts.map((p) => p.yVal)) * 1.15;
      const yPos = (rps) => pad.top + plotH - (rps / maxY) * plotH;

      const xTicks = showSeroni ? [4, 10, 25, 60, 160, 400, 800] : [10, 20, 40, 80, 160, 320, 640];
      const yTicks = [0, 0.25, 0.5, 0.75, 1].map((f) => Math.round((maxY * f) / 1000) * 1000);

      const placed = [
        { x1: pad.left + 6, y1: pad.top + 2, x2: pad.left + 236, y2: pad.top + 22 },
      ];
      const positioned = pts
        .map((p) => ({ ...p, cx: xPos(p.xVal), cy: yPos(p.yVal) }))
        .sort((a, b) => b.yVal - a.yVal);

      const candidatesFor = (cx, cy, labelW) => {
        const rightRoom = W - pad.right - cx;
        const closeRight = [
          { dx: 12, dy: 4, anchor: "start" },
          { dx: 12, dy: -12, anchor: "start" },
          { dx: 12, dy: 18, anchor: "start" },
          { dx: 0, dy: -15, anchor: "middle" },
          { dx: 0, dy: 22, anchor: "middle" },
          { dx: -12, dy: 4, anchor: "end" },
          { dx: -12, dy: -12, anchor: "end" },
          { dx: -12, dy: 18, anchor: "end" },
        ];
        const closeLeft = [
          { dx: -12, dy: 4, anchor: "end" },
          { dx: -12, dy: -12, anchor: "end" },
          { dx: -12, dy: 18, anchor: "end" },
          { dx: 0, dy: -15, anchor: "middle" },
          { dx: 0, dy: 22, anchor: "middle" },
          { dx: 12, dy: 4, anchor: "start" },
        ];
        const extended = [
          { dx: 24, dy: -26, anchor: "start" },
          { dx: 24, dy: 30, anchor: "start" },
          { dx: -24, dy: -26, anchor: "end" },
          { dx: -24, dy: 30, anchor: "end" },
          { dx: 0, dy: -32, anchor: "middle" },
          { dx: 0, dy: 38, anchor: "middle" },
          { dx: 42, dy: -38, anchor: "start" },
          { dx: 42, dy: 44, anchor: "start" },
          { dx: 64, dy: -20, anchor: "start" },
          { dx: 64, dy: 22, anchor: "start" },
          { dx: 64, dy: 44, anchor: "start" },
          { dx: -36, dy: -42, anchor: "end" },
          { dx: -36, dy: 44, anchor: "end" },
          { dx: 18, dy: -48, anchor: "start" },
          { dx: 18, dy: 56, anchor: "start" },
          { dx: 84, dy: 4, anchor: "start" },
          { dx: 84, dy: -32, anchor: "start" },
          { dx: 84, dy: 36, anchor: "start" },
          { dx: 18, dy: 74, anchor: "start" },
          { dx: 18, dy: -66, anchor: "start" },
          { dx: 112, dy: 18, anchor: "start" },
          { dx: 112, dy: -16, anchor: "start" },
        ];
        return (rightRoom < labelW + 20 ? closeLeft : closeRight).concat(extended);
      };

      const boxFor = (cx, cy, cand, w, h) => {
        const lx =
          cand.anchor === "end"
            ? cx + cand.dx - w
            : cand.anchor === "middle"
              ? cx + cand.dx - w / 2
              : cx + cand.dx;
        const ly = cy + cand.dy - 12;
        return { x1: lx, y1: ly, x2: lx + w, y2: ly + h };
      };

      const labelLayout = positioned.map((p) => {
        const w = p.app.short.length * 7.2 + 10;
        const h = 16;
        let chosen = null;
        let fallback = { cand: { dx: 12, dy: 4, anchor: "start" }, score: Infinity, box: null };

        for (const cand of candidatesFor(p.cx, p.cy, w)) {
          const box = boxFor(p.cx, p.cy, cand, w, h);
          if (box.x1 < pad.left - 2 || box.x2 > W - 6 || box.y1 < 6 || box.y2 > pad.top + plotH + 2) {
            continue;
          }
          const labelOverlap = placed.reduce((acc, b) => {
            const ox = Math.max(0, Math.min(box.x2 + 6, b.x2) - Math.max(box.x1 - 6, b.x1));
            const oy = Math.max(0, Math.min(box.y2 + 4, b.y2) - Math.max(box.y1 - 4, b.y1));
            return acc + ox * oy;
          }, 0);
          const dotOverlap = positioned.reduce((acc, o) => {
            const padR = o === p ? 6 : 12;
            const hit =
              o.cx >= box.x1 - padR && o.cx <= box.x2 + padR && o.cy >= box.y1 - padR && o.cy <= box.y2 + padR;
            return acc + (hit ? 5000 : 0);
          }, 0);
          const dist = Math.hypot(cand.dx, cand.dy);
          const score = labelOverlap * 10 + dotOverlap + dist * 0.5;
          if (labelOverlap === 0 && dotOverlap === 0) {
            chosen = { cand, box };
            break;
          }
          if (score < fallback.score) {
            fallback = { cand, score, box };
          }
        }

        const picked = chosen || fallback;
        const box = picked.box || boxFor(p.cx, p.cy, picked.cand, w, h);
        placed.push(box);
        const dist = Math.hypot(picked.cand.dx, picked.cand.dy);
        const leader =
          dist > 22
            ? {
                x2:
                  picked.cand.anchor === "end"
                    ? p.cx + picked.cand.dx + 2
                    : picked.cand.anchor === "middle"
                      ? p.cx + picked.cand.dx
                      : p.cx + picked.cand.dx - 3,
                y2: p.cy + picked.cand.dy - 4,
              }
            : null;
        return { ...p, ...picked.cand, leader };
      });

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

        ${labelLayout
          .map((p) => {
            const isTarva = p.app.family.startsWith("tarva-");
            const leaderLine = p.leader
              ? `<line x1="${p.cx}" y1="${p.cy}" x2="${p.leader.x2}" y2="${p.leader.y2}" stroke="currentColor" stroke-opacity="0.32" stroke-width="1" stroke-dasharray="2 2" />`
              : "";
            return `<g class="scatter-pt ${FAMILY_CLASS[p.app.family]}" tabindex="0">
              <title>${p.app.name} (${tier.label}): ${fmt(p.yVal)} req/s at ${p.xVal} MB peak memory</title>
              ${leaderLine}
              <circle cx="${p.cx}" cy="${p.cy}" r="${isTarva ? 7.5 : 6}" class="scatter-dot" />
              <text x="${p.cx + p.dx}" y="${p.cy + p.dy}" text-anchor="${p.anchor}" class="scatter-lbl${isTarva ? " bold" : ""}">${p.app.short}</text>
            </g>`;
          })
          .join("")}
      </svg>`;

      el.innerHTML = `
        <div class="chart-card">
          <div class="chart-header">
            <div>
              <div class="card-kicker">Efficiency Frontier · ${archMeta(data).short} · ${tier.label} Linux Container</div>
              <h3 class="chart-title">Throughput vs Peak Memory (${route.short})</h3>
              <p class="chart-desc">Top-left is ideal: maximum throughput in minimal RAM. Switch between ARM64, x86_64, and 4 / 2 / 1 CPUs to see how each runtime holds up.</p>
            </div>
            <div class="chart-controls">
              ${archButtonsHtml(data)}
              ${tierButtonsHtml(data)}
              <div class="seg-group">
                <button class="seg-btn${routeId === "post" ? " active" : ""}" data-sroute="post" type="button">1-Row PG</button>
                <button class="seg-btn${routeId === "posts" ? " active" : ""}" data-sroute="posts" type="button">15-Row PG</button>
                <button class="seg-btn${routeId === "json" ? " active" : ""}" data-sroute="json" type="button">Plain JSON</button>
              </div>
              ${seroniToggleHtml()}
            </div>
          </div>
          ${svg}
          ${seroniCaveatHtml(data)}
          <div class="chart-footer">
            ${legendHtml(activeLegend())}
            <span class="chart-footnote">Hover any point for exact figures</span>
          </div>
        </div>`;

      bindSharedControls(el);
      el.querySelectorAll("[data-sroute]").forEach((b) =>
        b.addEventListener("click", () => {
          routeId = b.dataset.sroute;
          draw();
        }),
      );
    }

    listeners.push(draw);
    draw();
  }

  function renderMemoryChart(el, data) {
    function draw() {
      const tier = tierMeta(data);
      const rows = visibleRows(data).sort((a, b) => a.peakMb - b.peakMb);
      const maxMb = Math.max(...rows.map((r) => r.peakMb), 1);

      const bars = rows
        .map((r) => {
          const idlePct = Math.max(1.2, (r.idleMb / maxMb) * 100);
          const peakPct = Math.max(2, (r.peakMb / maxMb) * 100);
          return `<div class="bchart-row${r.family.startsWith("tarva-") ? " is-tarva" : ""}">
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
              <div class="card-kicker">Physical Memory · ${archMeta(data).short} · ${tier.label} Linux · Lower Is Better</div>
              <h3 class="chart-title">Idle vs Peak Memory Under Load</h3>
              <p class="chart-desc">Native PGO binaries (7–8 MB idle / 30–38 MB peak) stay right beside Rust and Go; multi-core TypeScript Bun AOT scales across cores in 68–140 MB.</p>
            </div>
            <div class="chart-controls">
              ${archButtonsHtml(data)}
              ${seroniToggleHtml()}
            </div>
          </div>
          <div class="bchart-list">${bars}</div>
          <div class="chart-footer">
            <div class="chart-legend">
              <span class="legend-item"><span class="legend-dot fam-tarva-native bar-idle"></span>Top: Idle MB</span>
              <span class="legend-item"><span class="legend-dot fam-tarva-native"></span>Bottom: Peak MB</span>
            </div>
            <span class="chart-footnote">Linux cgroup PSS</span>
          </div>
        </div>`;
      bindSharedControls(el);
    }

    listeners.push(draw);
    draw();
  }

  function renderStartupChart(el, data) {
    function draw() {
      const tier = tierMeta(data);
      const rows = visibleRows(data).sort((a, b) => a.startupMs - b.startupMs);
      const maxMs = Math.max(...rows.map((r) => r.startupMs), 1);

      const bars = rows
        .map((r) => {
          const pct = Math.max(3, (r.startupMs / maxMs) * 100);
          return `<div class="bchart-row${r.family.startsWith("tarva-") ? " is-tarva" : ""}">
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
              <div class="card-kicker">Time to First HTTP 200 · ${archMeta(data).short} · ${tier.label} Linux</div>
              <h3 class="chart-title">Cold Start-Up Latency</h3>
              <p class="chart-desc">Native PGO (68–77 ms) and Bun AOT (87–91 ms) boot alongside Rust &amp; Go.</p>
            </div>
            <div class="chart-controls">
              ${archButtonsHtml(data)}
              ${seroniToggleHtml()}
            </div>
          </div>
          <div class="bchart-list">${bars}</div>
          <div class="chart-footer">
            <span class="chart-footnote">Lower is better · warm-disk container start</span>
          </div>
        </div>`;
      bindSharedControls(el);
    }

    listeners.push(draw);
    draw();
  }

  function renderScalingChart(el, data) {
    let routeId = "post";

    function draw() {
      const route = data.routes.find((r) => r.id === routeId) || data.routes[0];
      const by4 = visibleRows(data, "4");
      const by2 = visibleRows(data, "2");
      const by1 = visibleRows(data, "1");

      const rows = by4.map((a4) => {
        const a2 = by2.find((x) => x.id === a4.id);
        const a1 = by1.find((x) => x.id === a4.id);
        return {
          app: a4,
          v1: a1.metrics[route.id].rps,
          v2: a2.metrics[route.id].rps,
          v4: a4.metrics[route.id].rps,
        };
      });
      rows.sort((a, b) => b.v4 - a.v4);
      const maxVal = Math.max(...rows.flatMap((r) => [r.v1, r.v2, r.v4]), 1);

      const list = rows
        .map((r) => {
          const p1 = Math.max(2, (r.v1 / maxVal) * 100);
          const p2 = Math.max(2, (r.v2 / maxVal) * 100);
          const p4 = Math.max(2, (r.v4 / maxVal) * 100);
          const cls = FAMILY_CLASS[r.app.family];
          return `<div class="bchart-row${r.app.family.startsWith("tarva-") ? " is-tarva" : ""}">
            <div class="bchart-label">
              <span class="bchart-name">${r.app.short}</span>
              <span class="bchart-sub">1c ${fmt(r.v1)} · 2c ${fmt(r.v2)} · 4c ${fmt(r.v4)}</span>
            </div>
            <div class="triple-tracks">
              <div class="bchart-track thin" title="1 CPU: ${fmt(r.v1)} req/s"><div class="bchart-bar ${cls} bar-tier-1" style="width:${p1.toFixed(1)}%"></div></div>
              <div class="bchart-track thin" title="2 CPUs: ${fmt(r.v2)} req/s"><div class="bchart-bar ${cls} bar-tier-2" style="width:${p2.toFixed(1)}%"></div></div>
              <div class="bchart-track thin" title="4 CPUs: ${fmt(r.v4)} req/s"><div class="bchart-bar ${cls}" style="width:${p4.toFixed(1)}%"></div></div>
            </div>
            <div class="bchart-val"><strong>${(r.v4 / Math.max(r.v1, 1)).toFixed(2)}×</strong><span>4c vs 1c</span></div>
          </div>`;
        })
        .join("");

      el.innerHTML = `
        <div class="chart-card">
          <div class="chart-header">
            <div>
              <div class="card-kicker">Multi-Core Scaling · ${archMeta(data).chip} · 1 → 2 → 4 CPUs</div>
              <h3 class="chart-title">Core Scaling Comparison (${route.short})</h3>
              <p class="chart-desc">With <code>HTTP_WORKERS=auto</code> (Linux <code>SO_REUSEPORT</code>), TypeScript (Bun AOT &amp; Node uWebSockets.js) now scales cleanly from 1 → 2 → 4 cores alongside Java, Go, and Rust.</p>
            </div>
            <div class="chart-controls">
              ${archButtonsHtml(data)}
              <div class="seg-group">
                <button class="seg-btn${routeId === "post" ? " active" : ""}" data-scroute="post" type="button">1-Row PG</button>
                <button class="seg-btn${routeId === "posts" ? " active" : ""}" data-scroute="posts" type="button">15-Row PG</button>
                <button class="seg-btn${routeId === "json" ? " active" : ""}" data-scroute="json" type="button">Plain JSON</button>
              </div>
              ${seroniToggleHtml()}
            </div>
          </div>
          <div class="bchart-list">${list}</div>
          ${seroniCaveatHtml(data)}
          <div class="chart-footer">
            <div class="chart-legend">
              <span class="legend-item"><span class="legend-dot fam-tarva-native bar-tier-1"></span>Top: 1 CPU</span>
              <span class="legend-item"><span class="legend-dot fam-tarva-native bar-tier-2"></span>Middle: 2 CPUs</span>
              <span class="legend-item"><span class="legend-dot fam-tarva-native"></span>Bottom: 4 CPUs</span>
            </div>
            <span class="chart-footnote">All ${by4.length} variants pinned in identical Linux containers</span>
          </div>
        </div>`;

      bindSharedControls(el);
      el.querySelectorAll("[data-scroute]").forEach((b) =>
        b.addEventListener("click", () => {
          routeId = b.dataset.scroute;
          draw();
        }),
      );
    }

    listeners.push(draw);
    draw();
  }

  function renderSummaryTable(el, data) {
    function draw() {
      const tier = tierMeta(data);
      const rows = visibleRows(data);
      el.innerHTML = `
        <div class="chart-card" style="padding:18px 20px;">
          <div class="chart-header" style="margin-bottom:12px;">
            <div>
              <div class="card-kicker">Complete Verified Numbers · ${archMeta(data).chip} · ${tier.label}</div>
              <h3 class="chart-title">All ${rows.length} Variants — ${archMeta(data).short} · ${tier.label} (CPUs ${tier.cpus})</h3>
            </div>
            <div class="chart-controls">
              ${archButtonsHtml(data)}
              ${tierButtonsHtml(data)}
              ${seroniToggleHtml()}
            </div>
          </div>
          <div class="table-wrap" style="margin:0;">
            <table>
              <thead>
                <tr>
                  <th>Variant</th>
                  <th style="text-align:right">Startup</th>
                  <th style="text-align:right">Idle / Peak</th>
                  <th style="text-align:right">GET /api/json</th>
                  <th style="text-align:right">GET /api/posts/{id}</th>
                  <th style="text-align:right">GET /api/posts?page</th>
                  <th style="text-align:right">POST comments</th>
                </tr>
              </thead>
              <tbody>
                ${rows
                  .map(
                    (r) => `<tr>
                      <td><strong>${r.name}</strong></td>
                      <td style="text-align:right;font-family:var(--font-mono)">${r.startupMs} ms</td>
                      <td style="text-align:right;font-family:var(--font-mono)">${r.idleMb} / ${r.peakMb} MB</td>
                      <td style="text-align:right;font-family:var(--font-mono)">${fmt(r.metrics.json.rps)}/s</td>
                      <td style="text-align:right;font-family:var(--font-mono)">${fmt(r.metrics.post.rps)}/s</td>
                      <td style="text-align:right;font-family:var(--font-mono)">${fmt(r.metrics.posts.rps)}/s</td>
                      <td style="text-align:right;font-family:var(--font-mono)">${fmt(r.metrics.comment.rps)}/s</td>
                    </tr>`,
                  )
                  .join("")}
              </tbody>
            </table>
          </div>
          ${seroniCaveatHtml(data)}
        </div>`;
      bindSharedControls(el);
    }

    listeners.push(draw);
    draw();
  }

  const dataUrl = `${base}assets/bench-data.json${benchV ? `?v=${benchV}` : ""}`;
  fetch(dataUrl)
    .then((r) => r.json())
    .then((data) => {
      if (data.defaultArch) activeArch = data.defaultArch;
      mounts.forEach((el) => {
        const kind = el.dataset.benchChart;
        if (kind === "throughput") renderThroughputChart(el, data, { compact: el.dataset.compact === "true" });
        else if (kind === "scatter") renderScatterChart(el, data);
        else if (kind === "memory") renderMemoryChart(el, data);
        else if (kind === "startup") renderStartupChart(el, data);
        else if (kind === "scaling") renderScalingChart(el, data);
        else if (kind === "table") renderSummaryTable(el, data);
      });
    })
    .catch((err) => console.error("Failed to load benchmark data", err));
})();

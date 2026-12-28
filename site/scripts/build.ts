import { createHash } from "node:crypto";
import { cpSync, existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import path from "node:path";

interface VersionEntry {
  readonly id: string;
  readonly label: string;
  readonly badge: string;
  readonly banner: string | null;
}

interface SidebarItem {
  readonly slug: string;
  readonly title: string;
}

interface SidebarGroup {
  readonly group: string;
  readonly items: readonly SidebarItem[];
}

interface SiteConfig {
  readonly defaultVersion: string;
  readonly versions: readonly VersionEntry[];
  readonly sidebar: readonly SidebarGroup[];
}

interface TocHeading {
  readonly level: 2 | 3;
  readonly id: string;
  readonly text: string;
}

interface ParsedDoc {
  readonly title: string;
  readonly lead: string;
  readonly html: string;
  readonly toc: readonly TocHeading[];
  readonly plainText: string;
}

const SITE_URL = "https://tarva.logres.io";
const SITE_ROOT = path.resolve(import.meta.dir, "..");
const PUBLIC_DIR = path.join(SITE_ROOT, "public");
const CONTENT_DIR = path.join(SITE_ROOT, "content", "docs");
const DIST_DIR = path.join(SITE_ROOT, "dist");

const hashCache = new Map<string, string>();
function assetHash(relPath: string): string {
  const cached = hashCache.get(relPath);
  if (cached) return cached;
  const full = path.join(PUBLIC_DIR, relPath);
  const digest = existsSync(full)
    ? createHash("sha256").update(readFileSync(full)).digest("hex").slice(0, 10)
    : "0";
  hashCache.set(relPath, digest);
  return digest;
}

function escapeHtml(s: string): string {
  return s
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function slugify(s: string): string {
  return s
    .toLowerCase()
    .replace(/[^a-z0-9\s-]/g, "")
    .trim()
    .replace(/\s+/g, "-");
}

function highlightCode(code: string, lang: string): string {
  const escaped = escapeHtml(code);
  const l = lang.toLowerCase();
  if (l === "sh" || l === "bash" || l === "shell" || l === "text" || l === "") {
    return escaped
      .replace(/(^|\n)(#[^\n]*)/g, '$1<span class="tok-cmt">$2</span>')
      .replace(/(^|\n)(\$ )/g, '$1<span class="tok-kw">$2</span>');
  }
  if (l === "json") {
    return escaped
      .replace(/&quot;([^&]+?)&quot;(?=\s*:)/g, '<span class="tok-ty">&quot;$1&quot;</span>')
      .replace(/:\s*&quot;([^&]*?)&quot;/g, ': <span class="tok-str">&quot;$1&quot;</span>')
      .replace(/\b(true|false|null)\b/g, '<span class="tok-kw">$1</span>')
      .replace(/\b(\d+(?:\.\d+)?)\b/g, '<span class="tok-num">$1</span>');
  }
  if (l === "sql") {
    return escaped
      .replace(/(--[^\n]*)/g, '<span class="tok-cmt">$1</span>')
      .replace(/('(?:''|[^'])*')/g, '<span class="tok-str">$1</span>')
      .replace(
        /\b(SELECT|FROM|WHERE|AND|OR|IN|INSERT|INTO|VALUES|UPDATE|SET|DELETE|CREATE|TABLE|INDEX|ORDER|BY|GROUP|HAVING|LIMIT|OFFSET|JOIN|LEFT|INNER|ON|AS|NOT|NULL|PRIMARY|KEY|REFERENCES|DEFAULT|RETURNING|ASC|DESC|COUNT|BIGINT|TEXT|TIMESTAMPTZ)\b/gi,
        '<span class="tok-kw">$1</span>',
      );
  }

  // Java / TypeScript / Blood lightweight single-pass tokenizer
  const tokenRe = lang === "blood" ? BLOOD_TOKENS :
    /(\/\/[^\n]*|\/\*[\s\S]*?\*\/|&quot;(?:\\.|[^&]|&(?!quot;))*?&quot;|'(?:\\.|[^'])*'|`(?:\\.|[^`])*`|@[A-Za-z_][A-Za-z0-9_]*|\b(?:public|private|protected|static|final|record|class|interface|sealed|permits|enum|extends|implements|return|new|var|const|let|async|await|export|import|from|type|function|if|else|for|while|try|catch|finally|throw|throws|void|true|false|null|undefined|boolean|long|int|double)\b|\b[A-Z][A-Za-z0-9_]*\b|\b\d+(?:_\d+)*(?:\.\d+)?\b)/g;

  return escaped.replace(tokenRe, (m) => {
    if (m.startsWith("//") || m.startsWith("/*")) return `<span class="tok-cmt">${m}</span>`;
    if (m.startsWith("&quot;") || m.startsWith("'") || m.startsWith("`"))
      return `<span class="tok-str">${m}</span>`;
    if (m.startsWith("@")) return `<span class="tok-ann">${m}</span>`;
    if (/^\d/.test(m)) return `<span class="tok-num">${m}</span>`;
    if (/^[A-Z]/.test(m)) return `<span class="tok-ty">${m}</span>`;
    return `<span class="tok-kw">${m}</span>`;
  });
}

const BLOOD_TOKENS =
  /(\/\/[^\n]*|&quot;(?:\\.|[^&]|&(?!quot;))*?&quot;|@[A-Za-z_][A-Za-z0-9_]*|\b(?:pub|priv|fn|let|mut|move|struct|enum|impl|service|layer|bundle|for|in|if|else|while|loop|match|return|needs|fails|provide|fail|catch|try|defer|test|assert|is|continue|break|const|namespace|true|false|str|bool|[iu](?:8|16|32|64)|f64)\b|\b[A-Z][A-Za-z0-9_]*\b|\b\d+(?:_\d+)*(?:\.\d+)?\b)/g;

function renderInline(text: string): string {
  // Protect inline code spans first
  const spans: string[] = [];
  let work = text.replace(/`([^`]+)`/g, (_m, code: string) => {
    const idx = spans.length;
    spans.push(`<code>${escapeHtml(code)}</code>`);
    return `\u0000CODE${idx}\u0000`;
  });
  work = escapeHtml(work);
  work = work.replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>");
  work = work.replace(/\*([^*]+)\*/g, "<em>$1</em>");
  work = work.replace(
    /\[([^\]]+)\]\(([^)]+)\)/g,
    (_m, label: string, href: string) => {
      const ext = /^https?:\/\//.test(href) ? ' target="_blank" rel="noopener"' : "";
      return `<a href="${href}"${ext}>${label}</a>`;
    },
  );
  return work.replace(/\u0000CODE(\d+)\u0000/g, (_m, i: string) => spans[Number(i)] ?? "");
}

function parseMarkdown(raw: string): ParsedDoc {
  let title = "";
  let lead = "";
  let body = raw;

  if (raw.startsWith("---\n")) {
    const end = raw.indexOf("\n---\n", 4);
    if (end > 0) {
      const fm = raw.slice(4, end);
      for (const line of fm.split("\n")) {
        const idx = line.indexOf(":");
        if (idx > 0) {
          const k = line.slice(0, idx).trim();
          const v = line.slice(idx + 1).trim().replace(/^"(.*)"$/, "$1");
          if (k === "title") title = v;
          if (k === "lead") lead = v;
        }
      }
      body = raw.slice(end + 5);
    }
  }

  const lines = body.replace(/\r\n/g, "\n").split("\n");
  const out: string[] = [];
  const toc: TocHeading[] = [];
  const plainChunks: string[] = [];
  let i = 0;

  while (i < lines.length) {
    const line = lines[i]!;

    // Blank line
    if (line.trim() === "") {
      i++;
      continue;
    }

    // :::tabs dual-language block
    if (line.trim() === ":::tabs") {
      i++;
      const panels: Array<{ key: string; label: string; lang: string; code: string }> = [];
      while (i < lines.length && lines[i]!.trim() !== ":::") {
        const fence = /^```([a-zA-Z0-9_-]+)(?:\s+(.+))?$/.exec(lines[i]!.trim());
        if (fence) {
          const lang = fence[1]!;
          const customLabel = fence[2]?.trim();
          const key = lang === "ts" || lang === "typescript" ? "ts" : lang === "java" ? "java" : lang;
          const label =
            customLabel ??
            (key === "java" ? "Java 27" : key === "ts" ? "TypeScript" : lang);
          i++;
          const codeLines: string[] = [];
          while (i < lines.length && lines[i]!.trim() !== "```") {
            codeLines.push(lines[i]!);
            i++;
          }
          i++; // skip closing ```
          panels.push({ key, label, lang, code: codeLines.join("\n") });
        } else {
          i++;
        }
      }
      i++; // skip closing :::
      const isSync = panels.some((p) => p.key === "java") && panels.some((p) => p.key === "ts");
      out.push(`<div class="code-block"${isSync ? ' data-sync-tabs="true"' : ""}>`);
      out.push('<div class="code-head"><div class="code-tabs" role="tablist">');
      panels.forEach((p, idx) => {
        out.push(
          `<button class="code-tab${idx === 0 ? " active" : ""}" type="button" role="tab" aria-selected="${idx === 0 ? "true" : "false"}" data-tab="${p.key}">${escapeHtml(p.label)}</button>`,
        );
      });
      out.push('</div><button class="code-copy" type="button">Copy</button></div>');
      panels.forEach((p, idx) => {
        out.push(
          `<div class="code-panel" data-panel="${p.key}"${idx === 0 ? "" : " hidden"}><pre class="code-body"><code>${highlightCode(p.code, p.lang)}</code></pre></div>`,
        );
      });
      out.push("</div>");
      continue;
    }

    // :::chart <kind> directive for interactive benchmark charts
    const chartMatch = /^:::chart\s+([a-zA-Z0-9_-]+)(?:\s+([a-zA-Z0-9_-]+))?$/.exec(line.trim());
    if (chartMatch) {
      const kind = chartMatch[1]!;
      const routeAttr = chartMatch[2] ? ` data-default-route="${chartMatch[2]}"` : "";
      out.push(`<div class="chart-mount" data-bench-chart="${kind}"${routeAttr}></div>`);
      i++;
      continue;
    }

    // :::note / :::tip / :::warning callout
    const calloutStart = /^:::(note|tip|warning)(?:\s+(.+))?$/.exec(line.trim());
    if (calloutStart) {
      const kind = calloutStart[1]!;
      const heading = calloutStart[2]?.trim() || (kind === "note" ? "Note" : kind === "tip" ? "Tip" : "Warning");
      i++;
      const cLines: string[] = [];
      while (i < lines.length && lines[i]!.trim() !== ":::") {
        cLines.push(lines[i]!);
        i++;
      }
      i++; // skip closing :::
      const bodyText = cLines.join(" ").trim();
      plainChunks.push(bodyText);
      out.push(
        `<div class="callout callout-${kind}"><div class="callout-title">${escapeHtml(heading)}</div><p>${renderInline(bodyText)}</p></div>`,
      );
      continue;
    }

    // Standard fenced code block
    const fence = /^```([a-zA-Z0-9_-]*)(?:\s+(.+))?$/.exec(line.trim());
    if (fence) {
      const lang = fence[1] || "text";
      const label = fence[2]?.trim() || lang;
      i++;
      const codeLines: string[] = [];
      while (i < lines.length && lines[i]!.trim() !== "```") {
        codeLines.push(lines[i]!);
        i++;
      }
      i++; // skip ```
      out.push(
        `<div class="code-block"><div class="code-head"><span class="code-lang-label">${escapeHtml(label)}</span><button class="code-copy" type="button">Copy</button></div><pre class="code-body"><code>${highlightCode(codeLines.join("\n"), lang)}</code></pre></div>`,
      );
      continue;
    }

    // Headings
    const hMatch = /^(#{2,3})\s+(.+)$/.exec(line);
    if (hMatch) {
      const level = hMatch[1]!.length as 2 | 3;
      const text = hMatch[2]!.trim();
      const id = slugify(text);
      toc.push({ level, id, text });
      plainChunks.push(text);
      out.push(
        `<h${level} id="${id}">${renderInline(text)}<a class="heading-anchor" href="#${id}" aria-label="Link to ${escapeHtml(text)}">#</a></h${level}>`,
      );
      i++;
      continue;
    }

    // GFM Table
    if (line.trim().startsWith("|") && i + 1 < lines.length && /^\|[\s:-]+\|/.test(lines[i + 1]!.trim())) {
      const parseRow = (r: string) =>
        r
          .trim()
          .replace(/^\|/, "")
          .replace(/\|$/, "")
          .split("|")
          .map((c) => c.trim());
      const headers = parseRow(line);
      i += 2;
      const rows: string[][] = [];
      while (i < lines.length && lines[i]!.trim().startsWith("|")) {
        rows.push(parseRow(lines[i]!));
        i++;
      }
      out.push('<div class="table-wrap"><table><thead><tr>');
      for (const h of headers) out.push(`<th>${renderInline(h)}</th>`);
      out.push("</tr></thead><tbody>");
      for (const r of rows) {
        out.push("<tr>");
        for (const c of r) out.push(`<td>${renderInline(c)}</td>`);
        out.push("</tr>");
      }
      out.push("</tbody></table></div>");
      continue;
    }

    // Unordered list
    if (/^[-*]\s+/.test(line.trim())) {
      out.push("<ul>");
      while (i < lines.length && /^[-*]\s+/.test(lines[i]!.trim())) {
        const item = lines[i]!.trim().replace(/^[-*]\s+/, "");
        plainChunks.push(item);
        out.push(`<li>${renderInline(item)}</li>`);
        i++;
      }
      out.push("</ul>");
      continue;
    }

    // Ordered list
    if (/^\d+\.\s+/.test(line.trim())) {
      out.push("<ol>");
      while (i < lines.length && /^\d+\.\s+/.test(lines[i]!.trim())) {
        const item = lines[i]!.trim().replace(/^\d+\.\s+/, "");
        plainChunks.push(item);
        out.push(`<li>${renderInline(item)}</li>`);
        i++;
      }
      out.push("</ol>");
      continue;
    }

    // Paragraph
    const pLines: string[] = [];
    while (
      i < lines.length &&
      lines[i]!.trim() !== "" &&
      !/^(#{2,3}\s|```|:::|\||[-*]\s|\d+\.\s)/.test(lines[i]!.trim())
    ) {
      pLines.push(lines[i]!.trim());
      i++;
    }
    const para = pLines.join(" ");
    plainChunks.push(para);
    out.push(`<p>${renderInline(para)}</p>`);
  }

  return {
    title,
    lead,
    html: out.join("\n"),
    toc,
    plainText: plainChunks.join(" ").replace(/[`*_#]/g, ""),
  };
}

function renderHead(
  title: string,
  description: string,
  base: string,
  canonicalPath: string,
): string {
  return `<!doctype html>
<html lang="en" data-brand="tarva">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>${escapeHtml(title)}</title>
  <meta name="description" content="${escapeHtml(description)}" />
  <link rel="canonical" href="${SITE_URL}${canonicalPath}" />
  <meta property="og:type" content="website" />
  <meta property="og:site_name" content="Tarva" />
  <meta property="og:title" content="${escapeHtml(title)}" />
  <meta property="og:description" content="${escapeHtml(description)}" />
  <meta property="og:url" content="${SITE_URL}${canonicalPath}" />
  <meta property="og:image" content="${SITE_URL}/assets/og.png?v=${assetHash("assets/og.png")}" />
  <meta property="og:image:width" content="1200" />
  <meta property="og:image:height" content="630" />
  <meta property="og:image:alt" content="Tarva: Batteries-Included Full-Stack Framework for Java &amp; TypeScript" />
  <meta name="twitter:card" content="summary_large_image" />
  <link rel="icon" type="image/svg+xml" href="${base}assets/favicons/favicon-tarva.svg" />
  <script>
    (function(){
      var t = localStorage.getItem('tarva-theme');
      if (t === 'dark' || t === 'light') document.documentElement.dataset.theme = t;
      else if (matchMedia('(prefers-color-scheme: dark)').matches) document.documentElement.dataset.theme = 'dark';
    })();
  </script>
  <link rel="preconnect" href="https://fonts.googleapis.com" />
  <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin />
  <link href="https://fonts.googleapis.com/css2?family=JetBrains+Mono:wght@400;500;600&family=Plus+Jakarta+Sans:wght@400;500;600;700&display=swap" rel="stylesheet" />
  <link rel="stylesheet" href="${base}tokens/design-tokens.css" />
  <link rel="stylesheet" href="${base}assets/site.css?v=${assetHash("assets/site.css")}" />
</head>`;
}

function renderHeader(opts: {
  base: string;
  isDocs: boolean;
  version: string;
  config: SiteConfig;
}): string {
  const { base, isDocs, version, config } = opts;
  return `<header class="nav">
  <div class="${isDocs ? "docs-container" : "container"} nav-inner">
    <div class="brand-group">
      ${
        isDocs
          ? `<button class="icon-btn menu-btn" type="button" aria-label="Toggle navigation"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M4 7h16M4 12h16M4 17h16"/></svg></button>`
          : ""
      }
      <a class="brand-lockup" href="${base}" aria-label="Tarva home">
        <img src="${base}assets/svg/tarva-mark.svg" alt="Tarva" width="26" height="26" />
        <span class="brand-name">TARVA</span>
      </a>
      <a class="brand-parent" href="https://logres.io" target="_blank" rel="noopener">Logres Ecosystem ↗</a>
    </div>
    <nav class="nav-links" aria-label="Primary">
      <a href="${base}docs/${version}/installation/"${isDocs ? ' aria-current="true"' : ""}>Documentation</a>
      <a href="${base}docs/${version}/benchmarks/">Benchmarks</a>
      <a href="${base}docs/${version}/post-quantum/">Post-Quantum</a>
      <a href="https://seroni.logres.io" target="_blank" rel="noopener">Seroni</a>
      <a href="https://github.com/logres-io/tarva" target="_blank" rel="noopener">GitHub</a>
    </nav>
    <div class="nav-actions">
      <button class="search-trigger" type="button" aria-label="Search documentation">
        <span class="search-trigger-left">
          <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="11" cy="11" r="7"/><path d="M20 20l-3.5-3.5"/></svg>
          <span class="search-trigger-text">Search docs…</span>
        </span>
        <kbd>⌘K</kbd>
      </button>
      ${
        isDocs
          ? `<div class="lang-toggle" role="group" aria-label="Code language">
              <button class="lang-btn active" type="button" data-lang="java">Java 27</button>
              <button class="lang-btn" type="button" data-lang="ts">TypeScript</button>
            </div>`
          : `<select class="version-select" aria-label="Documentation version">${config.versions
              .map(
                (v) =>
                  `<option value="${v.id}"${v.id === version ? " selected" : ""}>v${escapeHtml(v.id)}</option>`,
              )
              .join("")}</select>`
      }
      <button class="icon-btn theme-toggle" type="button" aria-label="Toggle color theme">
        <svg class="icon-sun" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M2 12h2M20 12h2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"/></svg>
        <svg class="icon-moon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M20 14.5A8 8 0 0 1 9.5 4a8 8 0 1 0 10.5 10.5z"/></svg>
      </button>
    </div>
  </div>
</header>`;
}

function renderSearchModal(): string {
  return `<div class="search-backdrop" id="search-backdrop" hidden>
  <div class="search-modal" role="dialog" aria-modal="true" aria-label="Search Tarva documentation">
    <div class="search-input-row">
      <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="11" cy="11" r="7"/><path d="M20 20l-3.5-3.5"/></svg>
      <input id="search-input" type="search" placeholder="Search routes, models, queues, Passport, optimistic locking…" autocomplete="off" />
      <kbd style="font-size:11px;padding:2px 6px;border-radius:4px;background:var(--bg-subtle);border:1px solid var(--border-hairline);color:var(--text-muted);">ESC</kbd>
    </div>
    <div class="search-results" id="search-results"></div>
  </div>
</div>`;
}

function renderFooter(base: string, version: string): string {
  return `<footer class="footer">
  <div class="container footer-inner">
    <div>© 2026 Tarva · Part of the <a href="https://logres.io" target="_blank" rel="noopener" style="text-decoration:underline;">Logres</a> family · Apache 2.0</div>
    <div class="footer-links">
      <a href="${base}docs/${version}/installation/">Documentation</a>
      <a href="https://github.com/logres-io/tarva/releases/latest" target="_blank" rel="noopener">Download CLI</a>
      <a href="https://logres.io" target="_blank" rel="noopener">Logres</a>
      <a href="https://seroni.logres.io" target="_blank" rel="noopener">Seroni</a>
      <a href="https://github.com/logres-io/tarva" target="_blank" rel="noopener">GitHub</a>
    </div>
  </div>
  <div class="container">
    <p class="footer-legal">Tarva is an independent open-source project and is not affiliated with, sponsored by, or endorsed by Laravel Holdings Inc. Laravel is a registered trademark of Laravel Holdings Inc. All documentation and code examples are original works under Apache 2.0.</p>
  </div>
</footer>
${renderSearchModal()}
<script src="${base}assets/site.js?v=${assetHash("assets/site.js")}"></script>
<script src="${base}assets/charts.js?v=${assetHash("assets/charts.js")}"></script>`;
}

function renderHomePage(config: SiteConfig): string {
  const v = config.defaultVersion;
  const javaHero = `@Model
public record Post(
    long id,
    long userId,
    String title,
    String body,
    @Version long version,
    @BelongsTo @Nullable User user) {}

// routes/Api.java
router.prefix("/api").group(api -> {
  api.get("/posts", Posts::index).name("posts.index");
  api.patch("/posts/{post}", Posts::update)
     .middleware("passport", "scopes:posts:write");
});`;

  const tsHero = `const Posts = defineModel<Post>({
  table: "posts",
  versionColumn: "version", // automatic HTTP 409 optimistic lock
  relations: {
    user: { kind: "belongsTo", target: () => Users, foreignKey: "user_id" },
  },
});

// Runs on Bun.serve / Bun AOT OR Node uWebSockets.js
router.prefix("/api").group((api) => {
  api.get("/posts", PostsController.index).name("posts.index");
  api.patch("/posts/{post}", PostsController.update)
     .middleware(passportGuard(passport), requireScopes("posts:write"));
});`;

  const cliHero = `$ tarva new billing-portal --datastar      # Java 27 + Datastar 1.0.5
$ tarva new edge-api --ts --runtime=bun    # TypeScript + Bun / Bun AOT
$ tarva dev                                # auto-detects Java or TS
$ tarva test                               # JUnit 6 or bun test / node --test

# Production packaging:
$ tarva build --bundle --aot               # 54 MB jlink + JDK 27 AOT cache
$ tarva build --target=bun-aot             # 18 ms startup single binary`;

  return `${renderHead(
    "Tarva — Batteries-Included Full-Stack Framework for Java 27 & TypeScript",
    "Opinionated full-stack application framework for Java 27 and TypeScript (Node uWebSockets.js, Bun & Bun AOT). Routing, models, optimistic locking, typed SQL, queues, Post-Quantum Passport, and Datastar 1.0.5 + Inertia v3.",
    "./",
    "/",
  )}
<body data-base="./" data-version="${v}" data-slug="installation" data-bench-v="${assetHash("assets/bench-data.json")}">
${renderHeader({ base: "./", isDocs: false, version: v, config })}
<main>
  <section class="hero">
    <div class="container hero-grid">
      <div>
        <div class="eyebrow">Batteries-Included · Java 27 &amp; TypeScript (Node · Bun · Bun AOT)</div>
        <h1>Cohesive Full-Stack Ergonomics for Java and TypeScript.</h1>
        <p class="lead">An opinionated, batteries-included framework bringing familiar MVC routing, models, validation, queues, auth, and CLI workflows to strongly typed <strong>Java 27</strong> and dual-target <strong>TypeScript</strong> — with zero reflection containers and measured bare-metal throughput.</p>
        <div class="cta-row">
          <a class="btn btn-primary" href="./docs/${v}/installation/">Read the Documentation</a>
          <a class="btn btn-secondary" href="./docs/${v}/benchmarks/">View Benchmarks</a>
          <a class="btn btn-secondary" href="https://seroni.logres.io" target="_blank" rel="noopener">Need thin &amp; explicit? See Seroni →</a>
        </div>
        <div class="cli-pill">
          <span><span class="prompt">$ </span>curl -fsSL https://tarva.logres.io/install.sh | sh</span>
          <button class="copy-mini" type="button" data-copy="curl -fsSL https://tarva.logres.io/install.sh | sh">Copy</button>
        </div>
      </div>

      <div class="code-card">
        <div class="code-head">
          <div class="code-tabs" role="tablist">
            <button class="code-tab active" type="button" role="tab" aria-selected="true" data-tab="java">Java 27</button>
            <button class="code-tab" type="button" role="tab" aria-selected="false" data-tab="ts">TypeScript</button>
            <button class="code-tab" type="button" role="tab" aria-selected="false" data-tab="cli">tarva cli</button>
          </div>
          <button class="code-copy" type="button">Copy</button>
        </div>
        <div class="code-panel" data-panel="java"><pre class="code-body"><code>${highlightCode(javaHero, "java")}</code></pre></div>
        <div class="code-panel" data-panel="ts" hidden><pre class="code-body"><code>${highlightCode(tsHero, "ts")}</code></pre></div>
        <div class="code-panel" data-panel="cli" hidden><pre class="code-body"><code>${highlightCode(cliHero, "sh")}</code></pre></div>
      </div>
    </div>
  </section>

  <section class="section" id="stack">
    <div class="container">
      <div class="grid-4">
        <div class="stat-card">
          <div class="stat-val">354k/s</div>
          <div class="stat-label">Plain JSON peak (4 CPUs, Linux)</div>
          <div class="stat-sub">Tarva Java Default JVM · +38% vs Rust</div>
        </div>
        <div class="stat-card">
          <div class="stat-val">116k/s</div>
          <div class="stat-label">Single-row PostgreSQL 18 read</div>
          <div class="stat-sub">Tarva Native PGO · +74% vs Rust</div>
        </div>
        <div class="stat-card">
          <div class="stat-val">7 MB / 24 MB</div>
          <div class="stat-label">Idle / peak RAM (Native PGO)</div>
          <div class="stat-sub">51 ms start · 8 MB idle on Bun AOT</div>
        </div>
        <div class="stat-card">
          <div class="stat-val">ML-DSA · ML-KEM</div>
          <div class="stat-label">Post-quantum security built-in</div>
          <div class="stat-sub">Passport · Exports · Webhooks</div>
        </div>
      </div>
    </div>
  </section>

  <section class="section" id="philosophy">
    <div class="container">
      <h2 class="section-title">Familiar Full-Stack Conventions — Plus Compile-Time Safety</h2>
      <p class="section-sub">Designed so developers coming from Laravel or modern MVC frameworks can find every feature where they expect it, with compile-time checking across Java 27 and TypeScript.</p>
      <div class="grid-3">
        <div class="card">
          <div class="card-kicker">Zero DI Magic</div>
          <h3>Scoped Services, Not Reflection</h3>
          <p>Java 27 <code>ScopedValue</code> and TypeScript <code>AsyncLocalStorage</code> bind services cleanly per request with zero classpath scanning or decorator metadata.</p>
          <a class="card-link" href="./docs/${v}/scope/">Service Scope &amp; Context →</a>
        </div>
        <div class="card">
          <div class="card-kicker">Data Access</div>
          <h3>Models, @Version &amp; Typed SQL</h3>
          <p>SARGable query builder, forward-only migrations, automated optimistic locking (HTTP 409/412 + ETag), and compile-time checked <code>@SqlQueries</code> / <code>defineQueries</code>.</p>
          <a class="card-link" href="./docs/${v}/optimistic-locking/">Optimistic Locking &amp; SQL →</a>
        </div>
        <div class="card">
          <div class="card-kicker">Two First-Class UIs</div>
          <h3>Inertia v3 &amp; Datastar 1.0.5</h3>
          <p>Ship React, Vue 3, or Svelte 5 SPAs with Inertia v3 (defer, merge, scroll, live), or zero-Node hypermedia apps with the bundled 118-component Tarva UI Kit + <code>TarvaDashboard</code>.</p>
          <a class="card-link" href="./docs/${v}/views/">Views &amp; Datastar UI Kit →</a>
        </div>
        <div class="card">
          <div class="card-kicker">Post-Quantum Security</div>
          <h3>Sealed Principals, Passport &amp; Entra</h3>
          <p>Separate B2C customers, B2B Entra ID workforce, and M2M application identities with dual-secret rotation, FIPS 204 ML-DSA / hybrid Passport tokens, and signed exports.</p>
          <a class="card-link" href="./docs/${v}/post-quantum/">Post-Quantum Security →</a>
        </div>
        <div class="card">
          <div class="card-kicker">Dual-Target TypeScript</div>
          <h3>Node uWebSockets.js &amp; Bun AOT</h3>
          <p>Write once against <code>@tarvajs/*</code>. Conditional package exports bind <code>uWebSockets.js</code> + <code>postgres.js</code> on Node and native Zig <code>Bun.serve</code> + <code>Bun.SQL</code> on Bun / Bun AOT.</p>
          <a class="card-link" href="./docs/${v}/runtimes/">Runtime Engines →</a>
        </div>
        <div class="card">
          <div class="card-kicker">Logres Ecosystem</div>
          <h3>Standalone or Substrate-Native</h3>
          <p>Run Tarva completely standalone with SQLite, PostgreSQL, or MySQL — or connect seamlessly to <strong>Logres</strong> when you want central OIDC, event dispatch, and audit trails.</p>
          <a class="card-link" href="https://logres.io" target="_blank" rel="noopener">Explore Logres ↗</a>
        </div>
      </div>
      <p class="section-sub" style="margin:28px 0 0;"><strong>Experimental:</strong> Tarva Blood brings the same conventions to <a href="https://blood-lang.org" target="_blank" rel="noopener" style="text-decoration:underline;">Blood</a>, a young language that compiles to native code without a garbage collector. It is there to try, not for production. <a href="./docs/${v}/blood/" style="text-decoration:underline;">Get started with Tarva Blood</a></p>
    </div>
  </section>

  <section class="section" id="benchmarks">
    <div class="container">
      <h2 class="section-title">Measured Performance Across 1, 2 &amp; 4 Linux CPUs</h2>
      <p class="section-sub">The exact same 6-endpoint PostgreSQL 18 posts API measured in pinned Linux containers (0 errors across every run). Toggle between <strong>4 CPUs</strong>, <strong>2 CPUs</strong>, and <strong>1 CPU</strong> to compare <strong>Tarva Java (Default JVM &amp; Native PGO)</strong> and <strong>Tarva TypeScript (Bun, Bun AOT &amp; Node uWebSockets.js)</strong> head-to-head against Laravel Rust, Go, and PHP.</p>
      <div class="chart-mount" data-bench-chart="throughput" data-default-route="post"></div>
      <div class="charts-grid-2">
        <div class="chart-mount" data-bench-chart="memory" style="margin:0;"></div>
        <div class="chart-mount" data-bench-chart="startup" style="margin:0;"></div>
      </div>
      <div class="chart-mount" data-bench-chart="scaling"></div>
      <div class="chart-mount" data-bench-chart="scatter"></div>
      <div style="margin-top:20px;display:flex;gap:12px;flex-wrap:wrap;">
        <a class="btn btn-primary" href="./docs/${v}/benchmarks/">Full Benchmark Report &amp; Methodology →</a>
      </div>
    </div>
  </section>
</main>
${renderFooter("./", v)}
</body>
</html>`;
}

function renderDocPage(opts: {
  config: SiteConfig;
  version: VersionEntry;
  groupName: string;
  slug: string;
  doc: ParsedDoc;
  prev?: { slug: string; title: string };
  next?: { slug: string; title: string };
}): string {
  const { config, version, groupName, slug, doc, prev, next } = opts;
  const base = "../../../";

  const sidebarHtml = config.sidebar
    .map((g) => {
      const itemsHtml = g.items
        .map(
          (item) =>
            `<li><a href="${base}docs/${version.id}/${item.slug}/"${item.slug === slug ? ' aria-current="page"' : ""}>${escapeHtml(item.title)}</a></li>`,
        )
        .join("\n");
      return `<div class="sidebar-group">
        <div class="sidebar-heading">${escapeHtml(g.group)}</div>
        <ul class="sidebar-list">${itemsHtml}</ul>
      </div>`;
    })
    .join("\n");

  const tocHtml =
    doc.toc.length > 0
      ? `<aside class="docs-toc" aria-label="On this page">
          <div class="toc-title">On this page</div>
          <ul class="toc-list">
            ${doc.toc
              .map(
                (h) =>
                  `<li><a href="#${h.id}" class="toc-h${h.level}">${escapeHtml(h.text)}</a></li>`,
              )
              .join("\n")}
          </ul>
        </aside>`
      : `<aside class="docs-toc" aria-hidden="true"></aside>`;

  return `${renderHead(
    `${doc.title} — Tarva ${version.id} Documentation`,
    doc.lead || `Tarva ${version.id} documentation for ${doc.title}.`,
    base,
    // Every version shares the sidebar, so the default version always has this page.
    docPath(config.defaultVersion, slug),
  )}
<body data-base="${base}" data-version="${version.id}" data-slug="${slug}" data-bench-v="${assetHash("assets/bench-data.json")}">
${renderHeader({ base, isDocs: true, version: version.id, config })}
<div class="docs-container docs-shell">
  <aside class="docs-sidebar" aria-label="Documentation navigation">
    <div class="sidebar-version-row">
      <span class="sidebar-version-label">Version</span>
      <select class="version-select" aria-label="Documentation version">
        ${config.versions
          .map(
            (v) =>
              `<option value="${v.id}"${v.id === version.id ? " selected" : ""}>${escapeHtml(v.label)}</option>`,
          )
          .join("")}
      </select>
    </div>
    ${sidebarHtml}
  </aside>

  <article class="docs-article">
    ${version.banner ? `<div class="version-banner">${escapeHtml(version.banner)}</div>` : ""}
    <div class="docs-breadcrumb">${escapeHtml(groupName)} · v${escapeHtml(version.id)}</div>
    <h1>${escapeHtml(doc.title)}</h1>
    ${doc.lead ? `<p class="docs-lead">${renderInline(doc.lead)}</p>` : ""}
    ${doc.html}

    <nav class="docs-pager" aria-label="Pagination">
      <div>
        ${
          prev
            ? `<a class="pager-card prev" href="${base}docs/${version.id}/${prev.slug}/"><div class="pager-dir">← Previous</div><div class="pager-title">${escapeHtml(prev.title)}</div></a>`
            : ""
        }
      </div>
      <div>
        ${
          next
            ? `<a class="pager-card next" href="${base}docs/${version.id}/${next.slug}/"><div class="pager-dir">Next →</div><div class="pager-title">${escapeHtml(next.title)}</div></a>`
            : ""
        }
      </div>
    </nav>
  </article>

  ${tocHtml}
</div>
${renderFooter(base, version.id)}
</body>
</html>`;
}

function docPath(version: string, slug: string): string {
  return `/docs/${version}/${slug}/`;
}

/** Lists canonical pages only: the landing page and the default docs version. */
function renderSitemap(paths: readonly string[]): string {
  const urls = paths.map((p) => `  <url><loc>${escapeHtml(SITE_URL + p)}</loc></url>`).join("\n");
  return `<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
${urls}
</urlset>
`;
}

/** Addresses that search engines and old links still ask for, and the page that took each one's place. */
const MOVED: Readonly<Record<string, string>> = {
  artisan: "console",
  eloquent: "models",
  "eloquent-relationships": "relationships",
  notifications: "mail",
};

function writeRedirect(dir: string, target: string): void {
  mkdirSync(dir, { recursive: true });
  writeFileSync(path.join(dir, "index.html"), renderRedirect(target));
}

function renderRedirect(target: string): string {
  return `<!doctype html><html lang="en"><head><meta charset="utf-8" /><meta http-equiv="refresh" content="0;url=${target}" /><link rel="canonical" href="${target}" /><title>Redirecting…</title></head><body><a href="${target}">Continue to documentation →</a></body></html>`;
}

function build(): void {
  const config = JSON.parse(readFileSync(path.join(SITE_ROOT, "versions.json"), "utf8")) as SiteConfig;

  rmSync(DIST_DIR, { recursive: true, force: true });
  mkdirSync(DIST_DIR, { recursive: true });
  cpSync(PUBLIC_DIR, DIST_DIR, { recursive: true });
  writeFileSync(path.join(DIST_DIR, ".nojekyll"), "");

  // Landing page
  writeFileSync(path.join(DIST_DIR, "index.html"), renderHomePage(config));

  // Root /docs/ redirect -> defaultVersion/installation/
  mkdirSync(path.join(DIST_DIR, "docs"), { recursive: true });
  writeFileSync(
    path.join(DIST_DIR, "docs", "index.html"),
    renderRedirect(SITE_URL + docPath(config.defaultVersion, "installation")),
  );

  // Flatten sidebar for prev/next navigation
  const flatItems: Array<{ group: string; slug: string; title: string }> = [];
  for (const g of config.sidebar) {
    for (const item of g.items) {
      flatItems.push({ group: g.group, slug: item.slug, title: item.title });
    }
  }

  writeFileSync(
    path.join(DIST_DIR, "sitemap.xml"),
    renderSitemap(["/", ...flatItems.map((item) => docPath(config.defaultVersion, item.slug))]),
  );

  // Links without a version, such as /docs/post-quantum
  for (const { slug } of flatItems) {
    writeRedirect(path.join(DIST_DIR, "docs", slug), SITE_URL + docPath(config.defaultVersion, slug));
  }
  for (const [slug, target] of Object.entries(MOVED)) {
    writeRedirect(path.join(DIST_DIR, "docs", slug), SITE_URL + docPath(config.defaultVersion, target));
  }

  let totalPages = 0;

  for (const ver of config.versions) {
    const verDir = path.join(DIST_DIR, "docs", ver.id);
    mkdirSync(verDir, { recursive: true });
    writeFileSync(path.join(verDir, "index.html"), renderRedirect("./installation/"));
    for (const [slug, target] of Object.entries(MOVED)) {
      writeRedirect(path.join(verDir, slug), SITE_URL + docPath(config.defaultVersion, target));
    }

    const searchIndex: Array<{
      slug: string;
      group: string;
      title: string;
      headings: string;
      snippet: string;
      text: string;
    }> = [];

    for (let idx = 0; idx < flatItems.length; idx++) {
      const item = flatItems[idx]!;
      const mdPath = path.join(CONTENT_DIR, ver.id, `${item.slug}.md`);
      if (!existsSync(mdPath)) {
        throw new Error(`Missing documentation source file: ${mdPath}`);
      }
      const doc = parseMarkdown(readFileSync(mdPath, "utf8"));
      const pageTitle = doc.title || item.title;
      const html = renderDocPage({
        config,
        version: ver,
        groupName: item.group,
        slug: item.slug,
        doc: { ...doc, title: pageTitle },
        prev: idx > 0 ? flatItems[idx - 1] : undefined,
        next: idx + 1 < flatItems.length ? flatItems[idx + 1] : undefined,
      });
      const outDir = path.join(verDir, item.slug);
      mkdirSync(outDir, { recursive: true });
      writeFileSync(path.join(outDir, "index.html"), html);
      totalPages++;

      const rawSnippet = (doc.lead || doc.plainText).trim();
      const snippet =
        rawSnippet.length <= 140
          ? rawSnippet
          : rawSnippet.slice(0, 140).replace(/\s+\S*$/, "") + "…";
      searchIndex.push({
        slug: item.slug,
        group: item.group,
        title: pageTitle,
        headings: doc.toc.map((h) => h.text).join(" "),
        snippet,
        text: doc.plainText.slice(0, 1500),
      });
    }

    writeFileSync(path.join(verDir, "search-index.json"), JSON.stringify(searchIndex));
  }

  console.log(
    `Built Tarva site -> ${DIST_DIR} (${totalPages} versioned docs pages across ${config.versions.length} versions + landing page)`,
  );
}

build();

if (process.argv.includes("--serve")) {
  const port = Number(process.env["PORT"] ?? 4321);
  const MIME: Record<string, string> = {
    ".html": "text/html; charset=utf-8",
    ".css": "text/css; charset=utf-8",
    ".js": "application/javascript; charset=utf-8",
    ".json": "application/json; charset=utf-8",
    ".xml": "application/xml; charset=utf-8",
    ".txt": "text/plain; charset=utf-8",
    ".svg": "image/svg+xml",
    ".png": "image/png",
    ".sh": "text/plain; charset=utf-8",
    ".ps1": "text/plain; charset=utf-8",
  };
  const bunGlobal = (globalThis as unknown as {
    Bun?: { serve: (opts: unknown) => { url: URL } };
  }).Bun;
  if (!bunGlobal) {
    throw new Error("Run with `bun scripts/build.ts --serve` to preview locally.");
  }
  const srv = bunGlobal.serve({
    hostname: "127.0.0.1",
    port,
    fetch(req: Request) {
      const url = new URL(req.url);
      let reqPath = decodeURIComponent(url.pathname);
      if (reqPath.endsWith("/")) reqPath += "index.html";
      let full = path.join(DIST_DIR, reqPath);
      if (!existsSync(full) && existsSync(full + "/index.html")) {
        full = full + "/index.html";
      }
      if (!existsSync(full)) {
        return new Response("Not Found", { status: 404 });
      }
      const ext = path.extname(full);
      return new Response(readFileSync(full), {
        headers: { "Content-Type": MIME[ext] ?? "application/octet-stream" },
      });
    },
  });
  console.log(`Serving Tarva docs at ${srv.url}`);
}

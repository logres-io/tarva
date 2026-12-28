(() => {
  // 1. Light/Dark theme switcher (neutral charcoal dark mode, light-first default)
  const root = document.documentElement;
  const savedTheme = localStorage.getItem("tarva-theme");
  if (savedTheme === "dark" || savedTheme === "light") {
    root.dataset.theme = savedTheme;
  } else if (matchMedia("(prefers-color-scheme: dark)").matches) {
    root.dataset.theme = "dark";
  }

  document.querySelectorAll(".theme-toggle").forEach((btn) => {
    btn.addEventListener("click", () => {
      const next = root.dataset.theme === "dark" ? "light" : "dark";
      root.dataset.theme = next;
      localStorage.setItem("tarva-theme", next);
    });
  });

  // 2. Global Java / TypeScript language switcher + per-block code tabs
  function activateTabGroup(container, targetLang) {
    const tabs = container.querySelectorAll(".code-tab");
    const panels = container.querySelectorAll(".code-panel");
    let matched = false;
    tabs.forEach((t) => {
      if (t.dataset.tab === targetLang) matched = true;
    });
    if (!matched) return;
    tabs.forEach((t) => {
      const active = t.dataset.tab === targetLang;
      t.classList.toggle("active", active);
      t.setAttribute("aria-selected", active ? "true" : "false");
    });
    panels.forEach((p) => {
      p.hidden = p.dataset.panel !== targetLang;
    });
  }

  function setGlobalLang(lang) {
    localStorage.setItem("tarva-lang", lang);
    document.querySelectorAll(".lang-btn").forEach((b) => {
      b.classList.toggle("active", b.dataset.lang === lang);
    });
    document.querySelectorAll("[data-sync-tabs='true']").forEach((block) => {
      activateTabGroup(block, lang);
    });
  }

  const savedLang = localStorage.getItem("tarva-lang") || "java";
  setGlobalLang(savedLang);

  document.querySelectorAll(".lang-btn").forEach((b) => {
    b.addEventListener("click", () => setGlobalLang(b.dataset.lang));
  });

  document.querySelectorAll(".code-card, .code-block").forEach((block) => {
    block.querySelectorAll(".code-tab").forEach((tab) => {
      tab.addEventListener("click", () => {
        const key = tab.dataset.tab;
        if (block.dataset.syncTabs === "true" && (key === "java" || key === "ts")) {
          setGlobalLang(key);
        } else {
          activateTabGroup(block, key);
        }
      });
    });
  });

  // 3. Copy to clipboard buttons
  document.querySelectorAll(".code-copy, .copy-mini").forEach((btn) => {
    btn.addEventListener("click", async () => {
      let text = btn.dataset.copy;
      if (!text) {
        const block = btn.closest(".code-card, .code-block");
        const visible = block?.querySelector(".code-panel:not([hidden]) pre, pre.code-body");
        text = visible?.textContent || "";
      }
      try {
        await navigator.clipboard.writeText(text.trim());
        const orig = btn.textContent;
        btn.textContent = "Copied";
        setTimeout(() => { btn.textContent = orig; }, 1400);
      } catch {
        // Clipboard unavailable
      }
    });
  });

  // 4. Version switcher (preserves current page slug across versions!)
  document.querySelectorAll(".version-select").forEach((sel) => {
    sel.addEventListener("change", () => {
      const nextVer = sel.value;
      const base = document.body.dataset.base || "";
      const slug = document.body.dataset.slug || "installation";
      window.location.href = `${base}docs/${nextVer}/${slug}/`;
    });
  });

  // 5. Mobile sidebar drawer
  const sidebar = document.querySelector(".docs-sidebar");
  // Open the sidebar at the current page, and leave the page itself where it is
  const currentLink = sidebar?.querySelector('[aria-current="page"]');
  if (sidebar && currentLink) {
    const offset = currentLink.getBoundingClientRect().top - sidebar.getBoundingClientRect().top;
    if (offset > sidebar.clientHeight * 0.8) sidebar.scrollTop = offset - sidebar.clientHeight / 2;
  }
  document.querySelectorAll(".menu-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      sidebar?.classList.toggle("open");
    });
  });

  // 6. Right TOC active scroll-spy
  const tocLinks = Array.from(document.querySelectorAll(".toc-list a"));
  if (tocLinks.length > 0 && "IntersectionObserver" in window) {
    const headings = tocLinks
      .map((a) => document.getElementById(a.getAttribute("href").slice(1)))
      .filter(Boolean);
    const observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (entry.isIntersecting) {
            tocLinks.forEach((l) => l.classList.remove("active"));
            const active = tocLinks.find((l) => l.getAttribute("href") === `#${entry.target.id}`);
            active?.classList.add("active");
          }
        }
      },
      { rootMargin: "-80px 0px -70% 0px" },
    );
    headings.forEach((h) => observer.observe(h));
  }

  // 7. Instant ⌘K / "/" Search Modal
  const backdrop = document.getElementById("search-backdrop");
  const input = document.getElementById("search-input");
  const resultsEl = document.getElementById("search-results");
  let indexCache = null;
  let selectedIdx = 0;

  async function loadIndex() {
    if (indexCache) return indexCache;
    const base = document.body.dataset.base || "";
    const ver = document.body.dataset.version || "0.1";
    const res = await fetch(`${base}docs/${ver}/search-index.json`);
    indexCache = await res.json();
    return indexCache;
  }

  function renderResults(items) {
    if (!resultsEl) return;
    if (items.length === 0) {
      resultsEl.innerHTML = '<div class="search-empty">No matching documentation pages found.</div>';
      return;
    }
    const base = document.body.dataset.base || "";
    const ver = document.body.dataset.version || "0.1";
    selectedIdx = 0;
    resultsEl.innerHTML = items
      .slice(0, 12)
      .map(
        (item, i) => `
      <a class="search-item${i === 0 ? " selected" : ""}" href="${base}docs/${ver}/${item.slug}/${item.anchor ? "#" + item.anchor : ""}">
        <div class="search-item-meta">${item.group}</div>
        <div class="search-item-title">${item.title}</div>
        <div class="search-item-snippet">${item.snippet}</div>
      </a>`,
      )
      .join("");
  }

  async function runSearch(query) {
    const idx = await loadIndex();
    const q = query.trim().toLowerCase();
    if (!q) {
      renderResults(idx.slice(0, 8));
      return;
    }
    const terms = q.split(/\s+/);
    const scored = [];
    for (const entry of idx) {
      const hay = `${entry.title} ${entry.group} ${entry.headings} ${entry.text}`.toLowerCase();
      if (!terms.every((t) => hay.includes(t))) continue;
      let score = 0;
      if (entry.title.toLowerCase().includes(q)) score += 10;
      if (entry.headings.toLowerCase().includes(q)) score += 5;
      score += 1;
      scored.push({ entry, score });
    }
    scored.sort((a, b) => b.score - a.score);
    renderResults(scored.map((s) => s.entry));
  }

  function openSearch() {
    if (!backdrop || !input) return;
    backdrop.hidden = false;
    input.value = "";
    input.focus();
    runSearch("");
  }

  function closeSearch() {
    if (backdrop) backdrop.hidden = true;
  }

  document.querySelectorAll(".search-trigger").forEach((b) => b.addEventListener("click", openSearch));
  backdrop?.addEventListener("click", (e) => {
    if (e.target === backdrop) closeSearch();
  });

  input?.addEventListener("input", () => runSearch(input.value));
  input?.addEventListener("keydown", (e) => {
    const links = Array.from(resultsEl?.querySelectorAll(".search-item") || []);
    if (e.key === "Escape") {
      closeSearch();
    } else if (e.key === "ArrowDown" && links.length > 0) {
      e.preventDefault();
      selectedIdx = (selectedIdx + 1) % links.length;
      links.forEach((l, i) => l.classList.toggle("selected", i === selectedIdx));
      links[selectedIdx]?.scrollIntoView({ block: "nearest" });
    } else if (e.key === "ArrowUp" && links.length > 0) {
      e.preventDefault();
      selectedIdx = (selectedIdx - 1 + links.length) % links.length;
      links.forEach((l, i) => l.classList.toggle("selected", i === selectedIdx));
      links[selectedIdx]?.scrollIntoView({ block: "nearest" });
    } else if (e.key === "Enter" && links[selectedIdx]) {
      e.preventDefault();
      window.location.href = links[selectedIdx].getAttribute("href");
    }
  });

  document.addEventListener("keydown", (e) => {
    if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") {
      e.preventDefault();
      openSearch();
    } else if (e.key === "/" && !e.metaKey && !e.ctrlKey && document.activeElement?.tagName !== "INPUT" && document.activeElement?.tagName !== "TEXTAREA") {
      e.preventDefault();
      openSearch();
    } else if (e.key === "Escape") {
      closeSearch();
    }
  });
})();

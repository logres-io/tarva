// Seroni site: theme, code tabs, copy buttons, the docs sidebar and its filter, and the
// "on this page" marker. No dependencies.
(() => {
  const root = document.documentElement;

  // Theme: the visitor's choice if they made one, else the system's.
  const stored = localStorage.getItem('theme');
  const dark = stored ? stored === 'dark' : matchMedia('(prefers-color-scheme: dark)').matches;
  root.dataset.theme = dark ? 'dark' : 'light';
  document.addEventListener('click', (event) => {
    const target = event.target instanceof Element ? event.target : null;
    if (!target) return;

    if (target.closest('.theme')) {
      const next = root.dataset.theme === 'dark' ? 'light' : 'dark';
      root.dataset.theme = next;
      localStorage.setItem('theme', next);
      return;
    }

    const tab = target.closest('[role="tab"]');
    if (tab) {
      const box = tab.closest('.code');
      box.querySelectorAll('[role="tab"]').forEach((t) => t.setAttribute('aria-selected', String(t === tab)));
      box.querySelectorAll('[role="tabpanel"]').forEach((p) => { p.hidden = p.id !== tab.getAttribute('aria-controls'); });
      return;
    }

    const copy = target.closest('.copy');
    if (copy) {
      const scope = copy.closest('.code, .cmd');
      const source = scope.querySelector('[role="tabpanel"]:not([hidden]) code')
        ?? scope.querySelector('[data-copy]')
        ?? scope.querySelector('pre code');
      const text = source.dataset.copy ?? source.innerText;
      navigator.clipboard.writeText(text).then(() => {
        const label = copy.textContent;
        copy.textContent = 'Copied';
        setTimeout(() => { copy.textContent = label; }, 1200);
      });
      return;
    }

    if (target.closest('.menu-btn')) {
      document.body.classList.toggle('nav-open');
    } else if (document.body.classList.contains('nav-open') && !target.closest('.side')) {
      document.body.classList.remove('nav-open');
    }
  });

  // Docs: filter the sidebar as the visitor types; "/" or Cmd/Ctrl+K puts the cursor there.
  const search = document.querySelector('.search input');
  if (search) {
    const items = [...document.querySelectorAll('.side li')];
    const groups = [...document.querySelectorAll('.side h4')];
    search.addEventListener('input', () => {
      const q = search.value.trim().toLowerCase();
      items.forEach((li) => { li.hidden = q !== '' && !li.textContent.toLowerCase().includes(q); });
      groups.forEach((h) => {
        const list = h.nextElementSibling;
        h.hidden = list.hidden = [...list.children].every((li) => li.hidden);
      });
      if (q !== '') document.body.classList.add('nav-open');
    });
    document.addEventListener('keydown', (event) => {
      const typing = /^(INPUT|TEXTAREA|SELECT)$/.test(document.activeElement?.tagName ?? '');
      if ((event.key === 'k' && (event.metaKey || event.ctrlKey)) || (event.key === '/' && !typing)) {
        event.preventDefault();
        search.focus();
      } else if (event.key === 'Escape') {
        search.blur();
        document.body.classList.remove('nav-open');
      }
    });
  }

  // Docs: mark the section being read in "On this page".
  const links = [...document.querySelectorAll('.toc a[href^="#"]')];
  if (links.length > 0) {
    const byId = new Map(links.map((a) => [a.getAttribute('href').slice(1), a]));
    const heads = [...byId.keys()].map((id) => document.getElementById(id)).filter(Boolean);
    const mark = () => {
      let current = heads[0];
      for (const h of heads) {
        if (h.getBoundingClientRect().top <= 120) current = h;
      }
      links.forEach((a) => a.classList.toggle('on', a === byId.get(current.id)));
    };
    addEventListener('scroll', mark, { passive: true });
    mark();
  }
})();

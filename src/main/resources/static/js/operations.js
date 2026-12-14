(() => {
  const toggle = document.querySelector('.ops-toggle');
  const nav = document.querySelector('#ops-nav');
  if (!toggle || !nav) return;
  const period = document.querySelector('.ops-filter select[name=range]');
  period?.addEventListener('change', () => {
    period.form.elements.from.value = period.form.elements.to.value = '';
  });
  const queue = location.pathname.match(/^\/hospital\/(requests|donations)(?:\/(\d+))?$/);
  if (queue) {
    const path = '/hospital/' + queue[1];
    const key = 'ops.' + queue[1];
    try {
      if (!queue[2]) {
        const params = new URLSearchParams();
        for (const name of ['type','status','date','urgency','awaiting','cancellation','lang']) {
          const value = new URLSearchParams(location.search).get(name);
          if (value) params.set(name, value);
        }
        sessionStorage.setItem(key, params.toString());
        document.querySelectorAll('table a[href^="' + path + '/"]').forEach(link => {
          const id = 'case-' + link.pathname.split('/').pop();
          if (!document.getElementById(id)) link.id = id;
          if (location.hash === '#' + link.id) link.focus();
        });
      } else {
        const query = sessionStorage.getItem(key);
        if (query !== null && document.referrer.split('?')[0] === location.origin + path)
          document.querySelectorAll('a[href="' + path + '"]').forEach(link => {
            link.href = path + '?' + query + '#case-' + queue[2];
          });
      }
    } catch { /* Storage may be disabled. Standard links remain usable. */ }
  }
  const phone = matchMedia('(max-width: 960px)');
  function setOpen(open, restore = false) {
    toggle.hidden = !phone.matches;
    toggle.setAttribute('aria-expanded', String(open));
    nav.hidden = phone.matches && !open;
    if (open) nav.querySelector('[aria-current], a')?.focus();
    if (restore) toggle.focus();
  }
  toggle.addEventListener('click', () => setOpen(nav.hidden));
  document.addEventListener('keydown', event => {
    if (phone.matches && !nav.hidden && event.key === 'Escape') setOpen(false, true);
  });
  document.addEventListener('focusin', event => {
    if (phone.matches && !nav.contains(event.target) && event.target !== toggle) setOpen(false);
  });
  phone.addEventListener('change', () => setOpen(false));
  setOpen(false);
})();

/* Private, progressive interactions. No clinical values are persisted in browser storage. */
(() => {
  if (!document.body.classList.contains('rh-user')) return;
  const $ = s => document.querySelector(s), $$ = s => [...document.querySelectorAll(s)];
  const mobile = matchMedia('(max-width:1199px)'), sidebar = $('.u-sidebar'), backdrop = $('[data-user-backdrop]');
  const focusables = el => [...el.querySelectorAll('a[href],button,input,select,textarea,[tabindex="0"]')].filter(e => !e.hidden && e.getClientRects().length);
  const label = key => window.redhopeText?.(key) || $(`[data-i18n="${key}"]`)?.textContent || key;
  const hospital = $('#hospital');
  if (hospital) {
    const contact = $('#hospital-contact');
    const showContact = () => {
      const choice = hospital.selectedOptions[0]?.dataset;
      contact.querySelector('[data-address]').textContent = choice?.address || '';
      const phone = contact.querySelector('[data-phone]');
      phone.hidden = !choice?.phone;
      phone.textContent = choice?.phone || '';
      if (choice?.phone) phone.href = 'tel:' + choice.phone;
      else phone.removeAttribute('href');
      contact.querySelector('[data-pending]').hidden = choice?.status !== 'PENDING';
    };
    hospital.addEventListener('change', showContact);
    document.addEventListener('redhope:language', showContact);
    window.addEventListener('pageshow', showContact);
    showContact();
  }
  let menuTrigger, desktopState = 0;
  function menu(open, trigger) {
    menuTrigger = trigger || menuTrigger;
    document.body.classList.toggle('u-sidebar-open', open);
    backdrop.hidden = !open;
    sidebar.inert = !open;
    sidebar.setAttribute('aria-hidden', String(!open));
    if(open){sidebar.setAttribute('role','dialog');sidebar.setAttribute('aria-modal','true');sidebar.setAttribute('aria-label',label('public.menu'));focusables(sidebar)[0]?.focus();}
    else {sidebar.removeAttribute('role');sidebar.removeAttribute('aria-modal');menuTrigger?.focus();}
    $$('[data-user-menu]').forEach(b => b.setAttribute('aria-expanded', String(open)));
  }
  function updateRailLabels() {
    $$('.u-sidebar a,.u-logout button').forEach(link => {
      if (document.body.classList.contains('u-rail')) link.title = link.textContent.trim();
      else link.removeAttribute('title');
    });
  }
  document.addEventListener('redhope:language', updateRailLabels);
  function desktop() {
    document.body.classList.toggle('u-rail', desktopState === 1);
    document.body.classList.toggle('u-sidebar-hidden', desktopState === 2);
    sidebar.inert = desktopState === 2;
    sidebar.setAttribute('aria-hidden', String(desktopState === 2));
    $$('[data-user-menu]').forEach(b => b.setAttribute('aria-expanded', String(desktopState !== 2)));
    updateRailLabels();
  }
  function adapt() {document.body.classList.remove('u-sidebar-open','u-rail','u-sidebar-hidden');backdrop.hidden=true;sidebar.removeAttribute('role');sidebar.removeAttribute('aria-modal');if(mobile.matches){menu(false);updateRailLabels();}else desktop();$('[data-user-close]').hidden=!mobile.matches;}
  $$('[data-user-menu]').forEach(b => {b.hidden=false;b.addEventListener('click',()=>{closeDialogs();if(mobile.matches)menu(!document.body.classList.contains('u-sidebar-open'),b);else{desktopState=(desktopState+1)%3;desktop();}});});
  $('[data-user-close]').addEventListener('click',()=>menu(false));backdrop.addEventListener('click',()=>menu(false));mobile.addEventListener('change',adapt);adapt();
  document.addEventListener('keydown',e=>{if(!document.body.classList.contains('u-sidebar-open'))return;if(e.key==='Escape'){menu(false);return;}if(e.key==='Tab'){const f=focusables(sidebar);if(e.shiftKey&&document.activeElement===f[0]){e.preventDefault();f.at(-1)?.focus();}else if(!e.shiftKey&&document.activeElement===f.at(-1)){e.preventDefault();f[0]?.focus();}}});
  const activePath = $('.u-sidebar a[aria-current=page]')?.pathname;
  $$('.u-dock a').forEach(a => {
    if (a.pathname === activePath) a.setAttribute('aria-current','page');
  });
  const dialogs = $$('dialog.u-sheet');let opener;
  function closeDialogs(){dialogs.forEach(d=>{if(d.open)d.close();});}
  function show(dialog, trigger){closeDialogs();if(mobile.matches&&document.body.classList.contains('u-sidebar-open'))menu(false);opener=trigger;dialog.showModal();}
  dialogs.forEach(d=>{d.querySelector('[data-dialog-close]').addEventListener('click',()=>d.close());d.addEventListener('click',e=>{if(e.target===d){const r=d.getBoundingClientRect();if(e.clientX<r.left||e.clientX>r.right||e.clientY<r.top||e.clientY>r.bottom)d.close();}});d.addEventListener('close',()=>opener?.focus());});
  const bell=$('[data-bell]'),output=$('[data-notification-output]');let sequence=0;
  function updateUnread(count) {
    bell.querySelector('[data-unread-count]').textContent = String(count);
    let badge = bell.querySelector('.u-count');
    if (count === 0) {
      badge?.remove();
      return;
    }
    if (!badge) {
      badge = document.createElement('span');
      badge.className = 'u-count';
      badge.setAttribute('aria-hidden', 'true');
      bell.append(badge);
    }
    badge.textContent = count > 99 ? '99+' : String(count);
  }
  async function preview() {
    const current = ++sequence;
    output.textContent = label('u.loading');
    try {
      const response = await fetch('/user/notification-preview', {
        credentials: 'same-origin', cache: 'no-store', headers: {Accept: 'text/html'}
      });
      if (!response.ok || response.redirected) throw Error();
      const html = await response.text();
      if (current !== sequence) return;
      const parsed = new DOMParser().parseFromString(html, 'text/html');
      const content = parsed.querySelector('[data-preview-count]');
      const count = Number(content?.dataset.previewCount);
      if (!Number.isSafeInteger(count) || count < 0) throw Error();
      output.replaceChildren(document.importNode(content, true));
      updateUnread(count);
    } catch {
      if (current === sequence) output.textContent = label('u.load.error');
    }
  }
  bell.addEventListener('click',e=>{e.preventDefault();show($('#user-notifications'),bell);preview();});$('[data-notification-retry]').addEventListener('click',preview);
  const account=$('[data-account-open]');account.hidden=false;account.addEventListener('click',()=>show($('#user-account'),account));
  const history=$('[data-user-history]');
  if (history) {
    const items = $$('[data-history-item]'), pageSize = 10;
    const tabs = $$('[data-history-kind]');
    const previous = $('[data-history-prev]'), next = $('[data-history-next]');
    const list = $('.u-history-list');
    let kind = 'all', page = 1;
    // Both lists use ISO local submission dates. Do not reorder by a proposed visit date.
    items.sort((a,b) => b.dataset.submitted.localeCompare(a.dataset.submitted));
    for (const item of items) list.append(item);

    function filter() {
      const query = $('[data-history-search]').value.toLocaleLowerCase().trim();
      const status = $('[data-history-status]').value;
      const from = $('[data-history-from]').value, to = $('[data-history-to]').value;
      const matches = items.filter(item =>
        (kind === 'all' || item.dataset.kind === kind)
        && (!status || item.dataset.status === status)
        && (!query || item.textContent.toLocaleLowerCase().includes(query))
        && (!from || item.dataset.date >= from)
        && (!to || item.dataset.date <= to));
      const pages = Math.max(1, Math.ceil(matches.length / pageSize));
      page = Math.min(page, pages);
      const visible = new Set(matches.slice((page - 1) * pageSize, page * pageSize));
      items.forEach(item => item.hidden = !visible.has(item));
      $('.u-history-table').hidden = !matches.length;
      $('[data-history-empty]').hidden = matches.length > 0;
      $('[data-history-count]').textContent = `${matches.length} ${label('u.results')}`;
      $('[data-history-pagination]').hidden = pages === 1;
      $('[data-history-page]').textContent = `${page} / ${pages}`;
      previous.disabled = page === 1;
      next.disabled = page === pages;
    }
    function selectKind(value) {
      kind = value;
      page = 1;
      tabs.forEach(tab => tab.setAttribute('aria-pressed', String(tab.dataset.historyKind === kind)));
      filter();
    }
    tabs.forEach(tab => tab.addEventListener('click', () => selectKind(tab.dataset.historyKind)));
    history.querySelectorAll('input,select').forEach(field => field.addEventListener('input', () => {
      page = 1;
      filter();
    }));
    $('[data-history-clear]').addEventListener('click', () => {
      history.querySelectorAll('input,select').forEach(field => field.value = '');
      selectKind('all');
    });
    function turnPage(delta) {
      page += delta;
      filter();
      const first = list.querySelector('tr:not([hidden])');
      first.querySelector('a').focus({preventScroll:true});
      first.scrollIntoView({block:'start'});
    }
    previous.addEventListener('click', () => turnPage(-1));
    next.addEventListener('click', () => turnPage(1));
    document.addEventListener('redhope:language', filter);
    filter();
  }
  $$('[data-review-edit]').forEach(b=>b.addEventListener('click',()=>{const form=b.closest('form');const index=Number(b.dataset.reviewEdit);form.dispatchEvent(new CustomEvent('redhope:step',{detail:{index}}));}));
  $$('.u-video').forEach(d=>{const video=d.querySelector('video');if(video)video.volume=.24;d.addEventListener('toggle',()=>{if(!d.open)video?.pause();});});
  document.addEventListener('redhope:language',()=>{if($('#user-notifications').open)preview();$$('.u-video video').forEach(v=>[...v.textTracks].forEach(t=>t.mode=t.language===document.documentElement.lang?'showing':'disabled'));});
  if(window.visualViewport){const resize=()=>document.body.classList.toggle('u-keyboard',innerHeight-visualViewport.height>180);visualViewport.addEventListener('resize',resize);}
})();

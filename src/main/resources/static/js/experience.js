/* Progressive enhancement: form values live only in the document, never browser storage. */
(() => {
  'use strict';
  let labels = Object.fromEntries([...document.querySelectorAll('[data-i18n]')].map(element => [element.dataset.i18n, element.textContent]));
  let language = document.documentElement.lang === 'en' ? 'en' : 'my';
  let languageRequest = null;
  let languageSequence = 0;
  const forms = [];
  const text = (key, english, burmese) => labels[key] || document.querySelector(`[data-i18n="${key}"]`)?.textContent || (language === 'en' ? english : burmese) || key;
  const setText = (element, value) => { element.textContent = value; };
  const applyLanguage = () => {
    document.documentElement.lang = language;
    document.querySelectorAll('[data-i18n]').forEach(element => {
      const value = labels[element.dataset.i18n];
      if (value !== undefined) setText(element, value);
    });
    ['placeholder', 'aria-label', 'title', 'alt'].forEach(attribute => {
      document.querySelectorAll(`[data-i18n-${attribute}]`).forEach(element => {
        const key = element.getAttribute(`data-i18n-${attribute}`);
        if (labels[key] !== undefined) element.setAttribute(attribute, labels[key]);
      });
    });
    document.querySelectorAll('[data-language]').forEach(link => link.setAttribute('aria-current', String(link.dataset.language === language)));
    document.querySelectorAll('[data-hospital-en]').forEach(element => {
      const my = language === 'my';
      const value = my ? element.dataset.hospitalMy : element.dataset.hospitalEn;
      if (element.tagName === 'IMG') element.alt = value;
      else element.textContent = value;
      if (element.dataset.addressEn) element.dataset.address = my ? element.dataset.addressMy : element.dataset.addressEn;
    });
    forms.forEach(form => form.refresh());
    document.dispatchEvent(new CustomEvent('redhope:language', {detail: {language}}));
  };
  const loadLanguage = async requested => {
    const sequence = ++languageSequence;
    const response = await fetch(`/ui/language?lang=${requested}`, {credentials: 'same-origin', headers: {'Accept': 'application/json'}, cache: 'no-store'});
    if (!response.ok) throw new Error('Language unavailable');
    const result = await response.json();
    if (!result['nav.hospitals']) throw new Error('Invalid language response');
    if (sequence !== languageSequence) return;
    labels = result;
    language = requested;
    applyLanguage();
    const currentUrl = new URL(location.href);
    if (currentUrl.searchParams.has('lang')) {
      currentUrl.searchParams.set('lang', language);
      history.replaceState(null, '', currentUrl.pathname + currentUrl.search + currentUrl.hash);
    }
  };
  document.querySelectorAll('[data-language]').forEach(link => {
    // A normal GET remains available without JavaScript; retain non-sensitive search filters.
    const url = new URL(location.href);
    url.hash = '';
    url.searchParams.set('lang', link.dataset.language);
    link.href = url.pathname + url.search;
    link.addEventListener('click', async event => {
      event.preventDefault();
      if (languageRequest) return;
      const status = document.getElementById('language-status');
      try {
        languageRequest = loadLanguage(link.dataset.language);
        await languageRequest;
        if (status) setText(status, text('form.language.changed'));
      } catch (_) {
        if (status) setText(status, language === 'en' ? 'Language could not be changed. Your entries are safe. Please try again.' : 'ဘာသာစကား မပြောင်းနိုင်ပါ။ ဖြည့်ထားသောအချက်များ ရှိနေသေးသည်။ ပြန်ကြိုးစားပါ။');
      } finally { languageRequest = null; }
    });
  });

  function enhanceForm(form) {
    const steps = [...form.querySelectorAll('[data-step]')];
    const last = steps.length - 1;
    const next = form.querySelector('[data-next]');
    const back = form.querySelector('[data-back]');
    const final = form.querySelector('[data-final]');
    const ack = form.querySelector('[data-review-ack]');
    const output = form.querySelector('[data-review-output]');
    const status = form.querySelector('[data-submit-status]');
    let current = 0, dirty = form.dataset.serverErrors === 'true', submitting = false;
    const controls = step => [...step.querySelectorAll('input:not([type=hidden]),select,textarea')].filter(field => !field.disabled);
    const allControls = () => steps.flatMap(controls);
    form.noValidate = true;
    form.classList.add('rh-enhanced');

    const messageKey = field => {
      if (field.validity.valueMissing) return field.type === 'checkbox' ? 'form.checkbox.error' : field.tagName === 'SELECT' ? 'form.select.error' : 'form.required.error';
      if (field.validity.tooLong || field.validity.tooShort) return 'form.length.error';
      if (field.type === 'date') return 'form.date.error';
      return 'form.invalid.error';
    };
    function clearError(field) {
      field.removeAttribute('aria-invalid');
      const hint = form.querySelector(`[data-client-error="${field.id}"]`);
      if (hint) hint.remove();
      const described = (field.getAttribute('aria-describedby') || '').split(' ').filter(id => id && id !== `${field.id}-client-error`);
      if (described.length) field.setAttribute('aria-describedby', described.join(' ')); else field.removeAttribute('aria-describedby');
    }
    function fieldError(field) {
      clearError(field);
      field.setAttribute('aria-invalid', 'true');
      const hint = document.createElement('span');
      hint.id = `${field.id}-client-error`;
      hint.className = 'rh-field-error';
      hint.dataset.clientError = field.id;
      hint.dataset.i18n = messageKey(field);
      setText(hint, text(hint.dataset.i18n));
      field.insertAdjacentElement('afterend', hint);
      field.setAttribute('aria-describedby', `${field.getAttribute('aria-describedby') || ''} ${hint.id}`.trim());
    }
    function validate(index, focus = true) {
      const invalid = controls(steps[index]).filter(field => !field.checkValidity());
      controls(steps[index]).forEach(clearError);
      if (!invalid.length) { form.querySelector('[data-client-summary]')?.remove(); return true; }
      invalid.forEach(fieldError);
      let summary = form.querySelector('[data-client-summary]');
      if (!summary) { summary = document.createElement('div'); summary.dataset.clientSummary = ''; summary.className = 'rh-errors'; summary.setAttribute('role', 'alert'); summary.tabIndex = -1; form.prepend(summary); }
      summary.replaceChildren();
      const heading = document.createElement('h2'); heading.dataset.i18n = 'form.errors'; setText(heading, text('form.errors')); summary.append(heading);
      const list = document.createElement('ul');
      invalid.forEach(field => {
        const item = document.createElement('li'), link = document.createElement('a');
        link.href = `#${field.id}`;
        const label = field.labels?.[0]?.textContent.trim() || text(field.dataset.review || 'form.required.error');
        setText(link, `${label}: ${text(messageKey(field))}`);
        link.addEventListener('click', event => { event.preventDefault(); field.focus(); }); item.append(link); list.append(item);
      });
      summary.append(list);
      if (focus) { summary.focus(); invalid[0].focus(); }
      return false;
    }
    function review() {
      output.replaceChildren();
      form.querySelectorAll('[data-review]').forEach(field => {
        const row = document.createElement('div'), title = document.createElement('dt'), value = document.createElement('dd');
        setText(title, text(field.dataset.review));
        const shown = field.type === 'checkbox' ? text(field.checked ? 'form.yes' : 'form.no') : field.tagName === 'SELECT' ? field.selectedOptions[0]?.textContent : field.value;
        setText(value, shown || text('form.empty'));
        row.append(title, value); output.append(row);
      });
    }
    function show(index, focus = true) {
      current = Math.max(0, Math.min(last, index));
      steps.forEach((step, n) => { step.hidden = n !== current; });
      form.querySelectorAll('[data-progress]').forEach((item, n) => {
        if (n === current) item.setAttribute('aria-current', 'step'); else item.removeAttribute('aria-current');
        item.dataset.complete = String(n < current);
      });
      back.hidden = current === 0; next.hidden = current === last; final.hidden = current !== last;
      if (current === last) review();
      if (focus) { const heading = steps[current].querySelector('legend'); heading.tabIndex = -1; heading.focus(); }
    }
    form.addEventListener('input', event => {
      dirty = true;
      if (event.target !== ack) ack.checked = false;
      if (event.target.matches('input,textarea,select')) clearError(event.target);
    });
    form.addEventListener('change', event => {
      dirty = true;
      if (event.target !== ack) ack.checked = false;
      if (event.target.matches('[data-checklist]')) {
        const checked = [...form.querySelectorAll('[data-checklist]')].every(item => item.checked);
        const checklistAck = form.querySelector('[data-checklist-ack]');
        if (checklistAck) checklistAck.checked = checked;
      }
    });
    form.addEventListener('redhope:step', event => { if (current === last) { ack.checked = false; show(Number(event.detail.index)); } });
    next.addEventListener('click', () => { if (validate(current)) show(current + 1); });
    back.addEventListener('click', () => show(current - 1));
    form.addEventListener('submit', event => {
      if (submitting) { event.preventDefault(); return; }
      if (current !== last) { event.preventDefault(); if (validate(current)) show(current + 1); return; }
      for (let i = 0; i < steps.length; i++) {
        if (!validate(i, false)) { event.preventDefault(); show(i); validate(i); return; }
      }
      submitting = true; final.disabled = true; setText(status, text('form.sending'));
    });
    window.addEventListener('beforeunload', event => { if (dirty && !submitting) { event.preventDefault(); event.returnValue = ''; } });
    // Back/forward cache and browser network errors must not leave a disabled submit button.
    window.addEventListener('pageshow', () => { submitting = false; final.disabled = false; setText(status, ''); });
    document.addEventListener('click', event => {
      if (event.defaultPrevented) return;
      const link = event.target.closest('a[href]');
      if (!link || link.dataset.language || link.target === '_blank' || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey || !dirty || submitting) return;
      const target = new URL(link.href, location.href);
      if (target.pathname === location.pathname && target.search === location.search && target.hash) return;
      if (!window.confirm(text('form.leave'))) { event.preventDefault(); return; }
      dirty = false;
    });
    const invalidStep = dirty ? steps.findIndex(step => [...step.querySelectorAll('.rh-field-error')].some(error => error.textContent.trim())) : -1;
    show(invalidStep >= 0 ? invalidStep : 0, false);
    if (dirty) form.querySelector('[data-errors]')?.focus();
    return {refresh() { if (current === last) review(); allControls().filter(field => field.getAttribute('aria-invalid') === 'true').forEach(fieldError); }};
  }
  document.querySelectorAll('[data-step-form]').forEach(form => forms.push(enhanceForm(form)));
  window.redhopeText = text;
  document.querySelectorAll('[data-toggle-password]').forEach(button => button.addEventListener('click', () => {
    const input = document.getElementById(button.dataset.togglePassword);
    const visible = input.type === 'password'; input.type = visible ? 'text' : 'password';
    button.dataset.i18n = visible ? 'auth.hide' : 'auth.show'; setText(button, text(button.dataset.i18n));
    button.setAttribute('aria-pressed', String(visible));
  }));
  // Load the small local label bundle; a failed request leaves server-rendered labels usable.
  loadLanguage(language).catch(() => {});
})();

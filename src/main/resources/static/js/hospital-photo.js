(() => {
  function setup(form, picker, preview, error) {
  const card = form.querySelector('.ops-preview');
  function refresh() {
    if (!card) return;
    const value = key => form.elements.namedItem(key)?.value.trim();
    for (const lang of ['en','my']) {
      const text = ['name','address','township','city','region'].map(key =>
        (lang === 'my' && value(key + 'My')) || value(key));
      const row = card.querySelector('[lang=' + lang + ']');
      row.querySelector('h4').textContent = text[0];
      row.querySelector('address').textContent = text.slice(1).filter(Boolean).join(', ');
    }
    const call = card.querySelector('[data-call]');
    const phone = value('contactPhone');
    call.textContent = phone;
    call.hidden = !phone;
    call.href = 'tel:' + phone.replace(/[^+0-9]/g, '');
    const map = card.querySelector('[data-map]');
    const location = ['name','address','township','region'].map(value).filter(Boolean);
    map.hidden = !location.length;
    map.href = 'https://www.google.com/maps/search/?api=1&query=' + encodeURIComponent(location.join(', '));
  }
  refresh();
  form.addEventListener('input', refresh);
  form.closest('.modal').addEventListener('shown.bs.modal', refresh);
  const submit = form.querySelector('[type=submit]');
  function publication() {
    form.querySelectorAll('[data-public-field]').forEach(field => {
      field.hidden = !form.elements.publish.checked;
      field.querySelector('input').required = !field.hidden;
    });
  }
  if (form.elements.publish) {
    form.elements.publish.addEventListener('change', publication);
    publication();
  }
  let revision = 0;
  if (!form.elements.publish) form.closest('.modal').addEventListener('hidden.bs.modal', () => {
    revision++;
    picker.value = form.elements.photoData.value = '';
    preview.hidden = error.hidden = true;
    submit.disabled = false;
  });
  picker.addEventListener('change', async () => {
    const file = picker.files[0];
    const current = ++revision;
    preview.hidden = error.hidden = true;
    form.elements.photoData.value = '';
    submit.disabled = Boolean(file);
    if (!file) return;
    try {
      if (file.size > 10 * 1024 * 1024 || !['image/jpeg','image/png','image/webp'].includes(file.type)) throw Error();
      const photo = await createImageBitmap(file);
      if (current !== revision) { photo.close(); return; }
      const canvas = document.createElement('canvas');
      const scale = Math.min(1, 1200 / Math.max(photo.width, photo.height));
      canvas.width = Math.round(photo.width * scale);
      canvas.height = Math.round(photo.height * scale);
      canvas.getContext('2d').drawImage(photo, 0, 0, canvas.width, canvas.height);
      photo.close();
      const data = canvas.toDataURL('image/jpeg', 0.82);
      if (data.length > 900000 || !data.startsWith('data:image/jpeg;base64,')) throw Error();
      form.elements.photoData.value = data.split(',')[1];
      preview.src = data;
      preview.hidden = false;
    } catch {
      if (current !== revision) return;
      picker.value = '';
      error.hidden = false;
    } finally {
      if (current === revision) submit.disabled = false;
    }
  });
  form.addEventListener('submit', event => {
    if (submit.disabled || (picker.files.length && !form.elements.photoData.value)) event.preventDefault();
  });
  }
  const byId = id => document.getElementById(id);
  setup(byId('addHospitalForm'), byId('hospitalPhoto'), byId('photoPreview'), byId('photoError'));
  setup(byId('editHospitalForm'), byId('editPhoto'), byId('editPreview'), byId('editError'));
})();

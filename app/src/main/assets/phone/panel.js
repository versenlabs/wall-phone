'use strict';
// The phone's control panel. Rules live in Java (Policy, Door); the page draws what
// it's told and shows refusals. Opened in a plain browser it runs against a mock,
// which is how it gets checked at 480x854 without a phone. A "preview" note shows then.

const $ = (id) => document.getElementById(id);

function makeMock() {
  const MIN = 60000;
  const st = {
    armed: false,
    health: { serviceEnabled: true, serviceConnected: true, writeSecure: true, overlay: true, admin: true, camera: true, ok: true },
    hardLock: false, hardLockActive: false, settingsMs: 0, lastPcSyncWall: Date.now() - 12 * MIN,
    settings: { requiredSeconds: 60, unlockMinutes: 10, disarmSeconds: 60, disarmDelayHours: 24 },
    holds: [
      { pkg: 'com.android.vending', label: 'Google Play Store', source: 'store', stareSeconds: 60, unlockMinutes: 10, openMs: 0 },
      { pkg: 'com.brave.browser', label: 'Brave', source: 'browser', stareSeconds: 60, unlockMinutes: 10, openMs: 7 * MIN },
      { pkg: 'com.some.game', label: 'A new app with quite a long name', source: 'new', stareSeconds: 60, unlockMinutes: 10, openMs: 0 },
    ],
    sites: [
      { host: 'youtube.com', fromPc: true, openMs: 0 },
      { host: 'reddit.com', fromPc: true, openMs: 0 },
      { host: 'substack.com', fromPc: false, openMs: 0 },
    ],
    door: { stage: 'none' },
    addable: [{ pkg: 'com.instagram.android', label: 'Instagram' }, { pkg: 'com.example.bank', label: 'Bank' }],
  };
  const frozen = 'hard lock is on: this needs the settings door';
  const sync = () => { st.hardLockActive = st.hardLock && st.armed && st.settingsMs === 0; };
  const api = {
    getState() {},
    arm() { st.armed = true; },
    stopHolding() { if (st.hardLockActive) return frozen; st.armed = false; },
    addHold(pkg) {
      const i = st.addable.findIndex((a) => a.pkg === pkg);
      const [a] = st.addable.splice(i, 1);
      st.holds.push({ pkg, label: a.label, source: 'user', stareSeconds: 60, unlockMinutes: 10, openMs: 0 });
    },
    removeHold(pkg) { if (st.hardLockActive) return frozen; st.holds = st.holds.filter((h) => h.pkg !== pkg); },
    addSite(host) { if (!/\./.test(host)) return "that isn't a site"; st.sites.push({ host, fromPc: false, openMs: 0 }); },
    removeSite(host) {
      if (st.sites.find((s) => s.host === host).fromPc) return 'this site comes from the Wall on your PC: remove it there';
      if (st.hardLockActive) return frozen;
      st.sites = st.sites.filter((s) => s.host !== host);
    },
    setSettings(p) { if (st.hardLockActive) return frozen; Object.assign(st.settings, p); },
    setHardLock(on) { if (!on && st.hardLockActive) return frozen; st.hardLock = on; },
    closeWindow(key) { const h = st.holds.find((x) => 'app:' + x.pkg === key); if (h) h.openMs = 0; },
    request(reason) { if (!reason.trim()) return 'write the reason first'; st.door = { stage: 'pending', ripeInMs: 23.5 * 60 * MIN, expiresInMs: 24.5 * 60 * MIN, reason }; },
    cancelRequest() { st.door = { stage: 'none' }; },
    confirmRequest() { st.door = { stage: 'none' }; st.settingsMs = 10 * MIN; },
    closeSettings() { st.settingsMs = 0; },
    stare({ kind, id }) { if (kind === 'app') st.holds.find((h) => h.pkg === id).openMs = 10 * MIN; else st.sites.find((s) => s.host === id).openMs = 10 * MIN; },
  };
  window.mock = { st, sync, ripen() { st.door.stage = 'ready'; st.door.ripeInMs = 0; st.door.expiresInMs = 60 * MIN; } };
  return {
    call(method, raw) {
      const err = api[method](JSON.parse(raw));
      sync();
      return JSON.stringify(err ? { ok: false, error: err } : { ok: true, state: st });
    },
  };
}

const native = window.WallNative || makeMock();

function call(method, arg, msgEl) {
  const res = JSON.parse(native.call(method, JSON.stringify(arg === undefined ? null : arg)));
  if (!res.ok) {
    if (msgEl) say(msgEl, res.error);
    return null;
  }
  if (res.state) render(res.state);
  return res;
}

function say(el, text, good) {
  el.textContent = text;
  el.classList.toggle('good', !!good);
  clearTimeout(el._t);
  el._t = setTimeout(() => { el.textContent = ''; }, 4000);
}

const mins = (ms) => Math.ceil(ms / 60000);
function span(ms) {
  const m = mins(ms);
  if (m < 60) return `${m} min`;
  const h = Math.floor(m / 60);
  return m % 60 ? `${h} h ${m % 60} min` : `${h} h`;
}

function el(tag, cls, text) {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  if (text !== undefined) e.textContent = text;
  return e;
}

const SOURCE = { store: 'installs apps', browser: 'browser', new: 'installed after setup', user: '' };

function renderHolds(s) {
  const box = $('holds');
  box.replaceChildren();
  if (!s.holds.length) box.append(el('div', 'empty', 'nothing is held'));
  for (const h of s.holds) {
    const row = el('div', 'row');
    const name = el('div', 'grow', h.label);
    name.append(el('span', 'sub', [SOURCE[h.source], `${h.stareSeconds} s for ${h.unlockMinutes} min`].filter(Boolean).join(' · ')));
    row.append(name);
    if (h.openMs > 0) {
      row.append(el('span', 'badge open', `open ${mins(h.openMs)}m`));
      const close = el('button', '', 'CLOSE');
      close.onclick = () => call('closeWindow', 'app:' + h.pkg, $('holds-msg'));
      row.append(close);
    } else {
      const stare = el('button', '', 'STARE');
      stare.disabled = !s.armed;
      stare.onclick = () => call('stare', { kind: 'app', id: h.pkg }, $('holds-msg'));
      row.append(stare);
    }
    const drop = el('button', 'danger', 'LET GO');
    drop.disabled = s.hardLockActive;
    drop.onclick = () => call('removeHold', h.pkg, $('holds-msg'));
    row.append(drop);
    box.append(row);
  }
  $('holds-note').hidden = !s.hardLockActive;
  const sel = $('add-app');
  sel.replaceChildren();
  if (!s.addable.length) sel.append(new Option('every app is held', ''));
  for (const a of s.addable) sel.append(new Option(a.label, a.pkg));
  $('add-app-btn').disabled = !s.addable.length;
}

function renderSites(s) {
  const box = $('sites');
  box.replaceChildren();
  if (!s.sites.length) box.append(el('div', 'empty', 'no sites are walled'));
  for (const c of s.sites) {
    const row = el('div', 'row');
    const name = el('div', 'grow', c.host);
    if (c.fromPc) name.append(el('span', 'sub', 'from the Wall on your PC'));
    row.append(name);
    if (c.openMs > 0) {
      row.append(el('span', 'badge open', `open ${mins(c.openMs)}m`));
      const close = el('button', '', 'CLOSE');
      close.onclick = () => call('closeWindow', 'site:' + c.host, $('sites-msg'));
      row.append(close);
    }
    if (!c.fromPc) {
      const drop = el('button', 'danger', 'REMOVE');
      drop.disabled = s.hardLockActive;
      drop.onclick = () => call('removeSite', c.host, $('sites-msg'));
      row.append(drop);
    }
    box.append(row);
  }
}

const HEALTH = [
  ['serviceEnabled', 'accessibility service on'],
  ['serviceConnected', 'accessibility service running'],
  ['writeSecure', 'can turn itself back on'],
  ['overlay', 'can open over other apps'],
  ['admin', 'protected from uninstall'],
];

function renderSetup(s) {
  $('setup').hidden = s.armed && s.health.ok;
  const box = $('health');
  box.replaceChildren();
  for (const [key, text] of HEALTH) {
    const line = el('div', '', `${s.health[key] ? 'ok ' : 'no '} ${text}`);
    line.className = s.health[key] ? 'ok' : 'bad';
    box.append(line);
  }
  $('arm').hidden = s.armed;
  $('arm').disabled = !s.health.ok;
  $('setup-note').textContent = s.health.ok
    ? 'Holding starts now: the store, the package installer and every browser. Apps installed after this land held.'
    : 'Plug the phone into your PC and use INSTALL on the PHONE card in the Wall. It grants these over USB.';
}

function renderSettings(s) {
  // never overwrite a field being typed in
  const put = (id, v) => { if (document.activeElement !== $(id)) $(id).value = v; };
  put('s-stare', s.settings.requiredSeconds);
  put('s-minutes', s.settings.unlockMinutes);
  put('s-door', s.settings.disarmSeconds);
  put('s-notice', s.settings.disarmDelayHours);
  for (const id of ['s-stare', 's-minutes', 's-door', 's-notice', 's-save']) $(id).disabled = s.hardLockActive;
  $('settings-note').hidden = !s.hardLockActive;
}

function renderLock(s) {
  $('lock-off').hidden = s.hardLock;
  $('lock-on-view').hidden = !s.hardLock;
  const stage = s.door.stage;
  const inWindow = s.settingsMs > 0;
  $('door-window').hidden = !inWindow;
  $('door-none').hidden = inWindow || stage !== 'none' || !s.hardLockActive;
  $('door-pending').hidden = inWindow || stage !== 'pending';
  $('door-ready').hidden = inWindow || stage !== 'ready';
  if (inWindow) $('door-window-text').textContent = `settings are open for ${span(s.settingsMs)}. Hard lock comes back by itself.`;
  if (stage === 'pending') $('door-pending-text').textContent = `requested. Ready in ${span(s.door.ripeInMs)} of phone-on time.`;
  if (stage === 'ready') $('door-ready-text').textContent = `ready for another ${span(s.door.expiresInMs)}.`;
}

function render(s) {
  const open = s.holds.filter((h) => h.openMs > 0).length;
  const strip = $('strip');
  const parts = [`${s.holds.length} app${s.holds.length === 1 ? '' : 's'} held`];
  if (open) parts.push(`${open} open`);
  if (s.hardLockActive) parts.push('hard lock on');
  strip.textContent = !s.armed ? 'not holding yet' : parts.join(' · ');
  strip.classList.toggle('locked', s.hardLockActive);
  if (!s.health.ok && s.armed) {
    strip.textContent = 'something switched off: see below';
    strip.classList.add('locked');
  }
  renderSetup(s);
  renderHolds(s);
  renderSites(s);
  renderSettings(s);
  renderLock(s);
  $('stop-card').hidden = !s.armed || s.hardLockActive;
  $('pc-sync').textContent = s.lastPcSyncWall
    ? `last synced with the PC ${new Date(s.lastPcSyncWall).toLocaleString()}`
    : 'not synced with a PC yet';
  if (!window.WallNative) $('pc-sync').textContent += ' · preview';
}

$('arm').onclick = () => call('arm', null, $('setup-msg'));
$('stop-holding').onclick = () => call('stopHolding', null, $('stop-msg'));
$('add-app-btn').onclick = () => { if ($('add-app').value) call('addHold', $('add-app').value, $('holds-msg')); };
$('add-site-btn').onclick = () => {
  if (call('addSite', $('add-site').value, $('sites-msg'))) $('add-site').value = '';
};
$('s-save').onclick = () => {
  const res = call('setSettings', {
    requiredSeconds: Number($('s-stare').value),
    unlockMinutes: Number($('s-minutes').value),
    disarmSeconds: Number($('s-door').value),
    disarmDelayHours: Number($('s-notice').value),
  }, $('settings-msg'));
  if (res) say($('settings-msg'), 'saved', true);
};
$('lock-on').onclick = () => {
  if ($('lock-word').value.trim().toUpperCase() !== 'HOLD') return say($('lock-msg'), 'type HOLD to arm it');
  if (call('setHardLock', true, $('lock-msg'))) $('lock-word').value = '';
};
$('door-request').onclick = () => {
  if (call('request', $('door-reason').value, $('lock-msg'))) $('door-reason').value = '';
};
$('door-cancel').onclick = $('door-cancel2').onclick = () => call('cancelRequest', null, $('lock-msg'));
$('door-stare').onclick = () => call('confirmRequest', null, $('lock-msg'));
$('door-close').onclick = () => call('closeSettings', null, $('lock-msg'));
$('lock-off-btn').onclick = () => call('setHardLock', false, $('lock-msg'));

window.refresh = () => call('getState');
window.refresh();
setInterval(window.refresh, 15000);

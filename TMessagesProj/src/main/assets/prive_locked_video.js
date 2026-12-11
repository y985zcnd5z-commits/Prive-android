/* PRIVE t3161 (Android): LOCKED (paid) videos in website chats (/bridge page), same as Prive+ for iPhone.
   The Prive server marks a message with locked_video {video_id, price_coins, owned}; media[0] is only a short teaser.
   Locked: blurred teaser, lock, badge "N coins", button "Unlock for N coins". Owned: badge "Unlocked", "Play full video".
   Team / creator side: read-only card. Unlock / play / Stars go through the Prive server with the page's own Prive session:
   POST /api/bridge/:id/messages/:msgId/locked/unlock | play | stars-link, GET .../locked/stars. The phone never decides ownership.
   Native: window.PriveLockedVideo.play(url) (in-app player), .openTelegram(link) (Stars invoice in Prive+), .openSite(url). Generic. */
(function () {
  if (window.__pvLockedT3161) return; window.__pvLockedT3161 = 1;
  var D = document, Q = new URLSearchParams(location.search), ID = Q.get('c') || '';
  if (!ID) return;
  var LV = {}, AI = {}, MEDIA = {}, CONV = null, BUSY = {}, CARDS = {}, POLLS = {}, STARS = {}, sheet = null;
  var NATIVE = window.PriveLockedVideo || null;
  var LOG = function (t) { try { NATIVE && NATIVE.log && NATIVE.log(String(t)); } catch (e) { } };
  var LOCK = '<svg width="24" height="24" viewBox="0 0 24 24" fill="currentColor"><path d="M12 2a5 5 0 0 0-5 5v3H6a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-8a2 2 0 0 0-2-2h-1V7a5 5 0 0 0-5-5zm-3 8V7a3 3 0 1 1 6 0v3H9z"/></svg>';
  var OPEN = '<svg width="24" height="24" viewBox="0 0 24 24" fill="currentColor"><path d="M17 2a5 5 0 0 0-5 5v3H6a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-8a2 2 0 0 0-2-2h-4V7a3 3 0 1 1 6 0v1h2V7a5 5 0 0 0-5-5z"/></svg>';
  var PLAY = '<svg width="13" height="13" viewBox="0 0 24 24" fill="currentColor"><path d="M7 4.5v15a1 1 0 0 0 1.5.86l12-7.5a1 1 0 0 0 0-1.72l-12-7.5A1 1 0 0 0 7 4.5z"/></svg>';
  var CARD_I = '<svg width="26" height="26" viewBox="0 0 24 24" fill="currentColor"><path d="M2 6a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v2H2V6zm0 4h20v8a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2v-8zm3 5v2h5v-2H5z"/></svg>';
  var PERSON_I = '<svg width="28" height="28" viewBox="0 0 24 24" fill="currentColor"><path d="M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm0 4a3.5 3.5 0 1 1 0 7 3.5 3.5 0 0 1 0-7zm0 14a8 8 0 0 1-6.2-2.95C7 15.3 9.4 14.5 12 14.5s5 .8 6.2 2.55A8 8 0 0 1 12 20z"/></svg>';
  var DOC_I = '<svg width="26" height="26" viewBox="0 0 24 24" fill="currentColor"><path d="M6 2h8l6 6v12a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2zm7 1.5V9h5.5L13 3.5zM8 13v2h8v-2H8zm0 4v2h6v-2H8z"/></svg>';
  var st = D.createElement('style');
  st.textContent = [
    '.pv-lv{position:relative;width:240px;max-width:68vw;aspect-ratio:1/1;border-radius:14px;overflow:hidden;background:#29191F;margin:2px 0 4px;cursor:pointer;user-select:none;-webkit-user-select:none}',
    '.pv-lv-t{position:absolute;inset:0;width:100%;height:100%;object-fit:cover;pointer-events:none}',
    '.pv-lv.lk .pv-lv-t{filter:blur(22px) brightness(.8);transform:scale(1.15)}',
    '.pv-lv-sh{position:absolute;inset:0;background:rgba(0,0,0,.25)}',
    '.pv-lv-disc{position:absolute;left:50%;top:36%;width:56px;height:56px;margin:-28px 0 0 -28px;border-radius:50%;background:rgba(0,0,0,.45);border:1px solid rgba(255,255,255,.35);color:#fff;display:flex;align-items:center;justify-content:center}',
    '.pv-lv-cap{position:absolute;left:12px;right:12px;top:calc(36% + 38px);text-align:center;color:rgba(255,255,255,.92);font:600 13px/18px system-ui,sans-serif}',
    '.pv-lv-badge{position:absolute;left:10px;top:10px;height:20px;line-height:20px;padding:0 8px;border-radius:10px;background:rgba(0,0,0,.5);color:#fff;font:700 11.5px system-ui,sans-serif}',
    '.pv-lv-btn{position:absolute;left:50%;bottom:40px;transform:translateX(-50%);min-width:170px;max-width:calc(100% - 32px);height:38px;border:0;border-radius:19px;padding:0 20px;font:600 15px system-ui,sans-serif;background:var(--pvlv-acc);color:var(--pvlv-on);display:flex;align-items:center;justify-content:center;gap:6px;white-space:nowrap}',
    '.pv-lv.own .pv-lv-btn{background:rgba(255,255,255,.92);color:#1C0A0D}',
    '.pv-lv-btn[disabled]{opacity:.75}',
    '.pv-lv-spin{width:14px;height:14px;border-radius:50%;border:2px solid currentColor;border-right-color:transparent;animation:pvlvs .8s linear infinite}',
    '@keyframes pvlvs{to{transform:rotate(360deg)}}',
    '.pv-lvs{position:fixed;inset:0;z-index:2147483000}',
    '.pv-lvs-dim{position:absolute;inset:0;background:rgba(0,0,0,.45);opacity:0;transition:opacity .25s}',
    '.pv-lvs.on .pv-lvs-dim{opacity:1}',
    '.pv-lvs-card{position:absolute;left:50%;bottom:0;width:100%;max-width:480px;transform:translate(-50%,100%);transition:transform .28s ease-out;background:var(--pop,#1A140C);color:var(--fg,#F8F0DC);border-radius:22px 22px 0 0;padding:8px 20px calc(12px + env(safe-area-inset-bottom));box-sizing:border-box;text-align:center;font-family:system-ui,sans-serif}',
    '.pv-lvs.on .pv-lvs-card{transform:translate(-50%,0)}',
    '.pv-lvs-grab{width:36px;height:5px;border-radius:2.5px;margin:0 auto 12px;background:var(--muted,#B4A68A);opacity:.4}',
    '.pv-lvs-ic{height:34px;color:var(--pvlv-acc);display:flex;align-items:center;justify-content:center;margin-bottom:8px}',
    '.pv-lvs-t{font:700 19px/24px system-ui,sans-serif;margin-bottom:6px}',
    '.pv-lvs-m{font:14.5px/1.35 system-ui,sans-serif;color:var(--muted,#B4A68A);margin-bottom:18px}',
    '.pv-lvs-b{display:block;width:100%;height:50px;border:0;border-radius:14px;margin-bottom:10px;font:600 16.5px system-ui,sans-serif;background:var(--sec,#241C10);color:var(--fg,#F8F0DC)}',
    '.pv-lvs-b.p{background:var(--pvlv-acc);color:var(--pvlv-on)}',
    '.pv-lvs-x{display:block;width:100%;height:44px;border:0;background:none;font:500 16px system-ui,sans-serif;color:var(--muted,#B4A68A)}',
    '.pv-ai{font:600 11.5px/15px system-ui,sans-serif;opacity:.85;margin:0 0 2px}',
    '.pv-lvs-sp{margin:4px auto 14px;width:22px;height:22px;border-radius:50%;border:2.5px solid var(--muted,#B4A68A);border-right-color:transparent;animation:pvlvs .8s linear infinite}'
  ].join('');
  /* Same accent as Prive+ for iPhone (PriveGoldChat.gold / onGold): crimson + white by day, pink + dark ink at night.
     The bridge page forces dark text on everything inside fan-side bubbles with !important, so the card's own colours
     are pinned here with a 3-id selector (the page itself uses #chat ... !important) + !important. */
  /* follow the theme the page itself shows (bridge.html sets html[data-theme] = light | noir), else the URL, else the system */
  var pageTheme = function () { var t = D.documentElement.getAttribute('data-theme') || Q.get('theme') || ''; return t ? !/^(light|day)$/i.test(t) : !!(window.matchMedia && matchMedia('(prefers-color-scheme: dark)').matches); };
  var NIGHT = pageTheme();
  var K = 'html body .pv-lv:not(#pv_x):not(#pv_y):not(#pv_z)';
  st.textContent += [
    ':root{--pvlv-acc:' + (NIGHT ? '#F06C7E' : '#C4193A') + ';--pvlv-on:' + (NIGHT ? '#1C0A0D' : '#FFFFFF') + '}',
    K + ' .pv-lv-cap{color:rgba(255,255,255,.92)!important}',
    K + ' .pv-lv-badge,' + K + ' .pv-lv-badge *{color:#fff!important}',
    K + ' .pv-lv-disc{color:#fff!important}',
    K + ' .pv-lv-btn,' + K + ' .pv-lv-btn *{color:var(--pvlv-on)!important}',
    K + ' .pv-lv-btn{background:var(--pvlv-acc)!important}',
    K + '.own .pv-lv-btn{background:rgba(255,255,255,.92)!important}',
    K + '.own .pv-lv-btn,' + K + '.own .pv-lv-btn *{color:#1C0A0D!important}',
    /* time pill the page lays over a media-only bubble: white on its dark pill, like iPhone */
    'html body .bub.pvm-only:has(> .pv-lv):not(#pv_x):not(#pv_y):not(#pv_z) > .meta,html body .bub.pvm-only:has(> .pv-lv):not(#pv_x):not(#pv_y):not(#pv_z) > .meta *{color:#fff!important}'
  ].join('');
  (D.head || D.documentElement).appendChild(st);
  var acc = function () { var n = pageTheme(); D.documentElement.style.setProperty('--pvlv-acc', n ? '#F06C7E' : '#C4193A'); D.documentElement.style.setProperty('--pvlv-on', n ? '#1C0A0D' : '#FFFFFF'); };
  acc(); try { new MutationObserver(acc).observe(D.documentElement, { attributes: true, attributeFilter: ['data-theme', 'class'] }); } catch (e) { }

  var coins = function (v) {
    v = Number(v); if (!isFinite(v) || v < 0) return 'coins';
    var n = (Math.round(v * 100) / 100).toString();
    return n + (Math.abs(v - 1) < 0.0001 ? ' coin' : ' coins');
  };
  var toast = function (t) { if (typeof window.toast === 'function') window.toast(t); else { var d = D.createElement('div'); d.className = 'toast'; d.textContent = t; D.body.appendChild(d); setTimeout(function () { d.remove(); }, 2200); } };
  var token = function () { try { return localStorage.getItem('prive_token') || ''; } catch (e) { return ''; } };
  var isFan = function () { return !!CONV && CONV.role === 'fan'; };

  /** One locked-video call; resolves {status, json}; no connection -> status 0. */
  function call(msgId, action) {
    var p = '/api/bridge/' + encodeURIComponent(ID) + '/messages/' + encodeURIComponent(msgId) + '/locked/' + action;
    var get = action === 'stars';
    var h = { 'Authorization': 'Bearer ' + token() };
    if (!get) h['Content-Type'] = 'application/json';
    return (window.__pvFetch || fetch)(p, { method: get ? 'GET' : 'POST', headers: h, body: get ? undefined : '{}' }).then(function (r) {
      return r.json().catch(function () { return {}; }).then(function (j) { LOG('locked: ' + action + ' ' + r.status); return { status: r.status, json: j || {} }; });
    }).catch(function () { LOG('locked: ' + action + ' offline'); return { status: 0, json: {} }; });
  }
  var R = {
    ok: function (r) { return r.status === 200; },
    owned: function (r) { return r.json.owned === true; },
    url: function (r, k) { var u = r.json[k || 'url']; if (typeof u !== 'string') return null; try { var x = new URL(u); return (x.protocol === 'https:' || (NATIVE && NATIVE.allowHttp && NATIVE.allowHttp() && x.protocol === 'http:')) ? x.href : null; } catch (e) { return null; } },
    msg: function (r) { var m = r.json.message; return typeof m === 'string' && m.trim() ? m.trim() : null; },
    insufficient: function (r) { return r.status === 409 && (r.json.error === 'insufficient' || r.json.error === 'insufficient_coins'); },
    signIn: function (r) { return r.status === 409 && (r.json.error === 'site_sign_in' || r.json.error === 'sign_in'); },
    terms: function (r) { return R.signIn(r) && r.json.reason === 'terms_required'; },
    stars: function (r) { var s = Number(r.json.stars); return isFinite(s) && s > 0 ? Math.round(s) : null; }
  };

  // ---- data: the page's own chat answers (fetch hook) + one read of our own ----
  function ingest(j) {
    if (!j || !j.conversation || !Array.isArray(j.messages)) return;
    CONV = j.conversation;
    j.messages.forEach(function (m) {
      // t3130: "AI reply" tag on messages the site marks ai:true (label text from the payload, "AI reply" fallback)
      if (m && (m.ai === true || m.ai === 1)) { var al = (typeof m.label === 'string' && m.label.trim()) || (typeof m.ai_label === 'string' && m.ai_label.trim()) || 'AI reply'; AI[m.id] = al; } else if (m) delete AI[m.id];
      var lk = m && m.locked_video;
      if (!lk || typeof lk !== 'object') { if (m && LV[m.id]) delete LV[m.id]; return; }
      var owned = lk.owned === true || lk.owned === 1;
      LV[m.id] = { video_id: String(lk.video_id || ''), price: lk.price_coins == null ? null : Number(lk.price_coins), owned: owned || !!(LV[m.id] && LV[m.id].ownedLocal) };
      MEDIA[m.id] = (m.media || [])[0] || null;
    });
    schedule();
  }
  var BASE = '/api/bridge/' + encodeURIComponent(ID);
  if (!window.__pvFetch) {
    var of = window.fetch; window.__pvFetch = of;
    window.fetch = function (input, init) {
      var p = of.apply(this, arguments);
      try {
        var u = typeof input === 'string' ? input : (input && input.url) || '';
        var path = new URL(u, location.href).pathname;
        var meth = ((init && init.method) || (input && input.method) || 'GET').toUpperCase();
        if (meth === 'GET' && (path === BASE || path === decodeURIComponent(BASE))) p.then(function (r) { r.clone().json().then(ingest).catch(function () { }); }).catch(function () { });
      } catch (e) { }
      return p;
    };
  }
  function refetch() { (window.__pvFetch || fetch)(BASE, { headers: { 'Authorization': 'Bearer ' + token() } }).then(function (r) { return r.json(); }).then(ingest).catch(function () { }); }
  refetch();

  // ---- cards ----
  function card(id) {
    var c = CARDS[id];
    if (!c) {
      c = D.createElement('div'); c.className = 'pv-lv'; c.setAttribute('role', 'button'); c.dataset.lv = id;
      c.innerHTML = '<video class="pv-lv-t" muted playsinline preload="metadata"></video><div class="pv-lv-sh"></div><div class="pv-lv-badge"></div><div class="pv-lv-disc"></div><div class="pv-lv-cap"></div><button class="pv-lv-btn" type="button"></button>';
      c.addEventListener('click', function (e) { e.preventDefault(); e.stopPropagation(); tapped(id); }, true);
      c.addEventListener('contextmenu', function (e) { e.stopPropagation(); }, true);
      CARDS[id] = c;
    }
    var lk = LV[id], fan = isFan(), busy = BUSY[id], own = lk.owned;
    c.className = 'pv-lv ' + (own ? 'own' : 'lk');
    var t = c.querySelector('.pv-lv-t'), md = MEDIA[id];
    var src = md && md.url ? md.url : '';
    if (md && (md.type === 'image' || md.type === 'photo')) { if (t.tagName !== 'IMG') { var im = D.createElement('img'); im.className = 'pv-lv-t'; t.replaceWith(im); t = im; } }
    if (src && t.getAttribute('src') !== src) t.setAttribute('src', src + (t.tagName === 'VIDEO' && src.indexOf('#') < 0 ? '#t=0.1' : ''));
    c.querySelector('.pv-lv-badge').textContent = own ? 'Unlocked' : coins(lk.price);
    var disc = c.querySelector('.pv-lv-disc'); disc.style.display = own && fan ? 'none' : ''; disc.innerHTML = own ? OPEN : LOCK;
    var cap = c.querySelector('.pv-lv-cap'), ct = own ? (fan ? '' : 'Unlocked video') : 'Locked video';
    cap.textContent = ct; cap.style.display = ct ? '' : 'none';
    var b = c.querySelector('.pv-lv-btn');
    b.style.display = fan ? '' : 'none';
    b.disabled = !!busy;
    b.innerHTML = busy ? '<span class="pv-lv-spin"></span><span></span>' : (own ? PLAY + '<span></span>' : '<span></span>');
    b.lastChild.textContent = busy || (own ? 'Play full video' : 'Unlock for ' + coins(lk.price));
    c.setAttribute('aria-label', own ? 'Unlocked video' : 'Locked video, ' + coins(lk.price));
    return c;
  }

  function decorate() {
    Object.keys(AI).forEach(function (id) {
      var bub = D.querySelector('.bub[data-m="' + (window.CSS && CSS.escape ? CSS.escape(String(id)) : String(id)) + '"]');
      if (!bub) return;
      var tag = bub.querySelector('.pv-ai');
      if (!tag) { tag = D.createElement('div'); tag.className = 'pv-ai'; var nm = bub.querySelector('.who, .nm, .name'); if (nm && nm.parentNode === bub) nm.after(tag); else bub.insertBefore(tag, bub.firstChild); }
      if (tag.textContent !== '\u2728 ' + AI[id]) tag.textContent = '\u2728 ' + AI[id];
    });
    Object.keys(LV).forEach(function (id) {
      var bub = D.querySelector('.bub[data-m="' + (window.CSS && CSS.escape ? CSS.escape(String(id)) : String(id)) + '"]');
      if (!bub) return;
      var c = card(id);
      if (c.parentNode && bub.contains(c)) return hideTeaser(bub, c);
      var first = bub.querySelector('.md, .tg-v, video, .pv-media');
      var anchor = first ? (first.closest('.md') || first) : null;
      if (anchor && anchor.parentNode) anchor.parentNode.insertBefore(c, anchor); else bub.insertBefore(c, bub.firstChild);
      hideTeaser(bub, c);
    });
  }
  // the page's own playable teaser is never shown (and never grouped): only our card
  function hideTeaser(bub, c) {
    bub.querySelectorAll('.md, .tg-v').forEach(function (n) { if (n !== c && !c.contains(n) && !n.contains(c)) { n.style.display = 'none'; var v = n.querySelector('video'); if (v) { try { v.pause(); } catch (e) { } } } });
  }
  var tmr = 0;
  function schedule() { if (tmr) return; tmr = setTimeout(function () { tmr = 0; decorate(); }, 30); }
  var L = D.getElementById('cMsgs');
  if (L && window.MutationObserver) new MutationObserver(function () { if (Object.keys(LV).length || Object.keys(AI).length) schedule(); }).observe(L, { childList: true, subtree: true });

  function setBusy(id, t) { if (t) BUSY[id] = t; else delete BUSY[id]; if (LV[id]) card(id); }
  function markOwned(id) { if (LV[id]) { LV[id].owned = true; LV[id].ownedLocal = true; card(id); } setTimeout(refetch, 300); }

  // ---- flows (same as iPhone) ----
  function tapped(id) {
    var lk = LV[id];
    if (!lk || !isFan() || BUSY[id]) return;
    LOG('locked: tap owned=' + lk.owned);
    if (lk.owned) return play(id);
    openSheet(id);
  }

  function play(id) {
    setBusy(id, 'Loading\u2026');
    call(id, 'play').then(function (r) {
      setBusy(id, null);
      var u = R.url(r);
      if (R.ok(r) && u) return playURL(u);
      if (R.signIn(r)) return toast(R.terms(r) ? (R.msg(r) || 'Accept the Terms on the website first.') : 'Sign in on the website first.');
      toast(R.msg(r) || (r.status === 0 ? 'No connection. Try again.' : 'Couldn\u2019t play this video. Try again.'));
    });
  }
  function playURL(u) { LOG('locked: full video player'); if (NATIVE && NATIVE.play) NATIVE.play(u); else window.open(u, '_blank'); }

  function siteHome() { var s = CONV && CONV.site; return s && s.domain ? 'https://' + s.domain + '/' : null; }
  function ownSite(u) {
    try { var h = new URL(u).hostname.toLowerCase(), s = CONV && CONV.site || {}, hosts = (s.ownHosts || []).concat(s.domain ? [s.domain] : []);
      return hosts.some(function (x) { x = String(x || '').toLowerCase().replace(/^\*\./, ''); return x && (h === x || h.slice(-x.length - 1) === '.' + x); }); } catch (e) { return false; }
  }
  function openSite(u) { var t = u && ownSite(u) ? u : siteHome(); if (!t) return; if (NATIVE && NATIVE.openSite) NATIVE.openSite(t); else window.open(t, '_blank'); }

  function openSheet(id) {
    if (sheet) return;
    var lk = LV[id];
    sheet = { id: id, el: D.createElement('div'), state: null };
    sheet.el.className = 'pv-lvs';
    sheet.el.innerHTML = '<div class="pv-lvs-dim"></div><div class="pv-lvs-card" role="dialog"><div class="pv-lvs-grab"></div><div class="pv-lvs-ic"></div><div class="pv-lvs-t"></div><div class="pv-lvs-m"></div><div class="pv-lvs-bs"></div><button class="pv-lvs-x" type="button">Cancel</button></div>';
    sheet.el.querySelector('.pv-lvs-dim').onclick = closeSheet;
    sheet.el.querySelector('.pv-lvs-x').onclick = closeSheet;
    D.body.appendChild(sheet.el);
    show({ k: 'choose', price: lk.price, stars: null, loading: true });
    requestAnimationFrame(function () { requestAnimationFrame(function () { sheet && sheet.el.classList.add('on'); }); });
    LOG('locked: sheet shown');
    var mine = sheet;
    call(id, 'stars').then(function (r) {
      if (sheet !== mine || sheet.state.k !== 'choose') return;
      if (R.ok(r) && R.owned(r)) { closeSheet(); markOwned(id); return; }
      STARS[id] = R.ok(r) ? R.stars(r) : null;
      show({ k: 'choose', price: lk.price, stars: STARS[id], loading: false });
    });
  }
  function closeSheet(then) {
    if (!sheet) return;
    var s = sheet; sheet = null;
    s.el.classList.remove('on');
    setTimeout(function () { s.el.remove(); }, 260);
    if (typeof then === 'function') then();
  }
  function btn(t, primary, f, aid) { var b = D.createElement('button'); b.type = 'button'; b.className = 'pv-lvs-b' + (primary ? ' p' : ''); b.textContent = t; b.dataset.id = aid; b.onclick = f; return b; }
  function show(s) {
    if (!sheet) return;
    sheet.state = s;
    var id = sheet.id, e = sheet.el, ic = e.querySelector('.pv-lvs-ic'), t = e.querySelector('.pv-lvs-t'), m = e.querySelector('.pv-lvs-m'), bs = e.querySelector('.pv-lvs-bs');
    bs.textContent = ''; ic.innerHTML = LOCK;
    var stars = function (n) { return btn('Pay \u2B50\uFE0F ' + n + ' Stars', false, function () { payStars(id); }, 'payStars'); };
    if (s.k === 'choose') {
      t.textContent = 'Unlock this video'; m.textContent = 'Watch the full video in this chat. It stays unlocked for you.';
      bs.appendChild(btn('Pay ' + coins(s.price), true, function () { payCoins(id); }, 'payCoins'));
      if (s.stars) bs.appendChild(stars(s.stars)); else if (s.loading) { var sp = D.createElement('div'); sp.className = 'pv-lvs-sp'; bs.appendChild(sp); }
    } else if (s.k === 'insufficient') {
      t.textContent = 'Not enough coins'; ic.innerHTML = CARD_I;
      m.textContent = 'This video costs ' + coins(s.price) + '.' + (s.balance != null && isFinite(s.balance) ? ' You have ' + coins(s.balance) + '.' : '');
      bs.appendChild(btn('Top up', true, function () { closeSheet(function () { openSite(s.topup); }); }, 'topUp'));
      if (s.stars) bs.appendChild(stars(s.stars));
    } else if (s.k === 'signin') {
      if (s.terms) { t.textContent = 'Accept the Terms'; ic.innerHTML = DOC_I; m.textContent = s.message || 'Accept the Terms of Service on the website, then come back and unlock the video.'; bs.appendChild(btn('Open website', true, function () { closeSheet(function () { openSite(null); }); }, 'signIn')); }
      else { t.textContent = 'Sign in to unlock'; ic.innerHTML = PERSON_I; m.textContent = 'Sign in on the website once, then come back and unlock the video.'; bs.appendChild(btn('Sign in', true, function () { closeSheet(function () { openSite(null); }); }, 'signIn')); }
    } else if (s.k === 'working') {
      t.textContent = 'Unlock this video'; m.textContent = s.text;
      var sp2 = D.createElement('div'); sp2.className = 'pv-lvs-sp'; bs.appendChild(sp2);
    }
  }
  function payCoins(id) {
    if (!sheet) return;
    show({ k: 'working', text: 'Unlocking\u2026' });
    LOG('locked: pay coins');
    call(id, 'unlock').then(function (r) {
      if (R.ok(r) && R.owned(r)) { closeSheet(); markOwned(id); toast('Unlocked'); var u = R.url(r); if (u) playURL(u); return; }
      if (R.signIn(r)) return show({ k: 'signin', terms: R.terms(r), message: R.terms(r) ? R.msg(r) : null });
      if (R.insufficient(r)) { var pc = Number(r.json.price_coins); return show({ k: 'insufficient', price: isFinite(pc) ? pc : (LV[id] && LV[id].price), balance: r.json.balance == null ? null : Number(r.json.balance), stars: STARS[id], topup: R.url(r, 'topup_url') }); }
      closeSheet();
      toast(R.msg(r) || (r.status === 0 ? 'No connection. Try again.' : 'Couldn\u2019t unlock this video. Try again.'));
    });
  }
  function payStars(id) {
    if (!sheet) return;
    show({ k: 'working', text: 'Opening the Stars payment\u2026' });
    LOG('locked: pay stars');
    call(id, 'stars-link').then(function (r) {
      closeSheet();
      if (R.signIn(r)) return toast(R.terms(r) ? (R.msg(r) || 'Accept the Terms on the website first.') : 'Sign in on the website first.');
      if (R.ok(r) && R.owned(r)) { markOwned(id); toast('Unlocked'); return; }
      var link = R.url(r, 'link');
      if (!R.ok(r) || !link) return toast(R.msg(r) || 'Stars payment isn\u2019t available right now.');
      if (NATIVE && NATIVE.openTelegram) NATIVE.openTelegram(link); else location.href = link;
      pollStars(id);
    });
  }
  /** After a Stars payment: ask every 2 s for up to 60 s until the website says owned. Never decided here. */
  function pollStars(id) {
    if (POLLS[id]) return;
    POLLS[id] = 1;
    setBusy(id, 'Checking payment\u2026');
    var i = 0;
    (function next() {
      setTimeout(function () {
        call(id, 'stars').then(function (r) {
          i++;
          if (R.ok(r) && R.owned(r)) { delete POLLS[id]; setBusy(id, null); markOwned(id); toast('Unlocked'); return; }
          if (i >= 30) { delete POLLS[id]; setBusy(id, null); toast('Payment not confirmed yet. Tap the video to check again.'); return; }
          next();
        });
      }, 2000);
    })();
  }
  window.__pvLockedDebug = { tap: tapped, state: function () { return JSON.stringify({ lv: LV, fan: isFan(), sheet: sheet && sheet.state }); }, sheetTap: function (aid) { var b = sheet && sheet.el.querySelector('[data-id="' + aid + '"]'); if (b) b.click(); return !!b; } };
})();

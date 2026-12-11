/* PRIVE t3062 chatopen: inside the Prive+ app every chat entry point on the website opens the app's own (native) website chat,
   never the website's web chat page. Generic (no creator names): any element or link that starts or opens a chat.
   Admin -> that creator's Support (staff) thread (created if needed); fan -> the fan's own thread with her (created if needed,
   the site's own checks: sign-in / membership); creator -> her own Support thread; lists -> the app's Chats tab.
   App side: iOS webkit.messageHandlers.priveChatOpen, Android window.PriveChatOpen.open(json).
   Message: {kind:'creator'|'support'|'ref'|'list', slug?, ref?, staff?, src}. The app resolves ref/slug with Prive's
   GET /api/bridge/find and opens the chat natively. */
(function () {
  if (window.__priveChatHook) return;
  try { if (window.top !== window) return; } catch (e0) { return; }
  window.__priveChatHook = 1;
  var W = window, D = document;
  var H = String(location.hostname || '').toLowerCase().replace(/^www\./, '');
  var dbg = !!W.__priveChatDbg && /^(10\.0\.2\.2|localhost|127\.0\.0\.1)$/.test(H);
  function siteHost(h) { h = String(h || '').toLowerCase().replace(/^www\./, ''); return h === 'memberprive.com' || /\.memberprive\.com$/.test(h) || (dbg && h === H); }
  if (!siteHost(H)) return;
  var SLUG = /^[a-z0-9][a-z0-9_-]{0,62}$/;
  function clean(s) { s = String(s || ''); try { s = decodeURIComponent(s); } catch (e) {} s = s.toLowerCase(); return SLUG.test(s) ? s : ''; }

  function send(m) {
    try { if (W.webkit && W.webkit.messageHandlers && W.webkit.messageHandlers.priveChatOpen) { W.webkit.messageHandlers.priveChatOpen.postMessage(m); return true; } } catch (e) {}
    try { if (W.PriveChatOpen && W.PriveChatOpen.open) { W.PriveChatOpen.open(JSON.stringify(m)); return true; } } catch (e2) {}
    return false;
  }
  if (!(W.webkit && W.webkit.messageHandlers && W.webkit.messageHandlers.priveChatOpen) && !W.PriveChatOpen) return;

  function me() { try { var c = W.AUTH && W.AUTH.current && W.AUTH.current(); return c || null; } catch (e) { return null; } }
  function role() { var u = me(); return u && u.role ? String(u.role) : ''; }
  function ownSlug() { try { return clean(W.AUTH && W.AUTH.creatorSlug && W.AUTH.creatorSlug()); } catch (e) { return ''; } }
  function routeSlug() { var m = /^#\/(?:creator|c|p)\/([^\/?#]+)/.exec(location.hash || ''); return m ? clean(m[1]) : ''; }

  /* a URL that opens a chat on the website -> target, or null */
  function fromUrl(href) {
    var u; try { u = new URL(href, location.href); } catch (e) { return null; }
    if (!/^https?:$/.test(u.protocol) || !siteHost(u.hostname)) return null;
    var p = u.pathname || '/', h = (u.hash || '').split('?')[0], q = u.searchParams, m;
    if ((m = /^#\/admin\/support\/([^\/?#]+)\/?$/.exec(h)) && clean(m[1])) return { k: 'staff', slug: clean(m[1]) };
    if (/^\/chat\/?$/.test(p) && (m = /^#\/support\/([^\/?#]+)\/?$/.exec(h)) && clean(m[1])) return { k: 'staff', slug: clean(m[1]) };
    if ((m = /^#\/chat\/([^\/?#]+)/.exec(h)) && clean(m[1])) return { k: 'creator', slug: clean(m[1]) };
    if ((m = /^#\/inbox\/(\d{1,12})$/.exec(h))) return { k: 'ref', ref: 'mp-conv-' + m[1] };
    if (/^#\/(?:inbox\/)?support\/?$/.test(h) || ((/^\/chat\/?$/.test(p) || /^\/open-chat\.html$/.test(p)) && q.get('support') === '1')) return { k: 'support' };
    var isChatPage = /^\/chat\/?$/.test(p) || /^\/open-chat\.html$/.test(p) || /^\/app\/?$/.test(p);
    var c = clean(q.get('creator') || q.get('c') || '');
    if (isChatPage && c) return { k: 'creator', slug: c };
    if (/^\/chat\/?$/.test(p) || /^\/open-chat\.html$/.test(p)) return { k: 'list' };
    if (/^#\/(?:chat|chats|inbox)\/?$/.test(h)) return { k: 'list' };
    return null;
  }

  /* a tapped element -> target, or null (site dock + admin thread lists are left to the existing handlers) */
  function fromEl(t) {
    if (!t || !t.closest) return null;
    if (t.closest('#mpGlassDock, #mpHm, [data-prive-skip]')) return null;
    var b = t.closest('[data-scc-go]');
    if (b && clean(b.getAttribute('data-scc-go'))) return { k: 'staff', slug: clean(b.getAttribute('data-scc-go')), el: b };
    b = t.closest('[data-mp-sup]');
    if (b) return { k: 'support', el: b };
    b = t.closest('[data-action="open-chat"],[data-action="post-sub-chat"],[data-fd="chat"],.mp-chatbub,.cbl-chat');
    if (b) { var s = clean(b.getAttribute('data-id')) || routeSlug(); return s ? { k: 'creator', slug: s, el: b } : { k: 'list', el: b }; }
    b = t.closest('a[href]');
    if (b) { var x = fromUrl(b.getAttribute('href') || ''); if (x) { x.el = b; return x; } }
    b = t.closest('[data-go],[data-tab]');
    if (b) { var v = b.getAttribute('data-go') || b.getAttribute('data-tab') || ''; if (/^(?:\/|#\/|https?:)/.test(v)) { var y = fromUrl(v); if (y) { y.el = b; return y; } } }
    return null;
  }

  function hdr() { return { 'content-type': 'application/json', 'X-MP-Web': '1', 'x-requested-with': 'memberprive' }; }
  function post(url) {
    return fetch(url, { method: 'POST', credentials: 'same-origin', cache: 'no-store', headers: hdr(), body: '{}' }).then(function (r) {
      return r.json().catch(function () { return {}; }).then(function (j) { j = j || {}; j.__s = r.status; return j; });
    }, function () { return { __s: 0 }; });
  }
  function login(slug) {
    try { if (slug) sessionStorage.setItem('returnTo', '#/creator/' + slug); } catch (e) {}
    try { if (W.UI && typeof W.UI.requireLogin === 'function') { W.UI.requireLogin(true); return; } } catch (e2) {}
    location.hash = '#/login';
  }
  function paywall(slug) {
    try { if (W.UI && typeof W.UI.paywall === 'function') { W.UI.paywall(slug); return; } } catch (e) {}
    location.hash = '#/membership';
  }
  var busy = 0;
  function go(t, src) {
    if (!t) return false;
    var now = Date.now();
    if (busy && now - busy < 1500) return true;
    busy = now;
    src = src || 'tap';
    if (t.k === 'list') { send({ kind: 'list', src: src }); return true; }
    if (t.k === 'ref') { send({ kind: 'ref', ref: t.ref, src: src }); return true; }
    var r = role();
    if (t.k === 'creator') {
      if (r === 'admin' || r === 'moderator') t = { k: 'staff', slug: t.slug };
      else if (r === 'creator') { var own = ownSlug(); if (!own || own === t.slug) t = { k: 'support' }; else { send({ kind: 'list', src: src }); return true; } }
    }
    if (t.k === 'staff') {
      if (r !== 'admin') { send({ kind: 'creator', slug: t.slug, staff: true, src: src }); return true; }   /* moderator: existing thread only */
      post('/api/admin/staff-chats/' + encodeURIComponent(t.slug) + '/ensure').then(function (j) {
        var ref = j && j.ok && /^mp-staffconv-\d{1,12}$/.test(j.ref || '') ? j.ref : null;
        /* t3062 (Michelle): no creator account / switched off (409 no_account / account_disabled) -> the app says "not connected yet"
           and does NOT look her up by listing (that could land on the admin's own fan thread, where replies are refused) */
        var m = { kind: 'creator', slug: t.slug, ref: ref, staff: true, src: src };
        if (!ref) m.err = String((j && j.error) || (j && j.__s) || 'fail').replace(/[^a-z0-9_]/gi, '').slice(0, 40);
        send(m);
      });
      return true;
    }
    if (t.k === 'support') {
      var cr = r === 'creator';
      post(cr ? '/api/me/support-chat/prive-ensure' : '/api/fan/support-chat/prive-ensure').then(function (j) {
        var ok = j && j.ok && (cr ? /^mp-staffconv-\d{1,12}$/ : /^mp-fansuppconv-\d{1,12}$/).test(j.ref || '');
        if (!ok && j && j.__s === 401) { login(''); return; }
        send({ kind: 'support', ref: ok ? j.ref : null, src: src });
      });
      return true;
    }
    if (t.k === 'creator') {
      var slug = t.slug;
      post('/miniapp/chats/' + encodeURIComponent(slug) + '/prive-ensure').then(function (j) {
        if (j && j.ok && /^mp-conv-\d{1,12}$/.test(j.ref || '')) { send({ kind: 'creator', slug: slug, ref: j.ref, src: src }); return; }
        if (j && (j.__s === 401 || j.error === 'unauthorized')) { login(slug); return; }
        if (j && (j.paidRequired || j.error === 'vip_required' || j.error === 'not_member')) { paywall(slug); return; }
        send({ kind: 'creator', slug: slug, ref: null, err: String((j && j.error) || (j && j.__s) || 'fail').slice(0, 40), src: src });
      });
      return true;
    }
    return false;
  }

  /* 1. taps: window capture runs before every document/element handler of the page */
  W.addEventListener('click', function (e) {
    try {
      if (e.button > 0 || e.metaKey || e.ctrlKey || e.shiftKey) return;
      var t = fromEl(e.target);
      if (!t) return;
      e.preventDefault(); e.stopPropagation(); if (e.stopImmediatePropagation) e.stopImmediatePropagation();
      go(t, 'tap');
    } catch (x) {}
  }, true);

  /* 2. the single-page app moved onto a web chat route (#/chat/<slug>, #/admin/support/<slug>, #/inbox/<id>, #/support):
     the page's own handlers never see it; the address goes back to where it was and the chat opens natively */
  W.addEventListener('hashchange', function (e) {
    try {
      var t = fromUrl(location.href);
      if (!t || t.k === 'list') return;                 /* My chats routes: unchanged (the site sends those to ?prive_open=chats) */
      if (e.stopImmediatePropagation) e.stopImmediatePropagation();
      var back = e && e.oldURL && fromUrl(e.oldURL) === null ? e.oldURL : (location.pathname + location.search + '#/');
      try { location.replace(back); } catch (e2) {}
      go(t, 'route');
    } catch (x) {}
  }, true);

  /* 2b. this document IS a web chat page (/chat/..., /open-chat.html): never show it in the app. Go to the site's home page
     and let step 4 open the chat natively there. */
  try {
    var here = location.pathname || '/';
    if (/^\/chat\/?$/.test(here) || /^\/open-chat\.html$/.test(here)) {
      var tp = fromUrl(location.href), dest = '/#/';
      if (tp && tp.k === 'creator') dest = '/?prive_chat=' + encodeURIComponent(tp.slug) + '#/creator/' + encodeURIComponent(tp.slug);
      else if (tp && tp.k === 'staff') dest = '/?prive_chat=' + encodeURIComponent('staff:' + tp.slug) + '#/creator/' + encodeURIComponent(tp.slug);
      else if (tp && tp.k === 'support') dest = '/?prive_chat=support#/';
      else if (tp && tp.k === 'ref') dest = '/?prive_chat=' + encodeURIComponent('ref:' + tp.ref) + '#/';
      else send({ kind: 'list', src: 'page' });
      try { D.documentElement.style.visibility = 'hidden'; } catch (e5) {}
      location.replace(dest);
      return;
    }
  } catch (x) {}

  /* 3. the app asks: open this chat URL / this creator's chat natively (from a link interception or the native bar) */
  W.__priveChatOpenUrl = function (href) { try { return go(fromUrl(href), 'link') ? true : false; } catch (e) { return false; } };
  W.__priveChatOpenSlug = function (slug) { slug = clean(slug); return slug ? go({ k: 'creator', slug: slug }, 'bar') : false; };

  /* 4. arrived with ?prive_chat=<target> (the app rewrote a chat URL it could not hand to a page): open it once the session is known */
  try {
    var pc = new URLSearchParams(location.search || '').get('prive_chat');
    if (pc) {
      var t0 = null, mm;
      if (pc === 'support') t0 = { k: 'support' };
      else if ((mm = /^staff:(.+)$/.exec(pc)) && clean(mm[1])) t0 = { k: 'staff', slug: clean(mm[1]) };
      else if ((mm = /^ref:(mp-conv-\d{1,12})$/.exec(pc))) t0 = { k: 'ref', ref: mm[1] };
      else if (clean(pc)) t0 = { k: 'creator', slug: clean(pc) };
      try { var cu = new URL(location.href); cu.searchParams.delete('prive_chat'); history.replaceState(history.state, '', cu.pathname + cu.search + cu.hash); } catch (e4) {}
      if (t0) {
        var fire = function () { go(t0, 'arrive'); };
        var wait = function (n) { if (W.AUTH && W.AUTH.ready) Promise.resolve(W.AUTH.ready).then(fire, fire); else if (n > 0) setTimeout(function () { wait(n - 1); }, 250); else fire(); };
        if (D.readyState === 'loading') D.addEventListener('DOMContentLoaded', function () { wait(24); }); else wait(24);
      }
    }
  } catch (x) {}
})();

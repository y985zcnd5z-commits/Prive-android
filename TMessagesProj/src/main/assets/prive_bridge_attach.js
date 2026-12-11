/* PRIVE t3071 (Android): website chat + Support chat page (/bridge) inside Prive+.
   1) Paperclip menu gets "Location" (like Telegram's attach menu): native window.PriveLocation.pick() finds the phone's location,
      asks to confirm, then calls window.__pvSendLocation(text) which sends it through the page's own composer (same /reply API).
   2) A message whose text is a shared location ("📍 Location" + https://maps.google.com/?q=lat,lng) is drawn as a location card;
      tapping it opens the phone's maps app. Same format as Prive+ for iPhone. Generic, no website names. */
(function () {
  if (window.__pvAttachT3071) return; window.__pvAttachT3071 = 1;
  var D = document, LOC_RE = /https:\/\/maps\.google\.com\/\?q=(-?\d{1,2}(?:\.\d+)?),(-?\d{1,3}(?:\.\d+)?)/;
  var PIN = '<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 21s-7-6.2-7-11.5a7 7 0 0 1 14 0C19 14.8 12 21 12 21z"/><circle cx="12" cy="9.5" r="2.5"/></svg>';
  var st = D.createElement('style');
  st.textContent = [
    '.pv-loc{display:block;margin:2px 0 4px;border-radius:12px;overflow:hidden;cursor:pointer;min-width:220px;max-width:280px;text-decoration:none;color:inherit}',
    '.pv-loc-map{position:relative;height:118px;background-color:#d9e6d0;background-image:linear-gradient(rgba(255,255,255,.55) 2px,transparent 2px),linear-gradient(90deg,rgba(255,255,255,.55) 2px,transparent 2px),linear-gradient(35deg,transparent 46%,#f6e7b0 46%,#f6e7b0 54%,transparent 54%),linear-gradient(120deg,transparent 47%,#ffffff 47%,#ffffff 52%,transparent 52%);background-size:28px 28px,28px 28px,100% 100%,100% 100%}',
    'html[data-theme=dark] .pv-loc-map,html:not([data-theme=light]) .pv-loc-map{background-color:#2b3a33;background-image:linear-gradient(rgba(255,255,255,.08) 2px,transparent 2px),linear-gradient(90deg,rgba(255,255,255,.08) 2px,transparent 2px),linear-gradient(35deg,transparent 46%,#5b5236 46%,#5b5236 54%,transparent 54%),linear-gradient(120deg,transparent 47%,#46514b 47%,#46514b 52%,transparent 52%)}',
    '.pv-loc-pin{position:absolute;left:50%;top:50%;transform:translate(-50%,-80%);width:34px;height:34px;border-radius:50% 50% 50% 0;rotate:-45deg;background:#e8505b;box-shadow:0 3px 8px rgba(0,0,0,.35)}',
    '.pv-loc-pin::after{content:"";position:absolute;left:11px;top:11px;width:12px;height:12px;border-radius:50%;background:#fff}',
    '.pv-loc-cap{display:flex;align-items:center;gap:8px;padding:8px 10px 6px;font-size:15px;font-weight:600}',
    '.pv-loc-cap small{display:block;font-weight:400;font-size:12.5px;opacity:.7}',
    '.bub.pv-loc-only > .tx{display:none}'
  ].join('\n');
  (D.head || D.documentElement).appendChild(st);

  function canPick() { return !!(window.PriveLocation && window.PriveLocation.pick); }
  function addMenuItem(m) {
    if (!canPick() || m.__pvLoc) return; m.__pvLoc = 1;
    var b = D.createElement('button'); b.type = 'button'; b.innerHTML = PIN; b.appendChild(D.createTextNode('Location'));
    b.setAttribute('data-pv', 'location');
    b.onclick = function (e) { e.stopPropagation(); m.remove(); try { window.PriveLocation.pick(); } catch (x) { } };
    m.appendChild(b);
  }
  window.__pvSendLocation = function (text) {
    var tx = D.getElementById('cInput'), sb = D.getElementById('send');
    if (!tx || !sb || typeof text !== 'string' || !LOC_RE.test(text)) return false;
    var keep = tx.value; tx.value = text;
    tx.dispatchEvent(new Event('input', { bubbles: true }));
    sb.disabled = false; sb.hidden = false; sb.click();
    if (keep && !tx.value) { tx.value = keep; tx.dispatchEvent(new Event('input', { bubbles: true })); }
    return true;
  };
  function openMaps(lat, lng) { try { location.href = 'https://maps.google.com/?q=' + lat + ',' + lng; } catch (e) { } }
  function decorate(root) {
    var list = (root || D).querySelectorAll ? (root || D).querySelectorAll('.bub:not([data-pvloc])') : [];
    for (var i = 0; i < list.length; i++) {
      var b = list[i]; b.setAttribute('data-pvloc', '1');
      var tx = b.querySelector(':scope > .tx'); if (!tx) continue;
      var t = tx.textContent || '', mm = LOC_RE.exec(t); if (!mm) continue;
      var lat = mm[1], lng = mm[2];
      var card = D.createElement('div'); card.className = 'pv-loc'; card.setAttribute('role', 'link');
      card.innerHTML = '<div class="pv-loc-map"><div class="pv-loc-pin"></div></div><div class="pv-loc-cap">' + PIN + '<div>Location<small></small></div></div>';
      card.querySelector('small').textContent = lat + ', ' + lng;
      card.onclick = function (la, ln) { return function (e) { e.preventDefault(); e.stopPropagation(); openMaps(la, ln); }; }(lat, lng);
      b.insertBefore(card, tx);
      if (/^\s*(\uD83D\uDCCD\s*Location\s*)?https:\/\/maps\.google\.com\/\?q=[-\d.,]+\s*$/.test(t)) b.classList.add('pv-loc-only');
    }
  }
  new MutationObserver(function (recs) {
    for (var i = 0; i < recs.length; i++) for (var j = 0; j < recs[i].addedNodes.length; j++) {
      var n = recs[i].addedNodes[j]; if (n.nodeType !== 1) continue;
      if (n.classList && n.classList.contains('attm')) addMenuItem(n);
    }
    decorate(D);
  }).observe(D.body || D.documentElement, { childList: true, subtree: true });
  decorate(D);
})();

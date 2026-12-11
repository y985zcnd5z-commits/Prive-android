/* PRIVE t3191 (Android): website chat (/bridge page) - dragging the message list DOWN while the keyboard is open
   closes the keyboard ONCE, like a native chat: no re-open, and the messages under the finger stay put (no list jump)
   while the web view grows back. Mark 11 Dec 2026 (on iPhone this bounced). Day + night (no colours here). */
(function () {
  if (window.__pvKbDrag) return; window.__pvKbDrag = 1;
  var D = document, LOG = function (t) { try { window.PriveLockedVideo && window.PriveLockedVideo.log && window.PriveLockedVideo.log(String(t)); } catch (e) { } };
  var list = function () { return D.getElementById('cMsgs') || D.querySelector('#chat .msgs'); };
  var editing = function () { var a = D.activeElement; return !!a && (a.tagName === 'TEXTAREA' || (a.tagName === 'INPUT' && !/^(button|checkbox|radio|file|submit)$/i.test(a.type)) || a.isContentEditable); };
  var y0 = 0, x0 = 0, armed = false, done = false, lastDown = null, guardUntil = 0, anchor = null, holdUntil = 0, raf = 0, stats = { dismiss: 0, refocusBlocked: 0, restores: 0 };

  /** the message nearest the finger: it keeps its place on screen while the keyboard goes away */
  function pickAnchor(L, y) {
    var best = null, bd = 1e9, bs = L.querySelectorAll('.bub');
    for (var i = bs.length - 1; i >= 0; i--) { var r = bs[i].getBoundingClientRect(); if (r.bottom < 0) break; var d = Math.abs((r.top + r.bottom) / 2 - y); if (d < bd) { bd = d; best = bs[i]; } }
    return best ? { el: best, top: best.getBoundingClientRect().top } : null;
  }
  /* Every frame for ~1 s after the drag: the finger / fling may move the list freely, but when the web view grows back
     (keyboard gone) the anchor message is put back where it was. Near the end of the chat there is not enough content
     below for that, so a spacer holds the gap and then eases away: the messages glide down instead of snapping. */
  var sp = null, spH = 0, lastH = 0, lastChange = 0;
  function spacer(L, h) {
    spH = Math.max(0, h);
    if (!sp) { sp = D.createElement('div'); sp.className = 'pv-kbsp'; sp.style.cssText = 'flex:none;width:1px;pointer-events:none;'; }
    if (spH > 0.5) { if (sp.parentNode !== L) L.appendChild(sp); sp.style.height = spH + 'px'; }
    else { spH = 0; if (sp.parentNode) sp.parentNode.removeChild(sp); }
  }
  /** the web view changed height (keyboard went away): put the anchor message back where it was */
  function correct(L) {
    var now = Date.now(), top = anchor.el.getBoundingClientRect().top, h = L.clientHeight;
    if (h === lastH) return top;
    var want = L.scrollTop + (top - anchor.top), max = L.scrollHeight - h;
    if (want > max) spacer(L, spH + (want - max));
    L.scrollTop = want; stats.restores++;
    // the page sticks to the newest message on every resize while its own "stick" flag is on; the reader has left the end:
    // tell the page's scroll handler so (same rule it uses for a finger scroll up), otherwise it snaps back down
    try { L.__lt = L.scrollTop + 1; L.dispatchEvent(new Event('scroll')); } catch (e) { }
    lastH = h; lastChange = now; holdUntil = Math.max(holdUntil, now + 600); guardUntil = Math.max(guardUntil, now + 1000);
    return anchor.el.getBoundingClientRect().top;
  }
  function hold() {
    raf = 0;
    var L = list();
    if (!L || !anchor || !anchor.el.isConnected) { anchor = null; if (L && spH) spacer(L, 0); return; }
    var now = Date.now(), top = correct(L);
    if (spH && now - lastChange > 90) { spacer(L, spH - Math.max(2, spH * 0.12)); top = anchor.el.getBoundingClientRect().top; } // ease out: the messages glide down to the composer
    anchor.top = top; // finger / fling movement is kept
    if (now > holdUntil && !spH) { anchor = null; return; }
    tick();
  }
  /* frames: requestAnimationFrame, with a timer fallback (a web view that is not drawing gets no frames) */
  function tick() { if (raf) return; var done1 = false; raf = requestAnimationFrame(function () { if (!done1) { done1 = true; hold(); } }); setTimeout(function () { if (!done1) { done1 = true; cancelAnimationFrame(raf); raf = 0; hold(); } }, 50); }
  var onResize = function () { var L = list(); if (L && anchor && anchor.el.isConnected) { anchor.top = correct(L); tick(); } };
  addEventListener('resize', onResize, true);
  if (window.visualViewport) visualViewport.addEventListener('resize', onResize);
  try { new ResizeObserver(onResize).observe(D.documentElement); } catch (e) { }
  D.addEventListener('touchstart', function (e) {
    lastDown = e.target;
    var L = list(), t = e.touches[0];
    armed = !!(L && t && L.contains(e.target) && editing()); done = false;
    if (armed) { y0 = t.clientY; x0 = t.clientX; }
  }, { capture: true, passive: true });
  D.addEventListener('touchmove', function (e) {
    if (!armed || done) return;
    var t = e.touches[0]; if (!t) return;
    var dy = t.clientY - y0, dx = Math.abs(t.clientX - x0);
    if (dy > 14 && dy > dx) { // finger going down = reading older messages
      done = true; armed = false;
      var L = list(), a = D.activeElement;
      anchor = L ? pickAnchor(L, t.clientY) : null; holdUntil = Date.now() + 1500; lastH = L ? L.clientHeight : 0;
      guardUntil = Date.now() + 2000;
      try { a && a.blur(); } catch (er) { }
      stats.dismiss++; LOG('website chat: keyboard closed by drag');
      tick();
    }
  }, { capture: true, passive: true });
  D.addEventListener('touchend', function () { if (anchor) holdUntil = Math.max(holdUntil, Date.now() + 500); }, { capture: true, passive: true });
  /* no re-open: right after the drag, only a real tap on the composer may focus a text box again */
  D.addEventListener('focusin', function (e) {
    if (Date.now() > guardUntil) return;
    var t = e.target, c = t && t.closest && t.closest('.compose,form,[contenteditable]');
    var tapped = lastDown && c && c.contains(lastDown) && Date.now() - (window.__pvKbTapAt || 0) < 400;
    if (!tapped && (t.tagName === 'TEXTAREA' || t.tagName === 'INPUT')) { try { t.blur(); } catch (er) { } stats.refocusBlocked++; }
  }, true);
  D.addEventListener('pointerdown', function (e) { lastDown = e.target; window.__pvKbTapAt = Date.now(); }, true);
  window.__pvKbDragDebug = function () { return JSON.stringify(stats); };
})();

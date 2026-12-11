(function(){
  if (window.__priveDockAuto) return;
  window.__priveDockAuto = true;
  // page opt-in (Android): window.priveDock.postMessage({hidden:true|false}); iOS pages use webkit.messageHandlers.priveDock
  window.priveDock = { postMessage: function(o){ try { PriveDockNative.post(typeof o === "string" ? o : JSON.stringify(o)); } catch(e){} } };
  function post(k, hidden){
    try { PriveDockNative.post(JSON.stringify({k:k, hidden:!!hidden})); } catch(e){}
  }
  // ---- scroll direction (document and any large inner scroller; scroll events do not bubble, so capture) ----
  var last = new WeakMap(), acc = 0, scrollHidden = false, sheetOpen = false;
  function setScroll(v){ if (v === scrollHidden) return; scrollHidden = v; post("scroll", v); }
  window.__priveDockScrollReset = function(){ scrollHidden = false; acc = 0; };
  function scroller(t){
    if (t === document || t === document.documentElement || t === document.body || !t) return document.scrollingElement || document.documentElement;
    return t;
  }
  function eligible(t){
    var isDoc = (t === (document.scrollingElement || document.documentElement));
    var ch = isDoc ? window.innerHeight : t.clientHeight, cw = isDoc ? window.innerWidth : t.clientWidth;
    if (!isDoc && (ch < window.innerHeight * 0.45 || cw < window.innerWidth * 0.6)) return false;
    return t.scrollHeight > ch + 40;
  }
  var pending = null, ticking = false;
  function onScroll(e){
    pending = e.target;
    if (ticking) return;
    ticking = true;
    requestAnimationFrame(function(){
      ticking = false;
      var t = scroller(pending);
      if (!eligible(t) || sheetOpen) return;
      var isDoc = (t === (document.scrollingElement || document.documentElement));
      var ch = isDoc ? window.innerHeight : t.clientHeight;
      var y = t.scrollTop, maxY = t.scrollHeight - ch;
      var prev = last.get(t); last.set(t, y);
      if (prev === undefined) return;
      if (y <= 2 || y >= maxY - 4) { acc = 0; setScroll(false); return; }
      var d = y - prev;
      if (d === 0) return;
      if (d > 0) acc = acc > 0 ? acc + d : d; else acc = acc < 0 ? acc + d : d;
      if (acc >= 22 && y > 60 && y < maxY - 40) setScroll(true);
      else if (acc <= -10) setScroll(false);
    });
  }
  window.addEventListener("scroll", onScroll, {capture:true, passive:true});

  // ---- bottom sheet / modal ----
  function visibleRect(e){
    var cs = getComputedStyle(e);
    if (cs.display === "none" || cs.visibility === "hidden" || parseFloat(cs.opacity) < 0.05) return null;
    var r = e.getBoundingClientRect();
    if (r.width < 2 || r.height < 2) return null;
    if (r.bottom <= 0 || r.top >= window.innerHeight || r.right <= 0 || r.left >= window.innerWidth) return null;
    return r;
  }
  function hasFixedAncestor(e){
    var p = e.parentElement, n = 0;
    while (p && p !== document.body && n++ < 8) { if (getComputedStyle(p).position === "fixed") return true; p = p.parentElement; }
    return false;
  }
  function checkSheet(){
    var W = window.innerWidth, H = window.innerHeight, open = false, i, j, e, r, cs;
    var dlg = document.querySelectorAll('dialog[open],[aria-modal="true"],[role="dialog"],[role="alertdialog"]');
    for (i = 0; i < dlg.length && !open; i++) {
      e = dlg[i];
      if (e.getAttribute("aria-hidden") === "true" || e.closest('[aria-hidden="true"],[hidden],[inert]')) continue;
      r = visibleRect(e);
      if (r && r.width * r.height > W * H * 0.04) open = true;
    }
    if (!open) {
      var ys = [H * 0.85, H - 10], xs = [W * 0.5, W * 0.2, W * 0.8];
      for (i = 0; i < ys.length && !open; i++) for (j = 0; j < xs.length && !open; j++) {
        var st = document.elementsFromPoint(xs[j], ys[i]);
        for (var k = 0; k < st.length && k < 14; k++) {
          e = st[k];
          if (e === document.documentElement || e === document.body) continue;
          cs = getComputedStyle(e);
          var anchored = cs.position === "fixed" || (cs.position === "sticky" && cs.bottom !== "auto") || (cs.position === "absolute" && hasFixedAncestor(e));
          if (!anchored) continue;
          r = e.getBoundingClientRect();
          if (r.width >= W * 0.95 && r.height >= H * 0.95) continue;      // full-screen app shell / backdrop
          if (r.width < W * 0.6) continue;
          if (r.top <= H * 0.75 + 2 && r.bottom >= H - 130 && r.bottom > H * 0.8) { open = true; break; }
        }
      }
    }
    if (!open) { // b29 (Mark 12:58): video calls / video chats on the page (fullscreen, or a large live camera/WebRTC video) keep the dock away
      try {
        if (document.fullscreenElement || document.webkitFullscreenElement) open = true;
        var vs = document.querySelectorAll("video");
        for (i = 0; i < vs.length && !open; i++) { e = vs[i]; if (!e.srcObject) continue; r = visibleRect(e); if (r && r.width * r.height > W * H * 0.3) open = true; }
      } catch (x) {}
    }
    if (open !== sheetOpen) { sheetOpen = open; if (open) { setScroll(false); } post("sheet", open); }
  }
  var timer = null;
  function schedule(ms){ if (timer) return; timer = setTimeout(function(){ timer = null; try { checkSheet(); } catch(e){} }, ms); }
  function start(){
    try { new MutationObserver(function(){ schedule(120); setTimeout(function(){ schedule(0); }, 450); }).observe(document.documentElement, {subtree:true, childList:true, attributes:true, attributeFilter:["class","style","open","aria-modal","aria-hidden","hidden","role"]}); } catch(e){}
    ["transitionend","animationend","resize","orientationchange","popstate","hashchange","focusin","focusout"].forEach(function(n){ window.addEventListener(n, function(){ schedule(60); }, true); });
    setInterval(function(){ if (!document.hidden) schedule(0); }, 1200);
    schedule(300);
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", start); else start();
})();
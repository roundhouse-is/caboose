{
  for (const b of document.querySelectorAll('.ba')) {
    const h = b.querySelector('.hd'); let on = false;
    const set = v => { v = Math.max(0, Math.min(100, Math.round(v))); b.style.setProperty('--x', v + '%'); h.setAttribute('aria-valuenow', v); h.setAttribute('aria-valuetext', v + ' percent today'); };
    const at = e => { const r = b.getBoundingClientRect(); set((e.clientX - r.left) / r.width * 100); };
    b.addEventListener('pointerdown', e => { on = true; b.setPointerCapture(e.pointerId); if (e.pointerType === 'mouse') { at(e); e.preventDefault(); h.focus({ preventScroll: true }); } });
    b.addEventListener('pointermove', e => { if (on) at(e); });
    for (const t of ['pointerup', 'pointercancel']) b.addEventListener(t, () => { on = false; });
    h.addEventListener('keydown', e => {
      const v = +h.getAttribute('aria-valuenow'), k = { ArrowLeft: v - 5, ArrowDown: v - 5, ArrowRight: v + 5, ArrowUp: v + 5, Home: 0, End: 100 }[e.key];
      if (k !== undefined) { set(k); e.preventDefault(); }
    });
  }
}

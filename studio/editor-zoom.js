/** Never transform CodeMirror's virtualized text or gutters. A temporary badge
 * reports the requested size while the current viewport stays drawable. */
export function installEditorPinch(view, getSize, anchorAt, commit) {
  let gesture = null, frame = 0;
  const badge = document.createElement("div");
  badge.className = "jiuli-zoom-badge";
  badge.hidden = true;
  badge.setAttribute("aria-hidden", "true");
  view.dom.parentElement.appendChild(badge);
  const distance = touches => Math.hypot(touches[0].clientX - touches[1].clientX, touches[0].clientY - touches[1].clientY);
  function preview() {
    frame = 0;
    if (!gesture) return;
    const text = `字号 ${Math.round(gesture.next)}`;
    if (badge.textContent !== text) badge.textContent = text;
    badge.hidden = false;
  }
  view.scrollDOM.addEventListener("touchstart", e => {
    if (gesture) {
      if (e.touches.length > 2) gesture.cancelled = true;
      return;
    }
    if (e.touches.length !== 2) return;
    const y = (e.touches[0].clientY + e.touches[1].clientY) / 2;
    const x = (e.touches[0].clientX + e.touches[1].clientX) / 2;
    const size = getSize();
    gesture = { distance: Math.max(1, distance(e.touches)), size, next: size, x, y,
      scrollTop: view.scrollDOM.scrollTop, cancelled: false };
    if (e.cancelable) e.preventDefault();
  }, { passive: false, capture: true });
  view.scrollDOM.addEventListener("touchmove", e => {
    if (!gesture || gesture.cancelled || e.touches.length !== 2) return;
    gesture.next = Math.max(8, Math.min(32, gesture.size * distance(e.touches) / gesture.distance));
    if (!frame) frame = requestAnimationFrame(preview);
    if (e.cancelable) e.preventDefault();
    e.stopPropagation();
  }, { passive: false, capture: true });
  function end(e) {
    if (!gesture || (e.type !== "touchcancel" && e.touches.length >= 2)) return;
    if (frame) { cancelAnimationFrame(frame); frame = 0; }
    const finished = gesture; gesture = null;
    badge.hidden = true;
    const next = Math.round(finished.next);
    if (e.type !== "touchcancel" && !finished.cancelled && next !== finished.size) {
      // If a scroll was already in progress, anchor the new viewport instead of
      // jumping back to where the fingers first landed.
      const moved = Math.abs(view.scrollDOM.scrollTop - finished.scrollTop) > 2;
      commit(next, moved ? anchorAt() : anchorAt(finished.x, finished.y));
    }
    if (e.cancelable) e.preventDefault();
  }
  view.scrollDOM.addEventListener("touchend", end, { passive: false, capture: true });
  view.scrollDOM.addEventListener("touchcancel", end, { passive: false, capture: true });
}

/** During pinch only transform two visible DOM layers. Commit one font change
 * at gesture end, leaving the document, history and selection untouched. */
export function installEditorPinch(view, getSize, commit) {
  let gesture = null, frame = 0;
  const distance = touches => Math.hypot(touches[0].clientX - touches[1].clientX, touches[0].clientY - touches[1].clientY);
  function preview() {
    frame = 0;
    if (!gesture) return;
    const factor = gesture.next / gesture.size;
    for (const entry of gesture.layers) {
      entry.node.style.transformOrigin = `${entry.x}px ${entry.y}px`;
      entry.node.style.transform = `scale(${factor})`;
      entry.node.style.willChange = "transform";
    }
  }
  view.dom.addEventListener("touchstart", e => {
    if (e.touches.length !== 2 || gesture) return;
    const y = (e.touches[0].clientY + e.touches[1].clientY) / 2;
    const x = (e.touches[0].clientX + e.touches[1].clientX) / 2;
    gesture = { distance: Math.max(1, distance(e.touches)), size: getSize(), next: getSize(),
      anchor: view.posAtCoords({ x, y }) ?? view.state.selection.main.head,
      layers: [view.contentDOM, view.dom.querySelector(".cm-gutters")].filter(Boolean).map(node => {
        const rect = node.getBoundingClientRect(); return { node, x: x - rect.left, y: y - rect.top };
      }) };
    if (e.cancelable) e.preventDefault();
  }, { passive: false, capture: true });
  view.dom.addEventListener("touchmove", e => {
    if (!gesture || e.touches.length !== 2) return;
    gesture.next = Math.max(8, Math.min(32, gesture.size * distance(e.touches) / gesture.distance));
    if (!frame) frame = requestAnimationFrame(preview);
    if (e.cancelable) e.preventDefault();
    e.stopPropagation();
  }, { passive: false, capture: true });
  function end(e) {
    if (!gesture || e.touches.length >= 2) return;
    if (frame) { cancelAnimationFrame(frame); frame = 0; }
    const finished = gesture; gesture = null;
    for (const { node } of finished.layers) { node.style.transform = ""; node.style.transformOrigin = ""; node.style.willChange = ""; }
    const next = Math.round(finished.next);
    if (e.type !== "touchcancel" && next !== finished.size) commit(next, finished.anchor);
    if (e.cancelable) e.preventDefault();
  }
  view.dom.addEventListener("touchend", end, { passive: false, capture: true });
  view.dom.addEventListener("touchcancel", end, { passive: false, capture: true });
}

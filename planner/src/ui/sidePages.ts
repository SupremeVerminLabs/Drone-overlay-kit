/**
 * Side panel pages (Vermin, Jan 1: no scrolling to see a single module). Each pane is a one-column multi-column box of
 * fixed height, so what doesn't fit flows into more columns to the right; one column shows at a time and the pager
 * under it turns them. Sections avoid breaking across a page (styles.css), so each reads whole when it fits.
 */
const bar = () => document.getElementById("side-pages") as HTMLElement;
let wheelAt = 0;

function pane(): HTMLElement | null {
  return document.querySelector<HTMLElement>("#side-scroll > .pane:not([hidden])");
}

function count(p: HTMLElement): number {
  return Math.max(1, Math.round(p.scrollWidth / Math.max(1, p.clientWidth)));
}

function current(p: HTMLElement): number {
  return Math.round(p.scrollLeft / Math.max(1, p.clientWidth));
}

/** Show page i (clamped) of the visible pane. */
export function turnTo(i: number): void {
  const p = pane();
  if (!p) return;
  p.scrollLeft = Math.max(0, Math.min(count(p) - 1, i)) * p.clientWidth;
  syncPager();
}

/** Turn to the page holding el (a section opened or located from elsewhere). */
export function showInSide(el: Element | null): void {
  const p = pane();
  if (!el || !p || !p.contains(el)) return;
  const x = el.getBoundingClientRect().left - p.getBoundingClientRect().left + p.scrollLeft;
  turnTo(Math.floor((x + 1) / Math.max(1, p.clientWidth)));
}

export function syncPager(): void {
  const p = pane();
  const b = bar();
  if (!p) return;
  // a section taller than a page would be pushed whole to the next page, leaving a blank one; let it flow instead
  for (const el of p.querySelectorAll<HTMLElement>(".block, .card, .subcard")) {
    const tall = [...el.getClientRects()].reduce((t, r) => t + r.height, 0) > p.clientHeight - 2;
    const want = tall ? "auto" : "";
    if (el.style.breakInside !== want) el.style.breakInside = want;
  }
  const n = count(p);
  // focus or a re-render can leave it between pages; settle on the page holding the focused field, else the nearest
  const f = document.activeElement;
  const at = f && f !== p && p.contains(f) ? Math.floor((f.getBoundingClientRect().left - p.getBoundingClientRect().left + p.scrollLeft + 1) / Math.max(1, p.clientWidth)) : current(p);
  const i = Math.max(0, Math.min(n - 1, at));
  if (Math.abs(p.scrollLeft - i * p.clientWidth) > 1) p.scrollLeft = i * p.clientWidth;
  b.hidden = n <= 1;
  b.querySelector(".sp-count")!.textContent = `Page ${i + 1} of ${n}`;
  b.querySelector<HTMLButtonElement>(".sp-prev")!.disabled = i === 0;
  b.querySelector<HTMLButtonElement>(".sp-next")!.disabled = i >= n - 1;
}

/** Wire the pager once; panes re-render often, so page counts follow size and content changes. */
export function initSidePages(): void {
  const b = bar();
  b.querySelector(".sp-prev")!.addEventListener("click", () => { const p = pane(); if (p) turnTo(current(p) - 1); });
  b.querySelector(".sp-next")!.addEventListener("click", () => { const p = pane(); if (p) turnTo(current(p) + 1); });
  const scroller = document.getElementById("side-scroll") as HTMLElement;
  // a mouse wheel turns pages, unless it is over a list that scrolls on its own
  scroller.addEventListener("wheel", (e) => {
    const inner = (e.target as HTMLElement).closest(".points-scroll, .preview, .cp-rows, select, textarea");
    if (inner || Math.abs(e.deltaY) < 4) return;
    e.preventDefault();
    const now = performance.now();
    if (now - wheelAt < 350) return;
    wheelAt = now;
    const p = pane();
    if (p) turnTo(current(p) + (e.deltaY > 0 ? 1 : -1));
  }, { passive: false });
  let queued = false;
  const later = () => { if (queued) return; queued = true; requestAnimationFrame(() => { queued = false; syncPager(); }); };
  new ResizeObserver(later).observe(scroller);
  new MutationObserver(later).observe(scroller, { childList: true, subtree: true, attributes: true, attributeFilter: ["hidden", "open"] });
  scroller.addEventListener("scroll", later, true);
  syncPager();
}

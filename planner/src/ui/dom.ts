// Tiny DOM helpers shared by the panels.

type Child = Node | string | null | undefined | false;

export function h<K extends keyof HTMLElementTagNameMap>(
  tag: K,
  props: Partial<Record<string, string | boolean | number>> & { class?: string } = {},
  ...children: Child[]
): HTMLElementTagNameMap[K] {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(props)) {
    if (v === undefined || v === false) continue;
    if (k === "class") el.className = String(v);
    else if (k === "text") el.textContent = String(v);
    else if (v === true) el.setAttribute(k, "");
    else el.setAttribute(k, String(v));
  }
  for (const c of children) if (c !== null && c !== undefined && c !== false) el.append(c);
  return el;
}

export function btn(text: string, onClick: () => void, cls = "", title = ""): HTMLButtonElement {
  const b = h("button", { type: "button", class: cls, title: title || undefined }, text);
  b.addEventListener("click", onClick);
  return b;
}

/** Small "?" with a tooltip, for jargon. */
export function tip(text: string): HTMLElement {
  return h("span", { class: "tip", title: text, tabindex: 0, "aria-label": text }, "?");
}

/** True when the user is typing in a field (keyboard shortcuts stay out of the way). */
export function typingInField(): boolean {
  const a = document.activeElement as HTMLElement | null;
  if (!a) return false;
  const tag = a.tagName;
  return (tag === "INPUT" && !["checkbox", "radio", "range", "button"].includes((a as HTMLInputElement).type)) || tag === "TEXTAREA" || tag === "SELECT" || a.isContentEditable;
}

// Line icons from Astra's pack 07 (24-unit grid, 2.1 stroke, currentColor). Only the drawing elements are kept.
// Constant markup (no user data), inserted with innerHTML by icon().

const PATHS: Record<string, string> = {
  "home": "<path d=\"M2 11L12 2L22 11M5 9V21H19V9M10 21V14H14V21\"/>",
  "waypoint": "<path d=\"M6 19L11 8M14 7L19 14M2 19A2.5 2.5 0 1 0 7 19A2.5 2.5 0 1 0 2 19M9 5A2.5 2.5 0 1 0 14 5A2.5 2.5 0 1 0 9 5M17 16A2.5 2.5 0 1 0 22 16A2.5 2.5 0 1 0 17 16\"/>",
  "scan": "<path d=\"M3 7V3H7M17 3H21V7M21 17V21H17M7 21H3V17M7 17V7H12V17H17V7\"/>",
  "orbit": "<path d=\"M21 12C21 15.5 17 18 12 18S3 15.5 3 12S7 6 12 6C15 6 17 6.5 19 8M19 4V8H15M12 15V21M10 11A2 2 0 1 0 14 11A2 2 0 1 0 10 11\"/>",
  "patrol": "<path d=\"M8 4H17L22 13L14 21L3 17L3 9M4 4H9L7 8M14 12L17 16L21 16\"/>",
  "down": "<path d=\"M5 9L12 16L19 9\"/>",
  "aim": "<path d=\"M5 12A7 7 0 1 1 19 12A7 7 0 1 1 5 12M12 2V7M12 17V22M2 12H7M17 12H22\"/>",
  "layers": "<path d=\"M2 7L12 2L22 7L12 12ZM2 12L12 17L22 12M2 17L12 22L22 17\"/>",
  "search": "<path d=\"M3 10A7 7 0 1 0 17 10A7 7 0 1 0 3 10M15 15L22 22\"/>",
  "plus": "<path d=\"M4 12H20M12 4V20\"/>",
  "minus": "<path d=\"M4 12H20\"/>",
  "expand": "<path d=\"M14 4H20V10M20 4L14 10M10 20H4V14M4 20L10 14\"/>",
  "undo": "<path d=\"M3 11L9 5M3 11L9 17M3 11H14Q21 11 21 19\"/>",
  "export": "<path d=\"M4 15V21H20V15M12 16V3M7 8L12 3L17 8\"/>",
  "save": "<path d=\"M3 3H17L21 7V21H3ZM8 3V9H16V3M8 21V14H16V21\"/>",
  "file": "<path d=\"M5 2H14L20 8V22H5ZM14 2V8H20M9 13H16M9 17H14\"/>",
  "folder": "<path d=\"M2 6V4H9L12 7H21V20H2V6ZM2 10H21\"/>",
  "import": "<path d=\"M4 15V21H20V15M12 3V16M7 11L12 16L17 11\"/>",
  "edit": "<path d=\"M3 21L4 15L17 2L22 7L9 20ZM14 5L19 10\"/>",
  "check": "<path d=\"M3 12L9 18L21 5\"/>",
  "triangle": "<path d=\"M12 2L22 21H2ZM12 9V13M12 17V17.2\"/>",
  "info": "<path d=\"M12 2A10 10 0 1 1 11.99 2M12 11V17M12 7V7.2\"/>",
  "close": "<path d=\"M5 5L19 19M19 5L5 19\"/>",
  "play": "<path d=\"M6 3L21 12L6 21Z\"/>",
  "stop": "<path d=\"M7 2H17L22 7V17L17 22H7L2 17V7ZM9 9H15V15H9Z\"/>",
  "profile": "<path d=\"M3 3V21H22M6 16L11 8L15 13L21 5\"/>",
  "sun": "<path d=\"M7 12A5 5 0 1 1 17 12A5 5 0 1 1 7 12M12 2V4M12 20V22M2 12H4M20 12H22M5 5L6 6M18 18L19 19M5 19L6 18M18 6L19 5\"/>",
  "settings": "<path d=\"M3 6H8M12 6H21M8 4V8H12V4ZM3 17H13M17 17H21M13 15V19H17V15Z\"/>",
  "right": "<path d=\"M9 5L16 12L9 19\"/>",
  "left": "<path d=\"M15 5L8 12L15 19\"/>",
  "up": "<path d=\"M5 15L12 8L19 15\"/>",
  "flag": "<path d=\"M5 22V3M5 4Q9 1 14 4Q18 6 21 4V14Q18 16 14 14Q9 11 5 14\"/>",
  "map": "<path d=\"M2 5L9 3L15 6L22 4V19L15 21L9 18L2 20ZM9 3V18M15 6V21\"/>",
  "terrain": "<path d=\"M2 19L9 6L13 13L16 8L22 19ZM7 10L9 12L11 10\"/>",
  "clock": "<path d=\"M12 3A9 9 0 1 1 11.99 3M12 7V12L16 14\"/>",
  "battery": "<path d=\"M2 6H20V18H2ZM23 10V14M6 10V14M10.5 10V14M15 10V14\"/>",
  "photo": "<path d=\"M3 7H7L9 4H15L17 7H21V20H3ZM8.5 13A3.5 3.5 0 1 0 15.5 13A3.5 3.5 0 1 0 8.5 13\"/>",
  "ruler": "<path d=\"M2 16L16 2L22 8L8 22ZM6 12L9 15M10 8L12 10M14 4L17 7\"/>",
  "shield": "<path d=\"M12 2L21 6V12Q20 19 12 22Q4 19 3 12V6ZM8 12L11 15L16 9\"/>",
  "launch": "<path d=\"M12 17V3M6 9L12 3L18 9M3 21H21\"/>",
  "list": "<path d=\"M3 6L5 8L8 4M12 6H21M3 16L5 18L8 14M12 16H21\"/>",
  "menu": "<path d=\"M3 5H21M3 12H21M3 19H21\"/>",
  "flight": "<path d=\"M12 2L21 21L12 17L3 21Z\"/>",
  "hold": "<path d=\"M12 2A10 10 0 1 1 3 7M8 3L12 2L11 6M12 9V15\"/>",
  "land": "<path d=\"M12 3V16M6 10L12 16L18 10M3 21H21\"/>",
  "delete": "<path d=\"M3 6H21M9 3H15M6 6L7 21H17L18 6M10 10V17M14 10V17\"/>",
  "grid": "<path d=\"M3 3H10V10H3ZM14 3H21V10H14ZM3 14H10V21H3ZM14 14H21V21H14Z\"/>",
  "phone": "<path d=\"M7 2H17V22H7ZM11 18.5H13\"/>",
};

export type IconName = keyof typeof PATHS;

/** An inline SVG icon, sized by CSS (default 18 px), drawn in the current text colour. */
export function icon(name: string, size = 18): SVGSVGElement {
  const tmp = document.createElement("span");
  tmp.innerHTML = `<svg viewBox="0 0 24 24" width="${size}" height="${size}" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" class="ic">${PATHS[name] ?? ""}</svg>`;
  return tmp.firstElementChild as SVGSVGElement;
}

/** Puts an icon in front of every element with a data-icon attribute (static markup in index.html). */
export function hydrateIcons(root: ParentNode = document): void {
  for (const el of root.querySelectorAll<HTMLElement>("[data-icon]")) {
    if (el.querySelector(":scope > svg.ic")) continue;
    el.prepend(icon(el.dataset.icon as string, Number(el.dataset.iconSize) || 18));
  }
}

// Shared pieces for the file importers (KML/KMZ in kml.ts, DJI WPML in wpml.ts, Litchi CSV in litchi.ts):
// the import result type, fresh item ids, and a tiny safe walker over a parsed XML document.
//
// Nothing here touches the DOM directly. The caller hands in a DOMParser-like object: the app passes window.DOMParser,
// the tests pass @xmldom/xmldom's. That keeps every importer testable in plain Node.
import type { GridItem, LatLon, PlanItem } from "./types";

/** What an import produced: the new plan items, plus plain-English notes about anything skipped or changed. */
export interface ImportResult {
  items: PlanItem[];
  notes: string[];
  /** The takeoff point, when the file says where it is. */
  takeoff?: LatLon;
  /**
   * What the heights in the file were measured from, when the importer knows. The planner stores heights above the
   * ground under each spot; "aboveTakeoff" heights only fly the same with terrain follow off.
   */
  heightRef?: "aboveTakeoff" | "aboveGround" | "mixed";
}

/** Anything with parseFromString: window.DOMParser in the app, @xmldom/xmldom's DOMParser in tests. */
export interface XmlParser {
  parseFromString(source: string, mimeType: string): unknown;
}

let idCounter = 0;
/** A fresh item id: a counter plus a random suffix, so ids from two imports never clash. */
export function newItemId(prefix = "kml"): string {
  idCounter += 1;
  return `${prefix}-${idCounter}-${Math.random().toString(36).slice(2, 7)}`;
}

/** An area grid with the planner's usual defaults, for an imported polygon. */
export function newGridItem(name: string, polygon: LatLon[]): GridItem {
  return {
    id: newItemId(), type: "grid", name, polygon,
    aglM: 60, speedMps: 3, gimbalPitchDeg: -90,
    frontOverlapPct: 75, sideOverlapPct: 65, angleDeg: 0, marginM: 5, crosshatch: false,
    treeDensityPct: 0, photoWidthPx: 4000,
  };
}

// Just enough of the DOM's shape to walk a parsed document, so browser and xmldom documents both fit.
export interface XNode {
  nodeType: number;
  nodeName: string;
  localName?: string | null;
  textContent: string | null;
  childNodes: ArrayLike<XNode>;
}
const ELEMENT = 1;

/** The element's name without any namespace prefix ("wpml:index" → "index"). */
export const localName = (n: XNode) => (n.localName || n.nodeName.replace(/^.*:/, ""));

export function children(n: XNode, name?: string): XNode[] {
  const out: XNode[] = [];
  for (let i = 0; i < n.childNodes.length; i++) {
    const c = n.childNodes[i];
    if (c.nodeType === ELEMENT && (name === undefined || localName(c) === name)) out.push(c);
  }
  return out;
}
export const child = (n: XNode | undefined, name: string): XNode | undefined => (n ? children(n, name)[0] : undefined);
export const text = (n: XNode | undefined) => (n?.textContent ?? "").trim();

/** Depth-first search for the first element with this local name. */
export function findFirst(n: XNode, name: string): XNode | undefined {
  for (const c of children(n)) {
    if (localName(c) === name) return c;
    const f = findFirst(c, name);
    if (f) return f;
  }
  return undefined;
}

/** Parses XML text and returns its root element. Throws a plain-English error if the text can't be a safe file. */
export function parseXmlDocument(textIn: string, parser: XmlParser, label = "KML"): XNode {
  const src = textIn.replace(/^\uFEFF/, "");
  // A DOCTYPE can declare entities that expand to huge text or pull in other files. Real KML/WPML never needs one.
  if (/<!DOCTYPE/i.test(src)) throw new Error(`This ${label} file has a DOCTYPE, which isn't allowed`);
  let doc: unknown;
  try {
    doc = parser.parseFromString(src, "text/xml");
  } catch (e) {
    throw new Error(`This file isn't valid ${label}: ${(e as Error).message.split("\n")[0]}`);
  }
  const root = (doc as { documentElement?: XNode | null } | null)?.documentElement;
  if (!root) throw new Error(`This file isn't valid ${label}: it is empty.`);
  // Browsers don't throw on bad XML; they return a document containing a <parsererror> element.
  if (localName(root) === "parsererror" || findFirst(root, "parsererror")) throw new Error(`This file isn't valid ${label}: the XML is broken.`);
  return root;
}

/**
 * One line of an export's loss report: what another program's format can't hold, what was converted, and what the
 * pilot has to set by hand in the other program.
 */
export interface LossNote {
  /** lost: not in the file at all. changed: in the file, but converted or rounded. check: set it in the other program. */
  kind: "lost" | "changed" | "check";
  text: string;
}

/** Plain number text for a file: rounded to `digits` decimals, no trailing zeros, never exponent form, no "-0". */
export function numText(n: number, digits: number): string {
  if (!Number.isFinite(n)) return "0";
  const r = Number(n.toFixed(digits));
  if (Object.is(r, -0) || r === 0) return "0";
  const s = r.toFixed(digits);
  return s.includes(".") ? s.replace(/0+$/, "").replace(/\.$/, "") : s;
}

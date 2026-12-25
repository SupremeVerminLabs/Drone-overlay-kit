// The only things the page can ask the Windows side to do. Kept small on purpose (contextIsolation, sandbox).
export type FileKind = "mission" | "kml" | "kmz";

export interface OpenedFile { name: string; data: Uint8Array }

export interface PlannerBridge {
  version: string;
  /** Shows Windows' open dialog. Kinds pick the file filters. null when cancelled. */
  openFile(kinds: FileKind[]): Promise<OpenedFile | null>;
  /** Shows Windows' save dialog and writes the bytes. Returns the chosen file name, or null when cancelled. */
  saveFile(defaultName: string, kind: FileKind, data: Uint8Array): Promise<string | null>;
  /** A .dsmission file the user double-clicked in Explorer (on start, or while the app is open). */
  onOpenFile(cb: (file: OpenedFile) => void): void;
  /** Opens an https link in the user's browser (allow-listed hosts only). */
  openExternal(url: string): Promise<void>;
}

declare global {
  interface Window { planner?: PlannerBridge }
}

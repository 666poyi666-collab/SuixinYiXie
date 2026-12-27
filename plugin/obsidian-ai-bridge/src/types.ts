import type { App, TFile } from "obsidian";

export interface BridgeSettings {
  port: number;
  token: string;
  autoStart: boolean;
  tunnelEnabled: boolean;
  lastTunnelUrl?: string;
  /** Fixed public origin, e.g. https://obsidian-mcp.example.com, served by an external named tunnel. */
  publicUrl?: string;
  maxImageWidth: number;
}

export const DEFAULT_SETTINGS: BridgeSettings = {
  port: 27123,
  token: "",
  autoStart: true,
  tunnelEnabled: false,
  maxImageWidth: 1600,
};

export type InkTool = "pencil" | "pen" | "highlighter";

export interface InkPoint {
  x: number;
  y: number;
  p: number;
}

export interface InkStroke {
  points: InkPoint[];
  color: string;
  width: number;
  tool: InkTool;
  /** Coordinate basis used by width: pdf-ink uses a 1000-wide page; HandNote uses page units. */
  sourceWidth: number;
  opacity: number;
}

export interface RenderResult {
  path?: string;
  overlayStrokeCount?: number;
  inkInfo?: Record<string, unknown>;
  base64: string;
  mimeType: string;
  width: number;
  height: number;
  page: number;
  pageCount: number;
  strokeCount: number;
  aiMarkCount?: number;
  handnotePath?: string;
  source: "pdf" | "handnote" | "image" | "pdf-ink-view" | "pdf-ink-native-review" | "pdf-ink-cache";
  text?: string;
}

export interface RenderOptions {
  inkRegion?: import("./ink-region").InkRegion;
  path: string;
  page?: number;
  width?: number;
  format?: "jpeg" | "png";
  quality?: number;
  includeText?: boolean;
}

export interface ActiveViewResult {
  active: boolean;
  type?: string;
  path?: string;
  page?: number | null;
  pageCount?: number | null;
  excerpt?: string;
  cursorLine?: number;
  render?: RenderResult;
  note?: string;
}

export interface ToolHost {
  app: App;
  settings: BridgeSettings;
  pluginDir: string;
  publicBaseUrl(): string;
  imageUrl(path: string, page: number, width: number, format: string, quality: number): string;
  renderPage(options: RenderOptions): Promise<RenderResult>;
  renderReviewedPage(options: RenderOptions): Promise<RenderResult>;
  getActiveView(includeImage: boolean, width?: number): Promise<ActiveViewResult>;
  resolveFile(path: string): TFile | null;
  isSensitivePath(path: string): boolean;
  pdfPageCount(path: string): Promise<number>;
  readPdfText(
    path: string,
    pages: number[],
    maxChars: number,
  ): Promise<{ pages: Array<{ page: number; text: string }>; truncated: boolean; nextPage: number | null }>;
  readHandnote(path: string): Promise<HandnoteData>;
}

export interface HandnotePage {
  id?: string;
  width: number;
  height: number;
  strokes: unknown[];
  items: unknown[];
  doc?: { src?: string; n?: number };
  background?: unknown;
}

export interface HandnoteData {
  path: string;
  version: number;
  pages: HandnotePage[];
  sources: Array<{
    id?: string;
    kind?: string;
    path?: string;
    name?: string;
    pages?: number;
    size?: number;
    sha256?: string;
  }>;
  mtime: number;
}

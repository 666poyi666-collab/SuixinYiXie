import { unzipSync } from "fflate";
import type { App, TFile, Vault } from "obsidian";
import type { HandnoteData, HandnotePage, InkPoint, InkStroke, InkTool } from "./types";

const DEFAULT_COLOR = "#1f1f1f";
const XY_Q = 100;
const P_Q = 1000;

function clamp01(v: number): number {
  return Math.min(1, Math.max(0, v));
}

function asNumber(value: unknown, fallback: number): number {
  return typeof value === "number" && Number.isFinite(value) ? value : fallback;
}

function asPoint(value: unknown): InkPoint | null {
  if (Array.isArray(value)) {
    const x = asNumber(value[0], NaN);
    const y = asNumber(value[1], NaN);
    if (!Number.isFinite(x) || !Number.isFinite(y)) return null;
    return { x, y, p: clamp01(asNumber(value[2], 0.6)) };
  }
  if (value && typeof value === "object") {
    const obj = value as Record<string, unknown>;
    const x = asNumber(obj.x, NaN);
    const y = asNumber(obj.y, NaN);
    if (!Number.isFinite(x) || !Number.isFinite(y)) return null;
    return { x, y, p: clamp01(asNumber(obj.p ?? obj.pressure, 0.6)) };
  }
  return null;
}

function decodeD1(values: unknown[]): InkPoint[] {
  let x = 0;
  let y = 0;
  let p = 0;
  const out: InkPoint[] = [];
  for (let i = 0; i + 3 < values.length; i += 4) {
    const dx = asNumber(values[i], 0);
    const dy = asNumber(values[i + 1], 0);
    const dp = asNumber(values[i + 2], 0);
    x += dx;
    y += dy;
    p += dp;
    out.push({ x: x / XY_Q, y: y / XY_Q, p: clamp01(p / P_Q) });
  }
  return out;
}

function decodeHandnotePoints(raw: unknown, encoded: unknown): InkPoint[] {
  if (!Array.isArray(raw) || raw.length === 0) return [];
  if (raw.some((v) => Array.isArray(v) || (v !== null && typeof v === "object"))) {
    return raw.map(asPoint).filter((p): p is InkPoint => p !== null);
  }
  if (encoded === "d1") return decodeD1(raw);
  const numbers = raw.filter((v): v is number => typeof v === "number" && Number.isFinite(v));
  if (numbers.length === raw.length && numbers.length % 4 === 0) return decodeD1(numbers);
  const out: InkPoint[] = [];
  for (let i = 0; i + 1 < numbers.length; i += 2) {
    out.push({ x: numbers[i], y: numbers[i + 1], p: 0.6 });
  }
  return out;
}

function handnoteTool(value: unknown): InkTool {
  const tool = String(value ?? "pen").toLowerCase();
  if (tool === "highlighter" || tool === "marker") return "highlighter";
  if (tool === "pencil") return "pencil";
  return "pen";
}

export async function loadHandnote(vault: Vault, file: TFile): Promise<HandnoteData> {
  const data = new Uint8Array(await vault.readBinary(file));
  const entries = unzipSync(data);
  const key = Object.keys(entries).find((name) => name === "handnote.json" || name.endsWith("/handnote.json"));
  if (!key) throw new Error(`handnote.json not found in ${file.path}`);
  const json = JSON.parse(new TextDecoder("utf-8").decode(entries[key])) as Record<string, unknown>;
  const rawPages = Array.isArray(json.pages) ? json.pages : [];
  const pages: HandnotePage[] = rawPages.map((raw) => {
    const page = (raw ?? {}) as Record<string, unknown>;
    return {
      id: typeof page.id === "string" ? page.id : undefined,
      width: asNumber(page.width, 595),
      height: asNumber(page.height, 842),
      strokes: Array.isArray(page.strokes) ? page.strokes : [],
      items: Array.isArray(page.items) ? page.items : [],
      doc: page.doc && typeof page.doc === "object" ? (page.doc as HandnotePage["doc"]) : undefined,
      background: page.background,
    };
  });
  const sources = Array.isArray(json.sources)
    ? json.sources.filter((s): s is Record<string, unknown> => Boolean(s) && typeof s === "object")
    : [];
  return {
    path: file.path,
    version: asNumber(json.version, 0),
    pages,
    sources: sources.map((source) => ({
      id: typeof source.id === "string" ? source.id : undefined,
      kind: typeof source.kind === "string" ? source.kind : undefined,
      path: typeof source.path === "string" ? source.path : undefined,
      name: typeof source.name === "string" ? source.name : undefined,
      pages: typeof source.pages === "number" ? source.pages : undefined,
      size: typeof source.size === "number" ? source.size : undefined,
      sha256: typeof source.sha256 === "string" ? source.sha256 : undefined,
    })),
    mtime: file.stat.mtime,
  };
}

export function handnoteStrokesForPage(page: HandnotePage): InkStroke[] {
  const pageWidth = page.width > 0 ? page.width : 595;
  const pageHeight = page.height > 0 ? page.height : 842;
  const strokes: InkStroke[] = [];
  for (const raw of page.strokes) {
    if (!raw || typeof raw !== "object") continue;
    const stroke = raw as Record<string, unknown>;
    const params = (stroke.params && typeof stroke.params === "object" ? stroke.params : {}) as Record<string, unknown>;
    const points = decodeHandnotePoints(stroke.pts ?? stroke.points ?? [], stroke.enc);
    if (points.length === 0) continue;
    const tool = handnoteTool(stroke.tool ?? stroke.t);
    strokes.push({
      points: points.map((p) => ({
        x: p.x / pageWidth,
        y: p.y / pageHeight,
        p: p.p,
      })),
      color: typeof stroke.color === "string" ? stroke.color : typeof stroke.c === "string" ? stroke.c : DEFAULT_COLOR,
      width: asNumber(params.width ?? params.size ?? stroke.width, tool === "highlighter" ? 14 : 2.2),
      tool,
      sourceWidth: pageWidth,
      opacity: asNumber(params.opacity, tool === "highlighter" ? 0.32 : 1),
    });
  }
  return strokes;
}

function sidecarStrokes(sidecar: Record<string, unknown>, page: number): InkStroke[] {
  const pages = sidecar.pages;
  let rawPage: unknown;
  if (Array.isArray(pages)) rawPage = pages[page - 1];
  else if (pages && typeof pages === "object") {
    const map = pages as Record<string, unknown>;
    rawPage = map[String(page)] ?? map[page];
  }
  if (!Array.isArray(rawPage)) return [];
  const strokes: InkStroke[] = [];
  for (const raw of rawPage) {
    if (!raw || typeof raw !== "object") continue;
    const stroke = raw as Record<string, unknown>;
    const rawPoints = stroke.p ?? stroke.points;
    if (!Array.isArray(rawPoints)) continue;
    const points = rawPoints.map(asPoint).filter((p): p is InkPoint => p !== null);
    if (points.length === 0) continue;
    let maxAbs = 0;
    for (const p of points) maxAbs = Math.max(maxAbs, Math.abs(p.x), Math.abs(p.y));
    const normalized = maxAbs > 1.5;
    const divisor = normalized ? 1000 : 1;
    const tool = handnoteTool(stroke.t ?? stroke.tool);
    strokes.push({
      points: points.map((p) => ({
        x: clamp01(p.x / divisor),
        y: clamp01(p.y / divisor),
        p: p.p,
      })),
      color: typeof stroke.c === "string" ? stroke.c : typeof stroke.color === "string" ? stroke.color : "#e0322a",
      width: asNumber(stroke.w ?? stroke.width, 2.5),
      tool,
      sourceWidth: 1000,
      opacity: tool === "highlighter" ? 0.32 : 1,
    });
  }
  return strokes;
}

export interface InkLookup {
  strokes: InkStroke[];
  handnotePaths: string[];
  sidecarPath?: string;
}

async function readJson(vault: Vault, file: TFile): Promise<Record<string, unknown> | null> {
  try {
    const text = await vault.cachedRead(file);
    const parsed = JSON.parse(text) as unknown;
    return parsed && typeof parsed === "object" ? (parsed as Record<string, unknown>) : null;
  } catch {
    return null;
  }
}

function sidecarCandidates(pdfPath: string): string[] {
  const candidates = [pdfPath + ".ink.json", pdfPath.replace(/\.pdf$/i, ".ink.json")];
  return Array.from(new Set(candidates));
}

export async function findInkForPdfPage(
  app: App,
  pdfPath: string,
  page: number,
  handnotes?: HandnoteData[],
): Promise<InkLookup> {
  const result: InkLookup = { strokes: [], handnotePaths: [] };
  for (const candidate of sidecarCandidates(pdfPath)) {
    const file = app.vault.getAbstractFileByPath(candidate);
    if (!file || !("stat" in file)) continue;
    const json = await readJson(app.vault, file as TFile);
    if (!json) continue;
    result.sidecarPath = candidate;
    result.strokes.push(...sidecarStrokes(json, page));
    break;
  }

  const matches = handnotes ?? (await findHandnotesForPdf(app, pdfPath));
  for (const handnote of matches) {
    result.handnotePaths.push(handnote.path);
    const index = Math.max(0, page - 1);
    const hp = handnote.pages[index];
    if (hp) result.strokes.push(...handnoteStrokesForPage(hp));
  }
  return result;
}

export async function findHandnotesForPdf(app: App, pdfPath: string): Promise<HandnoteData[]> {
  const pdfName = pdfPath.split("/").pop() ?? pdfPath;
  const all = app.vault.getFiles();
  const unique = all.filter(f => f.name === pdfName).length === 1;
  const files = all.filter((f) => f.extension === "handnote" && f.stat.size > 0);
  const matches: HandnoteData[] = [];
  for (const file of files) {
    try {
      const handnote = await loadHandnote(app.vault, file);
      const matched = handnote.sources.some((source) => {
        if (source.path) return source.path.replace(/\\/g, "/") === pdfPath;
        if (source.name) return unique && source.name === pdfName;
        return false;
      });
      if (matched) matches.push(handnote);
    } catch {
      // A broken .handnote should not break the bridge.
    }
  }
  matches.sort((a, b) => a.mtime - b.mtime);
  return matches;
}

function dirAt(points: InkPoint[], index: number): { x: number; y: number } {
  const before = points[Math.max(0, index - 1)];
  const after = points[Math.min(points.length - 1, index + 1)];
  let dx = after.x - before.x;
  let dy = after.y - before.y;
  const len = Math.hypot(dx, dy) || 1;
  dx /= len;
  dy /= len;
  return { x: dx, y: dy };
}

function drawPolygon(ctx: CanvasRenderingContext2D, points: InkPoint[], radii: number[]): void {
  if (points.length === 0) return;
  if (points.length === 1) {
    ctx.beginPath();
    ctx.arc(points[0].x, points[0].y, radii[0], 0, Math.PI * 2);
    ctx.fill();
    return;
  }

  const left: Array<{ x: number; y: number }> = [];
  const right: Array<{ x: number; y: number }> = [];
  for (let i = 0; i < points.length; i++) {
    const d = dirAt(points, i);
    const nx = -d.y;
    const ny = d.x;
    const r = radii[i];
    left.push({ x: points[i].x + nx * r, y: points[i].y + ny * r });
    right.push({ x: points[i].x - nx * r, y: points[i].y - ny * r });
  }

  const poly: Array<{ x: number; y: number }> = [];
  for (const p of left) poly.push(p);

  const endDir = dirAt(points, points.length - 1);
  const endAngle = Math.atan2(endDir.y, endDir.x);
  const end = points[points.length - 1];
  const endR = radii[radii.length - 1];
  for (let k = 1; k <= 8; k++) {
    const angle = endAngle + Math.PI / 2 - (Math.PI * k) / 8;
    poly.push({ x: end.x + Math.cos(angle) * endR, y: end.y + Math.sin(angle) * endR });
  }

  for (let i = right.length - 1; i >= 0; i--) poly.push(right[i]);

  const startDir = dirAt(points, 0);
  const startAngle = Math.atan2(startDir.y, startDir.x);
  const start = points[0];
  const startR = radii[0];
  for (let k = 1; k <= 8; k++) {
    const angle = startAngle - Math.PI / 2 - (Math.PI * k) / 8;
    poly.push({ x: start.x + Math.cos(angle) * startR, y: start.y + Math.sin(angle) * startR });
  }

  ctx.beginPath();
  ctx.moveTo(poly[0].x, poly[0].y);
  for (let i = 1; i < poly.length; i++) ctx.lineTo(poly[i].x, poly[i].y);
  ctx.closePath();
  ctx.fill();
}

export function drawInk(
  ctx: CanvasRenderingContext2D,
  strokes: InkStroke[],
  canvasWidth: number,
  canvasHeight: number,
): void {
  for (const stroke of strokes) {
    if (stroke.points.length === 0) continue;
    const points: InkPoint[] = stroke.points.map((p) => ({
      x: clamp01(p.x) * canvasWidth,
      y: clamp01(p.y) * canvasHeight,
      p: p.p,
    }));
    const widthPx = Math.max(
      0.6,
      (stroke.width / Math.max(1, stroke.sourceWidth)) * canvasWidth,
    );
    const radii = points.map((p) => {
      if (stroke.tool === "highlighter") return Math.max(0.6, widthPx / 2);
      return Math.max(0.45, (widthPx / 2) * (0.45 + 1.1 * p.p));
    });

    ctx.save();
    ctx.fillStyle = stroke.color || DEFAULT_COLOR;
    ctx.globalAlpha = stroke.opacity;
    ctx.globalCompositeOperation = stroke.tool === "highlighter" ? "multiply" : "source-over";
    drawPolygon(ctx, points, radii);
    ctx.restore();
  }
}

// Read-only desktop boundary for PDF Ink v3. Preserve existing reviewRevision
// and pageInkHash contracts. Never call loadDoc() or recovery on the real plugin.
import * as fs from "node:fs/promises";
import * as path from "node:path";
import { createHash } from "node:crypto";
import type { FileSystemAdapter, TFile } from "obsidian";
import type { RenderOptions, RenderResult, ToolHost } from "./types";
import { regionInfo, type Stroke } from "./ink-region";
import { sameNames } from "./path-resolution";

interface Document {
  pages: Record<string, Stroke[]>;
  saved?: Record<string, {strokes?: Record<string, unknown>}>;
  transaction?: unknown;
  reviewRevision?: string;
  version?: number;
}
interface RequestEntry { path: string; revision: string; savedAt: number; page: number }
export interface DesktopInk {
  file?: TFile;
  loadedPath?: string;
  doc?: Document;
  cur?: {n?: number | string};
  parseReviewDraft?(text:string): Promise<Document>;
  savingPdf?: boolean;
  dirty?: boolean;
  readFailed?: boolean;
  unloading?: boolean;
  recoveredDocs?: WeakSet<Document>;
  diskVersions?: WeakMap<Document, string | null>;
  pendingDrafts?: Map<string, {conflict?: boolean; failed?: boolean; doc?: Document}>;
  reviewSync?: {
    directory: string; desktop: boolean;
    adapter: {list(dir: string): Promise<{files: string[]}>};
    read(file: string): Promise<{entries?: RequestEntry[]} | null>;
  };
  renderForReview(options: RenderOptions): Promise<RenderResult | null>;
}

export const hash = (s: string | Buffer) => createHash("sha256").update(s).digest("hex").slice(0,24);
export function fail(inkCode: string, reason: string): never {
  throw Object.assign(new Error("[" + inkCode + "] " + reason), { inkCode });
}
const changing = (): never => fail("ink_sync_pending", "笔迹正在写入或版本已变化，请稍后重试。");

async function stat(file: string) {
  try {
    const s = await fs.lstat(file);
    if (!s.isFile() || s.isSymbolicLink()) fail("ink_path", "不是可读取的普通文件。");
    return {key:[s.ino, s.size, s.mtimeMs, s.ctimeMs].join(":"), size:s.size, time:s.mtimeMs};
  } catch (e) {
    if ((e as NodeJS.ErrnoException).code === "ENOENT") return null;
    throw e;
  }
}

function pageOf(doc: Document, page: number): Stroke[] {
  if (!doc || !doc.pages || typeof doc.pages !== "object" || Array.isArray(doc.pages)
      || (doc.version != null && ![1,2,3].includes(doc.version)))
    return fail("ink_invalid","笔迹版本或页表无效。");
  if (doc.transaction) return changing();
  if (doc.saved != null && (typeof doc.saved !== "object" || Array.isArray(doc.saved)))
    return fail("ink_invalid", "笔迹保存记录无效。");
  const rows = Object.hasOwn(doc.pages, page) ? doc.pages[page] : [];
  if (!Array.isArray(rows) || rows.some(r => !Array.isArray(r?.p) || !r.p.length ||
      r.p.some(p => !Array.isArray(p) || !Number.isFinite(p[0]) || !Number.isFinite(p[1]))))
    return fail("ink_invalid","笔迹坐标无法读取。");
  const saved = doc.saved?.[page];
  if (saved != null && (typeof saved !== "object" || Array.isArray(saved) ||
      (saved.strokes != null && (typeof saved.strokes !== "object" || Array.isArray(saved.strokes)))))
    return fail("ink_invalid","已嵌入 PDF 的笔迹索引无效。");
  return rows;
}

function memory(ink: DesktopInk, file: TFile, page: number) {
  const isCurrent = ink.file?.path === file.path;
  const live = isCurrent && ink.loadedPath === file.path ? ink.doc : undefined;
  const job = ink.pendingDrafts?.get(file.path);
  if (job?.conflict || job?.failed) fail("ink_conflict", "电脑上有未保存或冲突的笔迹，无法确认最新内容。");
  const drawingHere = ink.cur && (!Number.isInteger(ink.cur.n) || ink.cur.n === page);
  if (isCurrent && (drawingHere || ink.savingPdf || (ink.dirty && !live))) changing();
  if (isCurrent && ink.readFailed) fail("ink_read_failed","当前文档的笔迹加载失败。");
  if (live && ink.recoveredDocs?.has(live)) fail("ink_unconfirmed","当前显示的是恢复副本，请先核对版本。");
  if (live && ink.dirty) return {live, selected:live, source:"live"};
  if (job?.doc) return {live, selected:job.doc, source:"pending"};
  return {live, selected:undefined, source:"sidecar"};
}

// Tablet requests are evidence of a particular revision, never proof that
// there are no newer unsent strokes. A later desktop edit can supersede one.
async function requestState(ink: DesktopInk, file: TFile, revision?: string, time?: number) {
  const sync = ink.reviewSync;
  if (!sync?.directory || !sync.desktop) return "unknown";
  try {
    const {files} = await sync.adapter.list(sync.directory);
    let last: RequestEntry | undefined, incomplete = false;
    const requests = files.filter(p => /\/[a-f0-9]{24}\.request\.json$/.test(p));
    if (requests.length > 100) incomplete = true;
    for (const p of requests.slice(0, 100)) {
      const payload = await sync.read(p);
      if (!Array.isArray(payload?.entries)) { incomplete = true; continue; }
      for (const e of payload.entries) {
        if (e?.path !== file.path) continue;
        if (!Number.isFinite(e.savedAt) || !e.revision) { incomplete = true; continue; }
        if (!last || e.savedAt > last.savedAt) last = e;
      }
    }
    if (!last) return "unknown";
    if (last.revision !== revision && (time == null || last.savedAt > time)) return "pending";
    if (incomplete) return "unknown";
    return last.revision === revision ? "matched" : "unconfirmed";
  } catch { return "unknown"; }
}

type DiskPage = { rows: Stroke[]; saved: Document["saved"]; revision?: string };
// Keep serialized selected pages only. A new read and content digest precede
// every reuse, even for same-size writes with restored mtimes.
const cache = new Map<string, string>();
const CACHE_LIMIT = 8 * 1024 * 1024;
let bytes = 0;
async function decode(data: Buffer, ink: DesktopInk): Promise<Document> {
  try {
    const text = data.toString("utf8").replace(/^\uFEFF/, "");
    return ink.parseReviewDraft ? await ink.parseReviewDraft(text) : JSON.parse(text);
  }
  catch { return fail("ink_invalid","笔迹 JSON 不完整或损坏。"); }
}
async function diskPage(data: Buffer, page: number, ink: DesktopInk) {
  const key = hash(data) + ":" + page;
  const existing = cache.get(key);
  if (existing) {
    cache.delete(key);
    cache.set(key, existing);
    return {value:JSON.parse(existing) as DiskPage, cacheHit:true};
  }
  const doc = await decode(data,ink);
  const rows = pageOf(doc, page);
  const value: DiskPage = {rows, saved:doc.saved?.[page] ? {[page]:doc.saved[page]} : {},
    revision:typeof doc.reviewRevision === "string" ? doc.reviewRevision : undefined};
  const text = JSON.stringify(value);
  if (2 * text.length <= CACHE_LIMIT) {
    cache.set(key,text);
    bytes += 2 * text.length;
    while (cache.size > 16 || bytes > CACHE_LIMIT) {
      const first = cache.keys().next().value!;
      bytes -= 2 * cache.get(first)!.length;
      cache.delete(first);
    }
  }
  return {value, cacheHit:false};
}

async function companions(target: string) {
  const name = path.basename(target), prefix = name.slice(0,-5);
  const files = await fs.readdir(path.dirname(target));
  const copies = files.filter(s => s.startsWith(prefix + ".sync-conflict-") ||
    s.startsWith(name + ".recovery-") || s.startsWith(name + ".recovered-") ||
    s.startsWith(name + ".sync-conflict-")).sort();
  if (files.includes(name + ".pdf-ink-writing.log")) changing();
  const history = files.some(s => s.startsWith(name + ".pdf-ink-history-") || s === name + ".pdf-ink-backup.log");
  return {copies, history};
}

export async function snapshot(host: ToolHost, ink: DesktopInk, file: TFile, args: RenderOptions) {
  const page = args.page ?? 1;
  if (!Number.isSafeInteger(page) || page < 1) fail("ink_page", "请提供从 1 开始的 PDF 物理页码。");
  const adapter = host.app.vault.adapter as FileSystemAdapter;
  const root = await fs.realpath(adapter.getFullPath(""));
  const pdf = adapter.getFullPath(file.path), target = pdf + ".ink.json";
  const parent = await fs.realpath(path.dirname(target));
  const rel = path.relative(root,parent);
  if (rel === ".." || rel.startsWith(".." + path.sep) || path.isAbsolute(rel)) fail("ink_path","笔迹超出仓库。");
  const marks = pdf + ".ai-ink-" + page + ".json";
  const [pdfStamp, stamp, markStamp, side] = await Promise.all([stat(pdf), stat(target), stat(marks), companions(target)]);
  if (!pdfStamp) fail("ink_read_failed","PDF 文件不可用。");
  const disk = stamp ? await diskPage(await fs.readFile(target),page,ink) : null;
  if ((await stat(target))?.key !== stamp?.key) changing();
  const revision = disk?.value.revision;
  const sync = await requestState(ink,file,revision,stamp?.time);
  if (sync === "pending") changing();
  const mem = memory(ink,file,page);
  const persisted = disk?.value.rows, live = mem.live ? pageOf(mem.live,page) : null;
  if (!disk && !mem.selected && (live?.length || mem.live?.reviewRevision || side.history || side.copies.length))
    fail("ink_unconfirmed","缺少主笔迹文件，存在内存版本、历史或冲突副本。");
  if (mem.selected && ink.diskVersions?.has(mem.selected)) {
    const base = ink.diskVersions.get(mem.selected);
    const now = stamp ? stamp.size + ":" + Math.trunc(stamp.time) : null;
    const alreadyWritten = !!revision && revision === mem.selected.reviewRevision &&
      JSON.stringify(persisted) === JSON.stringify(pageOf(mem.selected,page));
    if (base !== now && base !== (stamp ? stamp.size + ":" + stamp.time : null) && !alreadyWritten)
      fail("ink_conflict", "内存编辑期间磁盘版本已变化。");
  }
  const rows = mem.selected ? pageOf(mem.selected,page) : persisted ?? [];
  const saved = mem.selected ? mem.selected.saved?.[page] : disk?.value.saved?.[page];
  const savedText = JSON.stringify(saved ?? null);
  const encoded = JSON.stringify(rows), token = hash(encoded);
  const model: Document = {version:3, pages:{[page]:JSON.parse(encoded)}, saved:saved ? {[page]:JSON.parse(savedText)} : {},
    reviewRevision:mem.selected?.reviewRevision ?? revision};
  // Never resurrect erased strokes by taking a union of historical copies.
  if (side.copies.length > 8) fail("ink_conflict", "当前文档存在多份待核对的笔迹副本。");
  const copies: [string,string][] = [];
  for (const name of side.copies) {
    const copy = path.join(parent, name);
    const version = await stat(copy);
    if (!version) changing();
    const other = pageOf(await decode(await fs.readFile(copy),ink),page);
    if (other.length && JSON.stringify(other) !== encoded) {
      const known = new Set(rows.map(r => JSON.stringify(r)));
      if (other.some(r => !known.has(JSON.stringify(r))))
        fail("ink_conflict","本页有尚未核对的恢复或同步冲突笔迹。未自动合并。");
    }
    copies.push([copy,version!.key]);
  }
  const sameNamePaths = sameNames(host,file.name).filter(f => f.path !== file.path).map(f => f.path).slice(0,8);
  const diagnostics = {
    documentId:hash(file.path), pageIndex:page-1, inkRevision:mem.selected ? token : revision || token,
    inkUpdatedAt:mem.selected || !stamp ? null : new Date(stamp.time).toISOString(),
    persistedStrokeCount:persisted?.length ?? null, liveStrokeCount:live?.length ?? null,
    inkLoadStatus:rows.length ? "loaded" : mem.selected || disk ? "empty_page" : "no_sidecar",
    inkSource:mem.selected || disk ? mem.source : "none",
    ...(mem.selected || disk ? {} : {inkWarning:"没有收到旁车，无法据此判定未作答。"}),
    inkSyncStatus:mem.selected ? "local_pending" : sync, cacheHit:disk?.cacheHit === true && !mem.selected,
    pageInkHash:token, ...(sameNamePaths.length ? {sameNamePaths} : {}), ...regionInfo(rows,args.inkRegion),
    ...(side.copies.length ? {verifiedCopyCount:side.copies.length} : {}),
  };
  return {model, diagnostics, check:async () => {
    const [after, pdfAfter, markAfter, latest, other] = await Promise.all([
      stat(target),stat(pdf),stat(marks),requestState(ink,file,revision,stamp?.time),companions(target)
    ]);
    if (after?.key !== stamp?.key || pdfAfter?.key !== pdfStamp.key || markAfter?.key !== markStamp?.key ||
        latest !== sync || JSON.stringify(side) !== JSON.stringify(other)) changing();
    for (const [copy,key] of copies) if ((await stat(copy))?.key !== key) changing();
    if (file.path !== args.path || ink.unloading) changing();
    const current = memory(ink,file,page);
    if (!disk && !current.selected && current.live && (current.live.reviewRevision || pageOf(current.live,page).length))
      changing();
    if (current.selected !== mem.selected || current.source !== mem.source ||
        (current.selected && (JSON.stringify(pageOf(current.selected,page)) !== encoded ||
         JSON.stringify(current.selected.saved?.[page] ?? null) !== savedText))) changing();
  }};
}

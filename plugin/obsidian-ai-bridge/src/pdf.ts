import { execFile } from "node:child_process";
import * as fs from "node:fs/promises";
import * as os from "node:os";
import * as path from "node:path";
import { promisify } from "node:util";
import { inflateSync } from "node:zlib";
import jpeg from "jpeg-js";
import {
  PDFDict,
  PDFDocument as PdfLibDocument,
  PDFName,
  PDFRawStream,
} from "pdf-lib";
import type { App } from "obsidian";
import type { TFile } from "obsidian";
import {
  getDocument,
  GlobalWorkerOptions,
  OPS,
  PDFDataRangeTransport,
  type PDFDocumentProxy,
  type PDFPageProxy,
} from "pdfjs-dist/legacy/build/pdf.mjs";
import workerSource from "pdfjs-dist/legacy/build/pdf.worker.min.mjs?raw";
import { drawInk, findInkForPdfPage } from "./ink";
import type { InkStroke, RenderResult } from "./types";

const RANGE_THRESHOLD = 8 * 1024 * 1024;
const MAX_CACHED_DOCS = 3;
const RENDER_TIMEOUT_MS = 45_000;
const NATIVE_RENDER_TIMEOUT_MS = 30_000;
const LARGE_IMAGE_AREA = 4_000_000;
const MAX_EMBEDDED_WIDTH = 1600;
const execFileAsync = promisify(execFile);

interface EmbeddedPageImage {
  width: number;
  height: number;
  jpeg: Buffer;
}

interface ImageOverride {
  objId: string;
  bitmap: ImageBitmap;
}

function downscaleRgbToJpeg(
  raw: Uint8Array,
  width: number,
  height: number,
  maxWidth: number,
): { jpeg: Buffer; width: number; height: number } {
  const outWidth = Math.max(1, Math.min(width, maxWidth));
  const outHeight = Math.max(1, Math.round((height * outWidth) / width));
  const rgb = Buffer.allocUnsafe(outWidth * outHeight * 3);
  for (let y = 0; y < outHeight; y++) {
    const srcY = Math.min(height - 1, Math.floor((y * height) / outHeight));
    const srcRow = srcY * width * 3;
    const dstRow = y * outWidth * 3;
    for (let x = 0; x < outWidth; x++) {
      const src = srcRow + Math.min(width - 1, Math.floor((x * width) / outWidth)) * 3;
      const dst = dstRow + x * 3;
      rgb[dst] = raw[src]!;
      rgb[dst + 1] = raw[src + 1]!;
      rgb[dst + 2] = raw[src + 2]!;
    }
  }
  const rgba = Buffer.allocUnsafe(outWidth * outHeight * 4);
  for (let i = 0, j = 0; i < rgb.length; i += 3, j += 4) {
    rgba[j] = rgb[i]!;
    rgba[j + 1] = rgb[i + 1]!;
    rgba[j + 2] = rgb[i + 2]!;
    rgba[j + 3] = 255;
  }
  const encoded = jpeg.encode({ data: rgba, width: outWidth, height: outHeight }, 82);
  return { jpeg: Buffer.from(encoded.data), width: outWidth, height: outHeight };
}

interface CachedDoc {
  doc: PDFDocumentProxy;
  mtime: number;
  size: number;
  lastUsed: number;
  cleanup?: () => Promise<void>;
}

export interface PdfCanvasResult {
  canvas: HTMLCanvasElement;
  pageCount: number;
  pageNumber: number;
}

function ensureWorker(): void {
  if (GlobalWorkerOptions.workerSrc) return;
  const blob = new Blob([workerSource], { type: "text/javascript" });
  GlobalWorkerOptions.workerSrc = URL.createObjectURL(blob);
}

export function canvasToBase64(
  canvas: HTMLCanvasElement,
  format: "jpeg" | "png",
  quality: number,
): { base64: string; mimeType: string } {
  const mimeType = format === "png" ? "image/png" : "image/jpeg";
  const dataUrl = canvas.toDataURL(mimeType, quality);
  const comma = dataUrl.indexOf(",");
  return { base64: dataUrl.slice(comma + 1), mimeType };
}

export class PdfService {
  private docs = new Map<string, CachedDoc>();
  private loading = new Map<string, Promise<CachedDoc>>();
  private renderChain: Promise<void> = Promise.resolve();

  constructor(
    private app: App,
    private cmapUrl: () => string,
    private standardFontUrl: () => string,
    private wasmUrl: () => string,
    private pluginDir: () => string,
    private log: (line: string) => void = () => undefined,
  ) {}

  async getDocument(file: TFile): Promise<PDFDocumentProxy> {
    const cached = this.docs.get(file.path);
    if (cached && cached.mtime === file.stat.mtime && cached.size === file.stat.size) {
      cached.lastUsed = Date.now();
      return cached.doc;
    }
    if (cached) await this.disposeEntry(file.path);

    const pending = this.loading.get(file.path);
    if (pending) {
      const entry = await pending;
      if (entry.mtime === file.stat.mtime) return entry.doc;
    }

    const task = this.load(file);
    this.loading.set(file.path, task);
    try {
      const entry = await task;
      this.docs.set(file.path, entry);
      await this.evictIfNeeded();
      return entry.doc;
    } finally {
      this.loading.delete(file.path);
    }
  }

  private async load(file: TFile): Promise<CachedDoc> {
    ensureWorker();
    const mtime = file.stat.mtime;
    const size = file.stat.size;
    const common = {
      cMapUrl: this.cmapUrl(),
      cMapPacked: true,
      standardFontDataUrl: this.standardFontUrl(),
      wasmUrl: this.wasmUrl(),
      useWasm: true,
      isOffscreenCanvasSupported: true,
      isImageDecoderSupported: true,
      verbosity: 0,
    } as const;

    if (file.stat.size <= RANGE_THRESHOLD) {
      const bytes = new Uint8Array(await this.app.vault.readBinary(file));
      const doc = await getDocument({ ...common, data: bytes }).promise;
      return { doc, mtime, size, lastUsed: Date.now() };
    }

    const fullPath = (this.app.vault.adapter as import("obsidian").FileSystemAdapter).getFullPath(file.path);
    const handle = await fs.open(fullPath, "r");
    let closed = false;
    const close = async (): Promise<void> => {
      if (closed) return;
      closed = true;
      await handle.close().catch(() => undefined);
    };

    const transport = new PDFDataRangeTransport(size, null, true);
    let rangeCount = 0;
    let rangeBytes = 0;
    const started = Date.now();
    transport.requestDataRange = (begin, end) => {
      const length = Math.max(0, Math.min(end, size) - begin);
      const buffer = new Uint8Array(length);
      rangeCount++;
      rangeBytes += length;
      const readAt = Date.now();
      void handle
        .read(buffer, 0, length, begin)
        .then(({ bytesRead }) => {
          if (rangeCount <= 5 || rangeCount % 10 === 0) {
            this.log(
              `range #${rangeCount} ${begin}+${length} read ${Date.now() - readAt}ms total=${rangeBytes}B`,
            );
          }
          const chunk = bytesRead === length ? buffer : buffer.subarray(0, bytesRead);
          transport.onDataRange(begin, chunk);
        })
        .catch(() => transport.onDataRange(begin, null));
    };

    try {
      const doc = await getDocument({
        ...common,
        range: transport,
        disableAutoFetch: true,
        disableStream: true,
        rangeChunkSize: 256 * 1024,
      }).promise;
      this.log(
        `load ${path.basename(file.path)} ${size}B pages=${doc.numPages} ranges=${rangeCount} bytes=${rangeBytes} in ${Date.now() - started}ms`,
      );
      return { doc, mtime, size, lastUsed: Date.now(), cleanup: close };
    } catch (error) {
      await close();
      throw error;
    }
  }

  async getPageCount(file: TFile): Promise<number> {
    const doc = await this.getDocument(file);
    return doc.numPages;
  }

  async getPage(file: TFile, pageNumber: number): Promise<{ doc: PDFDocumentProxy; page: PDFPageProxy; pageCount: number }> {
    const doc = await this.getDocument(file);
    const safePage = Math.max(1, Math.min(doc.numPages, Math.trunc(pageNumber)));
    const page = await doc.getPage(safePage);
    return { doc, page, pageCount: doc.numPages };
  }

  async getPageText(file: TFile, pageNumber: number): Promise<string> {
    const { page } = await this.getPage(file, pageNumber);
    const content = await page.getTextContent();
    let out = "";
    for (const raw of content.items) {
      const item = raw as { str?: unknown; hasEOL?: unknown };
      if (typeof item.str !== "string") continue;
      out += item.str;
      out += item.hasEOL ? "\n" : " ";
    }
    return out
      .replace(/[ \t]+\n/g, "\n")
      .replace(/[ \t]{2,}/g, " ")
      .replace(/\n{3,}/g, "\n\n")
      .trim();
  }

  private findLargestImage(
    pdf: PdfLibDocument,
    resources: unknown,
    depth = 0,
  ): { width: number; height: number; stream: PDFRawStream; filter: string; colorSpace: string } | null {
    if (!resources || depth > 5) return null;
    const dict = resources instanceof PDFDict ? resources : pdf.context.lookup(resources as never);
    if (!(dict instanceof PDFDict)) return null;
    const xobjects = dict.lookup(PDFName.of("XObject"));
    if (!(xobjects instanceof PDFDict)) return null;

    let best: { width: number; height: number; stream: PDFRawStream; filter: string; colorSpace: string } | null = null;
    for (const ref of xobjects.values()) {
      const object = pdf.context.lookup(ref as never);
      if (!(object instanceof PDFRawStream)) continue;
      const dict = object.dict;
      const subtype = dict.get(PDFName.of("Subtype"))?.toString();
      if (subtype === "/Image") {
        const width = Number(dict.get(PDFName.of("Width"))?.toString() ?? 0);
        const height = Number(dict.get(PDFName.of("Height"))?.toString() ?? 0);
        if (!Number.isFinite(width) || !Number.isFinite(height)) continue;
        const candidate = {
          width,
          height,
          stream: object,
          filter: dict.get(PDFName.of("Filter"))?.toString() ?? "",
          colorSpace: dict.get(PDFName.of("ColorSpace"))?.toString() ?? "",
        };
        if (!best || candidate.width * candidate.height > best.width * best.height) best = candidate;
      } else if (subtype === "/Form") {
        const nested = this.findLargestImage(
          pdf,
          dict.lookup(PDFName.of("Resources")),
          depth + 1,
        );
        if (nested && (!best || nested.width * nested.height > best.width * best.height)) best = nested;
      }
    }
    return best;
  }

  private async extractPageImage(file: TFile, pageNumber: number): Promise<EmbeddedPageImage | null> {
    const started = Date.now();
    const adapter = this.app.vault.adapter as import("obsidian").FileSystemAdapter;
    const bytes = await fs.readFile(adapter.getFullPath(file.path));
    const pdf = await PdfLibDocument.load(bytes, {
      updateMetadata: false,
      ignoreEncryption: true,
    });
    const page = pdf.getPage(pageNumber - 1);
    const found = this.findLargestImage(pdf, page.node.Resources());
    if (!found) return null;
    this.log(
      `embedded image p${pageNumber} ${found.width}x${found.height} filter=${found.filter} compressed=${found.stream.contents.length}B`,
    );

    let jpegBytes: Buffer;
    let width = found.width;
    let height = found.height;
    if (found.filter.includes("DCTDecode")) {
      jpegBytes = Buffer.from(found.stream.contents);
    } else if (found.filter.includes("FlateDecode") && found.colorSpace.includes("DeviceRGB")) {
      const raw = inflateSync(Buffer.from(found.stream.contents));
      const expected = found.width * found.height * 3;
      if (raw.length !== expected) {
        this.log(`embedded image p${pageNumber} unexpected decoded length ${raw.length} != ${expected}`);
        return null;
      }
      const scaled = downscaleRgbToJpeg(raw, found.width, found.height, MAX_EMBEDDED_WIDTH);
      jpegBytes = scaled.jpeg;
      width = scaled.width;
      height = scaled.height;
    } else {
      this.log(`embedded image p${pageNumber} unsupported filter/colorspace ${found.filter} ${found.colorSpace}`);
      return null;
    }

    this.log(
      `embedded image p${pageNumber} prepared ${width}x${height} jpeg=${jpegBytes.length}B in ${Date.now() - started}ms`,
    );
    return { width, height, jpeg: jpegBytes };
  }

  private async resolveLargeImage(
    file: TFile,
    page: PDFPageProxy,
    pageNumber: number,
  ): Promise<ImageOverride | null> {
    const operatorList = await page.getOperatorList();
    let target: { objId: string; width: number; height: number } | null = null;
    for (let i = 0; i < operatorList.fnArray.length; i++) {
      if (operatorList.fnArray[i] !== OPS.paintImageXObject) continue;
      const args = operatorList.argsArray[i] as [string, number, number] | undefined;
      if (!args || typeof args[0] !== "string") continue;
      const width = Number(args[1]);
      const height = Number(args[2]);
      if (!Number.isFinite(width) || !Number.isFinite(height)) continue;
      if (!target || width * height > target.width * target.height) {
        target = { objId: args[0], width, height };
      }
    }
    if (!target || target.width * target.height < LARGE_IMAGE_AREA) return null;
    this.log(
      `large image p${pageNumber} ${target.objId} ${target.width}x${target.height} area=${target.width * target.height}`,
    );

    const embedded = await this.extractPageImage(file, pageNumber);
    if (!embedded) return null;
    const jpegBuffer = embedded.jpeg.buffer.slice(
      embedded.jpeg.byteOffset,
      embedded.jpeg.byteOffset + embedded.jpeg.byteLength,
    ) as ArrayBuffer;
    const blob = new Blob([jpegBuffer], { type: "image/jpeg" });
    const bitmap = await createImageBitmap(blob);
    if (page.objs.has(target.objId)) page.objs.delete(target.objId);
    page.objs.resolve(target.objId, {
      bitmap,
      width: target.width,
      height: target.height,
      interpolate: true,
    });
    this.log(`large image p${pageNumber} override bitmap ${bitmap.width}x${bitmap.height}`);
    return { objId: target.objId, bitmap };
  }

  async renderPdfCanvas(file: TFile, pageNumber: number, width: number): Promise<PdfCanvasResult> {
    // PDF.js shares one worker for every document. Letting two page renders
    // overlap makes the second request wait inside getPage for a long time,
    // which looks like a hang to the MCP client. Serialize renders globally.
    const previous = this.renderChain;
    let release!: () => void;
    const current = new Promise<void>((resolve) => {
      release = resolve;
    });
    this.renderChain = previous.then(() => current);
    await previous.catch(() => undefined);
    try {
      return await this.renderPdfCanvasCore(file, pageNumber, width);
    } catch (error) {
      const message = error instanceof Error ? error.message : String(error);
      if (!message.includes("timed out") && !message.includes("Rendering cancelled")) {
        throw error;
      }
      this.log(`PDF.js fallback p${pageNumber}: ${message}`);
      return await this.renderNativePage(file, pageNumber, width);
    } finally {
      release();
    }
  }

  private async renderNativePage(
    file: TFile,
    pageNumber: number,
    width: number,
  ): Promise<PdfCanvasResult> {
    const adapter = this.app.vault.adapter as import("obsidian").FileSystemAdapter;
    const script = path.join(this.pluginDir(), "render_page.py");
    const tempDir = path.join(os.tmpdir(), "obsidian-ai-bridge");
    await fs.mkdir(tempDir, { recursive: true });
    const output = path.join(tempDir, `p${pageNumber}-${Date.now()}.png`);
    const args = [adapter.getFullPath(file.path), String(pageNumber), String(width), output];
    const commands: Array<{ command: string; prefix: string[] }> = [
      { command: "python", prefix: [] },
      { command: "py", prefix: ["-3"] },
    ];
    let lastError: unknown = null;
    try {
      for (const candidate of commands) {
        try {
          const started = Date.now();
          const { stdout } = await execFileAsync(candidate.command, [...candidate.prefix, script, ...args], {
            timeout: NATIVE_RENDER_TIMEOUT_MS,
            windowsHide: true,
            encoding: "utf8",
            maxBuffer: 1024 * 1024,
          });
          const line = stdout.trim().split(/\r?\n/).filter(Boolean).pop() ?? "{}";
          const info = JSON.parse(line) as { width?: number; height?: number; pageCount?: number };
          const bytes = await fs.readFile(output);
          const buffer = bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength) as ArrayBuffer;
          const bitmap = await createImageBitmap(new Blob([buffer], { type: "image/png" }));
          const canvas = document.createElement("canvas");
          canvas.width = bitmap.width;
          canvas.height = bitmap.height;
          const ctx = canvas.getContext("2d");
          if (!ctx) {
            bitmap.close();
            throw new Error("Canvas 2D context unavailable");
          }
          ctx.fillStyle = "#ffffff";
          ctx.fillRect(0, 0, canvas.width, canvas.height);
          ctx.drawImage(bitmap, 0, 0);
          bitmap.close();
          this.log(
            `native render p${pageNumber} ${canvas.width}x${canvas.height} in ${Date.now() - started}ms`,
          );
          return {
            canvas,
            pageCount: Number(info.pageCount) || pageNumber,
            pageNumber,
          };
        } catch (error) {
          lastError = error;
          const code = (error as { code?: string }).code;
          if (code !== "ENOENT") throw error;
        }
      }
      throw lastError instanceof Error ? lastError : new Error(String(lastError));
    } finally {
      await fs.unlink(output).catch(() => undefined);
    }
  }

  private async renderPdfCanvasCore(file: TFile, pageNumber: number, width: number): Promise<PdfCanvasResult> {
    const started = Date.now();
    this.log(`getPage start p${pageNumber}`);
    const { page, pageCount } = await this.getPage(file, pageNumber);
    const gotPage = Date.now();
    this.log(`getPage done p${pageNumber} ${gotPage - started}ms`);
    let override: ImageOverride | null = null;
    try {
      override = await this.resolveLargeImage(file, page, pageNumber);
    } catch (error) {
      this.log(`large image p${pageNumber} override failed: ${error instanceof Error ? error.message : String(error)}`);
    }

    const baseViewport = page.getViewport({ scale: 1 });
    const scale = Math.max(0.2, Math.min(4, width / baseViewport.width));
    const viewport = page.getViewport({ scale });
    const canvas = document.createElement("canvas");
    canvas.width = Math.max(1, Math.round(viewport.width));
    canvas.height = Math.max(1, Math.round(viewport.height));
    const ctx = canvas.getContext("2d");
    if (!ctx) throw new Error("Canvas 2D context unavailable");
    ctx.fillStyle = "#ffffff";
    ctx.fillRect(0, 0, canvas.width, canvas.height);
    this.log(`render start p${pageNumber} ${canvas.width}x${canvas.height}`);
    const renderTask = page.render({ canvas, viewport, background: "#ffffff" });
    let timer: ReturnType<typeof setTimeout> | undefined;
    let timedOut = false;
    const timeout = new Promise<never>((_, reject) => {
      timer = setTimeout(() => {
        timedOut = true;
        this.log(`render timeout p${pageNumber} after ${RENDER_TIMEOUT_MS}ms`);
        renderTask.cancel();
        reject(new Error(`PDF page ${pageNumber} render timed out after ${RENDER_TIMEOUT_MS / 1000}s`));
      }, RENDER_TIMEOUT_MS);
    });
    try {
      await Promise.race([renderTask.promise, timeout]);
    } catch (error) {
      if (error instanceof Error && error.message.includes("timed out")) {
        await this.disposeEntry(file.path).catch(() => undefined);
      }
      throw error;
    } finally {
      if (timer) clearTimeout(timer);
      if (override && !timedOut) {
        page.objs.delete(override.objId);
        override.bitmap.close();
      }
    }
    this.log(`render done p${pageNumber}`);
    this.log(
      `render ${path.basename(file.path)} p${pageNumber} ${canvas.width}x${canvas.height} getPage=${gotPage - started}ms render=${Date.now() - gotPage}ms`,
    );
    return { canvas, pageCount, pageNumber };
  }

  async renderPdfPage(
    file: TFile,
    pageNumber: number,
    width: number,
    format: "jpeg" | "png",
    quality: number,
    options: { skipInk?: boolean; pageCount?: number } = {},
  ): Promise<RenderResult> {
    const started = Date.now();
    const rendered = await this.renderPdfCanvas(file, pageNumber, width);
    const renderedAt = Date.now();
    let ink: InkStroke[] = [];
    let handnotePath: string | undefined;
    if (!options.skipInk) {
      const lookup = await findInkForPdfPage(this.app, file.path, rendered.pageNumber);
      ink = lookup.strokes;
      handnotePath = lookup.handnotePaths[lookup.handnotePaths.length - 1];
      drawInk(rendered.canvas.getContext("2d")!, ink, rendered.canvas.width, rendered.canvas.height);
    }
    const inkedAt = Date.now();
    const { base64, mimeType } = canvasToBase64(rendered.canvas, format, quality);
    this.log(
      `page ${rendered.pageNumber}: render=${renderedAt - started}ms ink=${inkedAt - renderedAt}ms encode=${Date.now() - inkedAt}ms total=${Date.now() - started}ms`,
    );
    return {
      base64,
      mimeType,
      width: rendered.canvas.width,
      height: rendered.canvas.height,
      page: rendered.pageNumber,
      pageCount: options.pageCount ?? rendered.pageCount,
      strokeCount: ink.length,
      handnotePath,
      source: "pdf",
    };
  }

  async getText(
    file: TFile,
    pages: number[],
    maxChars: number,
  ): Promise<{ pages: Array<{ page: number; text: string }>; truncated: boolean; nextPage: number | null }> {
    const pageCount = await this.getPageCount(file);
    const out: Array<{ page: number; text: string }> = [];
    let used = 0;
    let truncated = false;
    let nextPage: number | null = null;
    for (const pageNumber of pages) {
      if (pageNumber < 1 || pageNumber > pageCount) continue;
      if (used >= maxChars) {
        truncated = true;
        nextPage = pageNumber;
        break;
      }
      const text = await this.getPageText(file, pageNumber);
      const room = maxChars - used;
      if (text.length > room) {
        out.push({ page: pageNumber, text: text.slice(0, room) });
        truncated = true;
        nextPage = pageNumber;
        break;
      }
      out.push({ page: pageNumber, text });
      used += text.length;
    }
    return { pages: out, truncated, nextPage };
  }

  async disposeEntry(path: string): Promise<void> {
    const cached = this.docs.get(path);
    if (!cached) return;
    this.docs.delete(path);
    await cached.doc.loadingTask.destroy().catch(() => undefined);
    if (cached.cleanup) await cached.cleanup();
  }

  private async evictIfNeeded(): Promise<void> {
    while (this.docs.size > MAX_CACHED_DOCS) {
      let oldestPath: string | null = null;
      let oldest = Number.POSITIVE_INFINITY;
      for (const [path, entry] of this.docs) {
        if (entry.lastUsed < oldest) {
          oldest = entry.lastUsed;
          oldestPath = path;
        }
      }
      if (!oldestPath) break;
      await this.disposeEntry(oldestPath);
    }
  }

  async dispose(): Promise<void> {
    const paths = Array.from(this.docs.keys());
    for (const path of paths) await this.disposeEntry(path);
  }
}

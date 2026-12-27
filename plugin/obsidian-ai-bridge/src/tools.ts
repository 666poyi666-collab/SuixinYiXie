import { reviewError } from "./ink-review";
import { reviewPath } from "./path-resolution";
import { PAGE_HTML, PAGE_MIME, PAGE_URI } from "./page-card";
import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { TFile } from "obsidian";
import type { ToolHost } from "./types";

type ToolResult = {
  content: Array<{ type: "text"; text: string } | { type: "image"; data: string; mimeType: string }>;
  isError?: boolean;
  structuredContent?: Record<string, unknown>;
  _meta?: Record<string, unknown>;
};

const READ_ONLY = {
  readOnlyHint: true,
  destructiveHint: false,
  idempotentHint: true,
  openWorldHint: false,
} as const;

function textResult(value: unknown): ToolResult {
  return {
    content: [{ type: "text", text: JSON.stringify(value, null, 2) }],
  };
}

function errorResult(error: unknown): ToolResult {
  const details = reviewError(error);
  if (details) return {isError:true, content:[{type:"text",text:JSON.stringify(details)}],
    structuredContent:details, _meta:{pageInfo:details}};
  const message = error instanceof Error ? error.message : String(error);
  return { isError: true, content: [{ type: "text", text: `Error: ${message}` }] };
}

function normalizePath(input: string): string {
  return input.replace(/\\/g, "/").replace(/^\/+/, "").trim();
}

function isTextExtension(ext: string): boolean {
  return new Set([
    "md",
    "markdown",
    "txt",
    "tex",
    "json",
    "jsonl",
    "csv",
    "tsv",
    "html",
    "htm",
    "css",
    "js",
    "mjs",
    "cjs",
    "ts",
    "tsx",
    "jsx",
    "py",
    "java",
    "c",
    "h",
    "cpp",
    "hpp",
    "cs",
    "go",
    "rs",
    "sh",
    "ps1",
    "yaml",
    "yml",
    "toml",
    "ini",
    "xml",
    "log",
    "canvas",
  ]).has(ext);
}

function countWords(text: string): { words: number; chars: number; lines: number } {
  const cjk = text.match(/[\u3400-\u9fff]/g)?.length ?? 0;
  const latin = text.match(/[A-Za-z0-9_]+/g)?.length ?? 0;
  return {
    words: cjk + latin,
    chars: text.length,
    lines: text.length === 0 ? 0 : text.split(/\r?\n/).length,
  };
}

function parsePageSpec(spec: string, pageCount: number): number[] {
  const trimmed = spec.trim().toLowerCase();
  if (!trimmed || trimmed === "1") return [1];
  if (trimmed === "all") return Array.from({ length: pageCount }, (_, i) => i + 1);
  const pages = new Set<number>();
  for (const part of trimmed.split(",")) {
    const token = part.trim();
    if (!token) continue;
    const range = token.match(/^(\d+)\s*-\s*(\d+)$/);
    if (range) {
      const start = Math.max(1, Number.parseInt(range[1], 10));
      const end = Math.min(pageCount, Number.parseInt(range[2], 10));
      for (let page = start; page <= end; page++) pages.add(page);
      continue;
    }
    const single = Number.parseInt(token, 10);
    if (Number.isFinite(single) && single >= 1 && single <= pageCount) pages.add(single);
  }
  return pages.size > 0 ? Array.from(pages).sort((a, b) => a - b) : [1];
}

function fileKind(file: TFile): string {
  if (file.extension === "pdf") return "pdf";
  if (file.extension === "handnote") return "handnote";
  if (["png", "jpg", "jpeg", "webp", "gif", "bmp"].includes(file.extension)) return "image";
  if (isTextExtension(file.extension)) return "text";
  return "binary";
}

function fileMeta(file: TFile): Record<string, unknown> {
  return {
    path: file.path,
    name: file.name,
    extension: file.extension,
    size: file.stat.size,
    mtime: file.stat.mtime,
    kind: fileKind(file),
  };
}

function resolveOrThrow(host: ToolHost, rawPath: string): TFile {
  const clean = normalizePath(rawPath);
  if (!clean) throw new Error("path is required");
  if (host.isSensitivePath(clean)) throw new Error(`Refusing to access a private path: ${clean}`);
  const file = host.resolveFile(clean);
  if (!file) throw new Error(`File not found: ${clean}`);
  return file;
}

function canonicalUrl(host: ToolHost, file: TFile): string {
  return `obsidian://open?vault=${encodeURIComponent(host.app.vault.getName())}&file=${encodeURIComponent(file.path)}`;
}

function idToPath(rawId: string): string {
  const id = rawId.trim();
  if (!id.toLowerCase().startsWith("obsidian://")) return normalizePath(id);
  try {
    const parsed = new URL(id);
    const file = parsed.searchParams.get("file");
    if (file) return normalizePath(decodeURIComponent(file));
  } catch {
    // Fall through to a plain path when the id is not a valid URL.
  }
  return normalizePath(id);
}

function scoreFile(file: TFile, query: string, content: string | null): number {
  const q = query.trim().toLowerCase();
  if (!q) return 0;
  const path = file.path.toLowerCase();
  const name = file.name.toLowerCase();
  if (name === q) return 100;
  if (name.startsWith(q)) return 90;
  if (name.includes(q)) return 80;
  if (path.includes(q)) return 60;
  const tokens = q.split(/\s+/).filter(Boolean);
  if (tokens.length > 1) {
    const haystack = `${path}\n${content?.toLowerCase() ?? ""}`;
    if (tokens.every((token) => haystack.includes(token))) return 40;
  }
  if (content) {
    const lower = content.toLowerCase();
    if (lower.includes(q)) return 30;
  }
  return 0;
}

function kindBoost(file: TFile): number {
  if (file.extension === "pdf" || ["md", "markdown"].includes(file.extension)) return 25;
  if (file.extension === "handnote") return 10;
  return 0;
}

async function standardSearch(host: ToolHost, query: string): Promise<Array<{ id: string; title: string; url: string }>> {
  const files = host.app.vault
    .getFiles()
    .filter(
      (file) =>
        !host.isSensitivePath(file.path) &&
        !file.path.startsWith("_diag/") &&
        !file.path.endsWith(".ink.json") &&
        !file.path.endsWith(".bak-ai-bridge"),
    );
  const ranked: Array<{ score: number; file: TFile }> = [];
  for (const file of files) {
    let content: string | null = null;
    if (isTextExtension(file.extension) && file.stat.size <= 2 * 1024 * 1024) {
      try {
        content = await host.app.vault.cachedRead(file);
      } catch {
        content = null;
      }
    }
    const score = scoreFile(file, query, content);
    if (score > 0) ranked.push({ score: score + kindBoost(file), file });
  }
  ranked.sort((a, b) => b.score - a.score || b.file.stat.mtime - a.file.stat.mtime);
  return ranked.slice(0, 20).map(({ file }) => ({
    id: file.path,
    title: file.basename || file.name,
    url: canonicalUrl(host, file),
  }));
}

async function standardFetch(host: ToolHost, rawId: string): Promise<Record<string, unknown>> {
  const file = resolveOrThrow(host, idToPath(rawId));
  const base = fileMeta(file);
  const url = canonicalUrl(host, file);
  if (isTextExtension(file.extension)) {
    const raw = await host.app.vault.cachedRead(file);
    const counts = countWords(raw);
    const maxChars = 60000;
    const text = raw.length > maxChars ? raw.slice(0, maxChars) : raw;
    return {
      id: file.path,
      title: file.name,
      text,
      url,
      metadata: { ...base, pageCount: null, ...counts, truncated: raw.length > maxChars },
    };
  }
  if (file.extension === "pdf") {
    const pageCount = await host.pdfPageCount(file.path);
    const pages = Array.from({ length: Math.min(pageCount, 8) }, (_, index) => index + 1);
    const extracted = await host.readPdfText(file.path, pages, 30000);
    const readable = extracted.pages.filter((page) => page.text.trim());
    const text =
      readable.length > 0
        ? readable.map((page) => `--- page ${page.page} ---\n${page.text}`).join("\n\n")
        : `[Scanned PDF: ${pageCount} pages, no selectable text on pages 1-${pages.length}. Use render_page with this id and a page number to view the page image and any handwriting.]`;
    return {
      id: file.path,
      title: file.name,
      text,
      url,
      metadata: {
        ...base,
        pageCount,
        pagesExtracted: pages,
        pagesWithText: readable.length,
        truncated: extracted.truncated,
        hint: readable.length === 0 ? "Call render_page to read the scanned pages as images." : undefined,
      },
    };
  }
  if (file.extension === "handnote") {
    const handnote = await host.readHandnote(file.path);
    const source = handnote.sources.find((item) => item.kind === "pdf" && item.path);
    return {
      id: file.path,
      title: file.name,
      text: `[HandNote notebook: ${handnote.pages.length} pages. Use render_page with this id and a page number to view the handwritten page.]`,
      url,
      metadata: {
        ...base,
        pageCount: handnote.pages.length,
        sourcePath: source?.path ?? null,
        strokes: handnote.pages.reduce((sum, page) => sum + page.strokes.length, 0),
      },
    };
  }
  return {
    id: file.path,
    title: file.name,
    text: `[Binary or image file: ${file.path}. Use render_page to view it.]`,
    url,
    metadata: { ...base, pageCount: null },
  };
}

export function registerTools(server: McpServer, host: ToolHost): void {
  server.registerTool(
    "vault_info",
    {
      title: "Vault info",
      description:
        "Describe the connected Obsidian vault and the active file. Use this first to learn the vault name, file counts, and what the user is currently looking at. Does not expose the access token.",
      inputSchema: {},
      annotations: READ_ONLY,
    },
    async () =>
      errorResultOr(
        async () => {
          const files = host.app.vault.getFiles().filter((file) => !host.isSensitivePath(file.path));
          const active = await host.getActiveView(false);
          return textResult({
            vault: host.app.vault.getName(),
            fileCount: files.length,
            pdfCount: files.filter((file) => file.extension === "pdf").length,
            handnoteCount: files.filter((file) => file.extension === "handnote").length,
            markdownCount: files.filter((file) => ["md", "markdown"].includes(file.extension)).length,
            active,
            endpoint: host.publicBaseUrl(),
            pageCountPolicy: {
              pdf: "PDF 实际页数，由 PDF.js numPages 返回。",
              handnote: "HandNote 页面数组长度。",
              markdown: "Markdown 没有固定页数；返回字数、字符数与行数，不编造页数。",
            },
            tools: [
              "search",
              "fetch",
              "search_vault",
              "vault_info",
              "list_files",
              "read_document",
              "render_page",
              "switch_obsidian_view",
              "render_review_ink",
              "render_page_image",
              "render_page_card",
              "get_active_view",
            ],
          });
        },
      ),
  );

  server.registerTool(
    "list_files",
    {
      title: "List files",
      description:
        "List files in the Obsidian vault. Optionally limit to a folder or extensions. Returns paths, sizes, modification times, and a hint for PDFs that already have an ink sidecar.",
      inputSchema: {
        folder: z.string().optional().describe("Folder path, for example 数学/胡源. Omit for the whole vault."),
        extensions: z
          .array(z.string())
          .optional()
          .describe('Only these extensions, without dots, for example ["pdf","md"].'),
        limit: z.number().int().min(1).max(500).optional().describe("Maximum results, default 100."),
        sort: z.enum(["name", "mtime", "size"]).optional().describe("Sort order, default mtime descending."),
      },
      annotations: READ_ONLY,
    },
    async (args) =>
      errorResultOr(async () => {
        const folder = args.folder ? normalizePath(args.folder) : "";
        const allowed = args.extensions?.map((ext) => ext.replace(/^\./, "").toLowerCase());
        const limit = args.limit ?? 100;
        const sort = args.sort ?? "mtime";
        let files = host.app.vault.getFiles().filter((file) => !host.isSensitivePath(file.path));
        if (folder) {
          files = files.filter((file) => file.path === folder || file.path.startsWith(folder + "/"));
        }
        if (allowed && allowed.length > 0) {
          files = files.filter((file) => allowed.includes(file.extension.toLowerCase()));
        }
        files.sort((a, b) => {
          if (sort === "name") return a.path.localeCompare(b.path, "zh-CN");
          if (sort === "size") return b.stat.size - a.stat.size;
          return b.stat.mtime - a.stat.mtime;
        });
        const total = files.length;
        const page = files.slice(0, limit).map((file) => {
          const meta = fileMeta(file);
          if (file.extension === "pdf") {
            meta.hasInkSidecar = Boolean(host.app.vault.getAbstractFileByPath(file.path + ".ink.json"));
          }
          return meta;
        });
        return textResult({ folder: folder || "/", total, returned: page.length, truncated: total > page.length, files: page });
      }),
  );

  server.registerTool(
    "search_vault",
    {
      title: "Search vault (advanced)",
      description:
        "Advanced search over file paths and plain-text file contents. Returns match snippets and line numbers. For ChatGPT company knowledge or deep research, use the standard search and fetch tools instead.",
      inputSchema: {
        query: z.string().min(1).describe("Text to search for."),
        folder: z.string().optional().describe("Limit to this folder and its children."),
        limit: z.number().int().min(1).max(100).optional().describe("Maximum matches, default 30."),
        searchContent: z.boolean().optional().describe("Also search text file contents, default true."),
        caseSensitive: z.boolean().optional().describe("Case-sensitive search, default false."),
      },
      annotations: READ_ONLY,
    },
    async (args) =>
      errorResultOr(async () => {
        const folder = args.folder ? normalizePath(args.folder) : "";
        const limit = args.limit ?? 30;
        const searchContent = args.searchContent !== false;
        const needle = args.caseSensitive ? args.query : args.query.toLowerCase();
        const matches: Array<{ path: string; line: number | null; text: string }> = [];
        let scannedFiles = 0;
        let scannedBytes = 0;
        let truncated = false;
        const files = host.app.vault.getFiles().filter((file) => !host.isSensitivePath(file.path));
        for (const file of files) {
          if (matches.length >= limit) {
            truncated = true;
            break;
          }
          if (folder && !(file.path === folder || file.path.startsWith(folder + "/"))) continue;
          scannedFiles++;
          const haystackPath = args.caseSensitive ? file.path : file.path.toLowerCase();
          if (haystackPath.includes(needle)) {
            matches.push({ path: file.path, line: null, text: file.path });
          }
          if (!searchContent || !isTextExtension(file.extension) || file.stat.size > 2 * 1024 * 1024) continue;
          if (scannedBytes > 25 * 1024 * 1024) {
            truncated = true;
            break;
          }
          try {
            const content = await host.app.vault.cachedRead(file);
            scannedBytes += content.length;
            const lines = content.split(/\r?\n/);
            for (let i = 0; i < lines.length; i++) {
              const line = lines[i];
              const haystack = args.caseSensitive ? line : line.toLowerCase();
              if (!haystack.includes(needle)) continue;
              matches.push({
                path: file.path,
                line: i + 1,
                text: line.length > 300 ? line.slice(0, 300) + "…" : line,
              });
              if (matches.length >= limit) {
                truncated = true;
                break;
              }
            }
          } catch {
            // Ignore unreadable files; the rest of the vault is still searchable.
          }
        }
        return textResult({
          query: args.query,
          scannedFiles,
          scannedBytes,
          returned: matches.length,
          truncated,
          matches,
        });
      }),
  );

  server.registerTool(
    "search",
    {
      title: "Search",
      description:
        "Search the Obsidian vault for documents relevant to a query. Returns a JSON object with a results array; each result has id, title, and url. Use the id with the fetch tool to read the document.",
      inputSchema: {
        query: z.string().min(1).describe("The search query."),
      },
      annotations: READ_ONLY,
    },
    async (args) =>
      errorResultOr(async () => {
        const results = await standardSearch(host, args.query);
        return textResult({ results });
      }),
  );

  server.registerTool(
    "fetch",
    {
      title: "Fetch",
      description:
        "Fetch one Obsidian document by the id returned from search. Returns a JSON object with id, title, text, url, and optional metadata. For scanned PDFs and handwritten notebooks, follow the metadata hint and call render_page for page images.",
      inputSchema: {
        id: z.string().min(1).describe("Document id from search, normally a vault-relative path."),
      },
      annotations: READ_ONLY,
    },
    async (args) =>
      errorResultOr(async () => {
        const document = await standardFetch(host, args.id);
        return textResult(document);
      }),
  );

  server.registerTool(
    "read_document",
    {
      title: "Read document",
      description:
        "Read one vault file. For PDFs it returns the real page count (PDF.js numPages) and optional extracted text for selected pages. For .handnote it returns page counts and source metadata. For Markdown/text it returns the requested line range plus word count. Markdown has no fixed page count.",
      inputSchema: {
        path: z.string().describe("Vault-relative path, for example 数学/胡源/圆锥曲线.pdf."),
        pages: z.string().optional().describe('PDF pages: "1", "1-3", "1,4,7" or "all". Default "1".'),
        includeText: z.boolean().optional().describe("Include extracted PDF/text content, default true."),
        startLine: z.number().int().min(1).optional().describe("First line for Markdown/text, default 1."),
        endLine: z.number().int().min(1).optional().describe("Last line for Markdown/text, default startLine+399."),
        maxChars: z.number().int().min(500).max(200000).optional().describe("PDF text budget, default 40000."),
      },
      annotations: READ_ONLY,
    },
    async (args) =>
      errorResultOr(async () => {
        const file = resolveOrThrow(host, args.path);
        const base = fileMeta(file);
        if (file.extension === "pdf") {
          const pageCount = await host.pdfPageCount(file.path);
          const pageNumbers = parsePageSpec(args.pages ?? "1", pageCount);
          const includeText = args.includeText !== false;
          const extracted = includeText
            ? await host.readPdfText(file.path, pageNumbers, args.maxChars ?? 40000)
            : { pages: [], truncated: false, nextPage: null };
          return textResult({
            ...base,
            pageCount,
            pageCountNote: "PDF 实际页数（PDF.js numPages）",
            pagesRequested: pageNumbers,
            pages: extracted.pages,
            textExtracted: includeText,
            truncated: extracted.truncated,
            nextPage: extracted.nextPage,
            hint:
              extracted.pages.length > 0 && extracted.pages.every((p) => !p.text.trim())
                ? "This PDF has no selectable text on these pages (likely scanned). Use render_page to see the page image."
                : undefined,
          });
        }
        if (file.extension === "handnote") {
          const handnote = await host.readHandnote(file.path);
          const sourceById = new Map(
            handnote.sources
              .filter((source): source is typeof source & { id: string } => typeof source.id === "string")
              .map((source) => [source.id, source] as const),
          );
          return textResult({
            ...base,
            pageCount: handnote.pages.length,
            pageCountNote: "HandNote 页面数",
            version: handnote.version,
            pages: handnote.pages.map((page, index) => ({
              page: index + 1,
              width: page.width,
              height: page.height,
              strokes: page.strokes.length,
              items: page.items.length,
              sourcePage: page.doc?.n ?? null,
              sourceId: page.doc?.src ?? null,
              sourcePath: page.doc?.src ? sourceById.get(page.doc.src)?.path ?? null : null,
            })),
            sources: handnote.sources,
            hint: "当前页的手写内容请用 render_page 或 get_active_view 获取图片。",
          });
        }
        if (isTextExtension(file.extension)) {
          const raw = await host.app.vault.cachedRead(file);
          const counts = countWords(raw);
          const lines = raw.split(/\r?\n/);
          const start = Math.max(1, args.startLine ?? 1);
          const end = Math.min(lines.length, Math.max(start, args.endLine ?? start + 399));
          const selected = lines.slice(start - 1, end).join("\n");
          return textResult({
            ...base,
            pageCount: null,
            pageCountNote: "Markdown/文本没有固定页数；这里返回字数与行数。",
            wordCount: counts.words,
            charCount: counts.chars,
            totalLines: counts.lines,
            startLine: start,
            endLine: end,
            truncated: end < lines.length,
            content: args.includeText === false ? undefined : selected,
          });
        }
        return textResult({
          ...base,
          pageCount: null,
          note: "This is a binary or image file. Use render_page if it is an image; PDF page counts require a .pdf file.",
        });
      }),
  );

  // Older conversations can still request the previous template after a refresh.
  for (const uri of [PAGE_URI, "ui://obsidian/page-v2.html", "ui://obsidian/page-v1.html"]) server.registerResource(
    uri === PAGE_URI ? "Handwritten page" : "Handwritten page (legacy) " + uri, uri, { mimeType: PAGE_MIME }, async () => ({
    contents: [{ uri, mimeType: PAGE_MIME, text: PAGE_HTML,
      _meta: { ui: { prefersBorder: true, csp: { connectDomains: [], resourceDomains: [] } },
        "openai/widgetDescription": "Read-only handwriting preview with zoom and optional image attachment." } }],
  }));

  const pageInput = {
    path: z.string().describe("Complete vault path. Use ./file.pdf for a root file when names collide."),
    inkRegion: z.object({x0:z.number().min(0).max(1),y0:z.number().min(0).max(1),
      x1:z.number().min(0).max(1),y1:z.number().min(0).max(1)}).optional()
      .describe("Optional normalized PDF box, origin top left. Count intersecting stroke center lines and dots. The image remains full-page."),
    page: z.number().int().min(1).optional().describe("1-based page number, default 1."),
    width: z.number().int().min(240).max(2000).optional().describe("Output width, default 1200."),
    format: z.enum(["jpeg", "png"]).optional(),
    quality: z.number().min(0.4).max(0.95).optional(),
  };
  for (const mode of ["render_page", "render_page_image", "render_page_card"] as const) {
    const card = mode === "render_page_card";
    const pure = mode === "render_page_image";
    server.registerTool(mode, {
      title: card ? "Show handwriting card" : pure ? "Read handwriting as an image only" : "Render page as image",
      description: card ? "Show the page in ChatGPT with a zoomable card. Use if direct image tools did not expose the pixels."
        : pure ? "Read the same handwritten page as one image block only. Retry here when render_page exposes only text."
        : "View handwriting on a PDF or HandNote page. If the actual image is unavailable, call render_page_image then render_page_card with the same path and page.",
      inputSchema: { ...pageInput, includeText: z.boolean().optional().describe("Extract PDF text in render_page only.") },
      annotations: READ_ONLY,
      ...(card ? { _meta: { ui: { resourceUri: PAGE_URI }, "openai/outputTemplate": PAGE_URI } } : {}),
    }, async (args) => errorResultOr(async () => {
      const file = resolveOrThrow(host, reviewPath(host,args.path));
      if (host.isSensitivePath(file.path)) throw new Error("Private path");
      const width = Math.min(args.width ?? 1200, host.settings.maxImageWidth);
      const format = args.format ?? "jpeg", quality = args.quality ?? 0.82;
      const result = await host.renderReviewedPage({path:file.path, page:args.page ?? 1, width, inkRegion:args.inkRegion,
        format, quality, includeText: mode === "render_page" && args.includeText === true });
      const image = { type: "image" as const, data: result.base64, mimeType: result.mimeType };
      const info = {path:file.path, page:result.page, pageCount:result.pageCount, width:result.width,
        height:result.height, strokeCount:result.strokeCount, aiMarkCount:result.aiMarkCount,
        ...result.inkInfo, source:result.source};
      if (pure) return {content:[image], _meta:{pageInfo:info}};
      if (card) return {
        content: [image, { type: "text", text: "Page " + result.page + " rendered. If you only see a multimodal reference, use the client’s image viewer to open the returned image before assessing handwriting. An image reference or card alone does not confirm visibility. If unavailable, the card supports copying the image into the composer." }],
        structuredContent: info, _meta: {
          // A large PNG must not be transmitted twice. The standard widget
          // reads content[] directly, older clients use the metadata copy.
          ...(image.data.length <= 1024 * 1024 ? {pageImage:image} : {}), pageInfo:info
        }
      };
      const meta = { ...info, handnotePath: result.handnotePath,
        imageUrl: host.imageUrl(file.path, result.page, width, format, quality), text: result.text,
        imageFallback: "If only metadata is visible, call render_page_image then render_page_card on this fixed bridge with this path and page." };
      return { content: [image, { type: "text", text: JSON.stringify(meta, null, 2) }] };
    }));
  }

  server.registerTool(
    "get_active_view",
    {
      title: "Get active page",
      description:
        "Return what the user is looking at right now. If a PDF is open, returns the current page number and a rendered image of that page with handwriting. Use this when the user says 'look at this page', '看我这页', or asks about the problem currently on screen.",
      inputSchema: {
        includeImage: z.boolean().optional().describe("Return the rendered page image, default true."),
        width: z.number().int().min(240).max(2000).optional().describe("Image width, default 1400."),
      },
      annotations: READ_ONLY,
    },
    async (args) =>
      errorResultOr(async () => {
        const width = Math.min(args.width ?? 1400, host.settings.maxImageWidth);
        const active = await host.getActiveView(args.includeImage !== false, width);
        if (!active.render) return textResult(active);
        const result = active.render;
        const meta = {
          ...active,
          render: {
            page: result.page,
            pageCount: result.pageCount,
            width: result.width,
            height: result.height,
            strokeCount: result.strokeCount,
            ...result.inkInfo,
            source: result.source,
            handnotePath: result.handnotePath,
            imageUrl: active.path
              ? host.imageUrl(active.path, result.page, width, "jpeg", 0.82)
              : undefined,
            text: result.text,
          },
        };
        return {
          content: [
            { type: "image", data: result.base64, mimeType: result.mimeType },
            { type: "text", text: JSON.stringify(meta, null, 2) },
          ],
        };
      }),
  );
}

async function errorResultOr(fn: () => Promise<ToolResult>): Promise<ToolResult> {
  try {
    return await fn();
  } catch (error) {
    return errorResult(error);
  }
}

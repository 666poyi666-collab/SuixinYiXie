import { z } from "zod";
import { ReviewQueue } from "./ink-review";
import { randomBytes } from "node:crypto";
import { appendFile, mkdir } from "node:fs/promises";
import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import {
  Notice,
  Plugin,
  PluginSettingTab,
  Setting,
  TFile,
  normalizePath,
  type App,
  type WorkspaceLeaf,
} from "obsidian";
import type { FileSystemAdapter } from "obsidian";
import { drawInk, findHandnotesForPdf, handnoteStrokesForPage, loadHandnote } from "./ink";
import { PdfService, canvasToBase64 } from "./pdf";
import { McpHttpServer, type BridgeHttpHost } from "./server";
import { registerReviewTools } from "./review-tools";
import { registerTools } from "./tools";
import { TunnelManager } from "./tunnel";
import {
  DEFAULT_SETTINGS,
  type ActiveViewResult,
  type BridgeSettings,
  type HandnoteData,
  type RenderOptions,
  type RenderResult,
  type ToolHost,
} from "./types";

const PUBLIC_INSTRUCTIONS = [
  "For 错题重做 use render_review_ink, not the book PDF. Only call switch_obsidian_view if the user asks to switch.",
  "Use this fixed Obsidian bridge for page images. If render_page returns only metadata or a URL to you, retry the same path and page with render_page_image, then render_page_card if necessary. Inspect the image block itself. Never infer handwritten answers from counts or printed text. Only append grading marks when the user explicitly requests them and you have seen the writing.",
  "Use complete vault paths for PDFs. For ink_ambiguous retry a listed path, using ./ for the root. A page count cannot confirm an answer. Inspect the requested area. Never grade missing or unconfirmed ink as an unanswered question. For ink_sync_pending retry later.",
  "Start with the standard search tool and then fetch a result id to read a document.",
  "Use get_active_view when the user says 'look at this page' or refers to what is on screen.",
  "Use render_page for PDF or HandNote pages containing handwriting; PDFs use their exact .pdf.ink.json. Request a .handnote by its own path.",
  "Use read_document for Markdown text and exact PDF page counts. Markdown has no fixed page count, so never invent one.",
].join(" ");

function isImageExtension(ext: string): boolean {
  return ["png", "jpg", "jpeg", "webp", "gif", "bmp"].includes(ext);
}

function imageMime(ext: string): string {
  if (ext === "jpg" || ext === "jpeg") return "image/jpeg";
  if (ext === "png") return "image/png";
  if (ext === "webp") return "image/webp";
  if (ext === "gif") return "image/gif";
  return "image/bmp";
}

function activePdfPage(view: unknown): number | null {
  const candidateViews: unknown[] = [
    (view as { viewer?: { child?: { pdfViewer?: { pdfViewer?: unknown } } } })?.viewer?.child?.pdfViewer
      ?.pdfViewer,
    (view as { viewer?: { pdfViewer?: unknown } })?.viewer?.pdfViewer,
    (view as { pdfViewer?: unknown })?.pdfViewer,
    view,
  ];
  for (const candidate of candidateViews) {
    const pageNumber = (candidate as { currentPageNumber?: unknown } | null)?.currentPageNumber;
    if (typeof pageNumber === "number" && Number.isFinite(pageNumber)) return pageNumber;
  }
  const container = (view as { containerEl?: HTMLElement } | null)?.containerEl;
  const pageEl = container?.querySelector?.(".pdfViewer .page[data-page-number]");
  const parsed = Number.parseInt(pageEl?.getAttribute("data-page-number") ?? "", 10);
  return Number.isFinite(parsed) && parsed > 0 ? parsed : null;
}

function activeHandnotePage(view: unknown): number | null {
  const candidates: unknown[] = [
    (view as { currentPage?: unknown } | null)?.currentPage,
    (view as { viewer?: { currentPage?: unknown } } | null)?.viewer?.currentPage,
    (view as { page?: unknown } | null)?.page,
    (view as { viewer?: { page?: unknown } } | null)?.viewer?.page,
  ];
  for (const candidate of candidates) {
    if (typeof candidate === "number" && Number.isFinite(candidate)) return candidate;
  }
  return null;
}

export default class ObsidianAiBridgePlugin extends Plugin implements ToolHost, BridgeHttpHost {
  settings: BridgeSettings = { ...DEFAULT_SETTINGS };
  private server!: McpHttpServer;
  private tunnel!: TunnelManager;
  private pdf!: PdfService;
  private statusBarEl: HTMLElement | null = null;
  private handnoteCache = new Map<string, { mtime: number; data: HandnoteData }>();

  get pluginDir(): string {
    return (this.app.vault.adapter as FileSystemAdapter).getFullPath(this.relativePluginDir);
  }

  get relativePluginDir(): string {
    return normalizePath(`${this.app.vault.configDir}/plugins/${this.manifest.id}`);
  }

  async onload(): Promise<void> {
    await this.loadSettings();
    if (!this.settings.token) {
      this.settings.token = randomBytes(24).toString("hex");
      await this.saveSettings();
    }

    this.pdf = new PdfService(
      this.app,
      () => this.server.cmapUrl,
      () => this.server.standardFontUrl,
      () => this.server.wasmUrl,
      () => this.pluginDir,
      (line) => this.pdfLog(line),
    );
    this.server = new McpHttpServer(this, this.settings.token, this.pluginDir);
    this.tunnel = new TunnelManager(this.pluginDir, () => this.refreshStatus());

    if (this.settings.autoStart) {
      try {
        const port = await this.server.start(this.settings.port);
        if (port !== this.settings.port) {
          this.settings.port = port;
          await this.saveSettings();
        }
      } catch (error) {
        new Notice(`AI Bridge 启动失败: ${error instanceof Error ? error.message : String(error)}`, 10000);
      }
    }

    if (this.settings.tunnelEnabled) {
      void this.startTunnel(false);
    }

    this.statusBarEl = this.addStatusBarItem();
    this.statusBarEl.addClass("ai-bridge-status");
    this.statusBarEl.setAttribute("aria-label", "AI Bridge (MCP)");
    this.statusBarEl.onClickEvent(() => this.openSettings());
    this.refreshStatus();

    this.addRibbonIcon("radio-tower", "AI Bridge (MCP)", () => this.openSettings());
    this.addCommand({
      id: "copy-connection-url",
      name: "复制 MCP 连接地址",
      callback: () => void this.copyConnectionUrl(),
    });
    this.addCommand({
      id: "restart-server",
      name: "重启 MCP 服务",
      callback: () => void this.restartServer(),
    });
    this.addCommand({
      id: "open-settings",
      name: "打开 AI Bridge 设置",
      callback: () => this.openSettings(),
    });
    this.addSettingTab(new BridgeSettingTab(this.app, this));

    this.app.workspace.onLayoutReady(() => {
      window.setTimeout(() => {
        const active = this.app.workspace.getActiveFile();
        if (active?.extension === "pdf") {
          void this.pdf.getPageCount(active).catch(() => undefined);
        }
      }, 2500);
    });
  }

  onunload(): void {
    this.tunnel?.stop();
    void this.server?.stop();
    void this.pdf?.dispose();
  }

  async loadSettings(): Promise<void> {
    const loaded = (await this.loadData()) as Partial<BridgeSettings> | null;
    this.settings = { ...DEFAULT_SETTINGS, ...(loaded ?? {}) };
  }

  async saveSettings(): Promise<void> {
    await this.saveData(this.settings);
    this.refreshStatus();
  }

  createMcpServer(): McpServer {
    const server = new McpServer(
      { name: "obsidian-ai-bridge", version: this.manifest.version },
      { instructions: PUBLIC_INSTRUCTIONS },
    );
    registerTools(server, this);
    registerReviewTools(server, this);
    const plugins = (this.app as App & { plugins: { getPlugin(id: string): {
      registerAiReview?(server: McpServer, schema: typeof z, bridge: ToolHost): void;
    } | null } }).plugins;
    plugins.getPlugin("pdf-ink")?.registerAiReview?.(server, z, this);
    return server;
  }

  resolveFile(path: string): TFile | null {
    const clean = normalizePath(path.replace(/\\/g, "/"));
    if (!clean) return null;
    const file = this.app.vault.getAbstractFileByPath(clean);
    return file instanceof TFile ? file : null;
  }

  isSensitivePath(path: string): boolean {
    const clean = path.replace(/\\/g, "/").replace(/^\/+/, "");
    return /(^|\/)(\.obsidian|\.trash|\.stversions|\.git)(\/|$)/i.test(clean);
  }

  publicBaseUrl(): string {
    const fixed = this.settings.publicUrl?.trim();
    if (fixed) return fixed.replace(/\/+$/, "");
    const tunnel = this.tunnel?.state();
    if (tunnel?.url) return tunnel.url.replace(/\/+$/, "");
    return `http://127.0.0.1:${this.server?.port || this.settings.port}`;
  }

  getConnectionUrl(): string {
    return `${this.publicBaseUrl()}/mcp/${this.settings.token}`;
  }

  imageUrl(path: string, page: number, width: number, format: string, quality: number): string {
    const query = new URLSearchParams({
      path,
      page: String(page),
      width: String(Math.round(width)),
      format,
      quality: String(quality),
    });
    return `${this.publicBaseUrl()}/image/${this.settings.token}?${query.toString()}`;
  }

  async pdfPageCount(path: string): Promise<number> {
    const file = this.resolveFile(path);
    if (!file) throw new Error(`File not found: ${path}`);
    return this.pdf.getPageCount(file);
  }

  async readPdfText(
    path: string,
    pages: number[],
    maxChars: number,
  ): Promise<{ pages: Array<{ page: number; text: string }>; truncated: boolean; nextPage: number | null }> {
    const file = this.resolveFile(path);
    if (!file) throw new Error(`File not found: ${path}`);
    return this.pdf.getText(file, pages, maxChars);
  }

  private pdfLog(line: string): void {
    const dir = `${this.pluginDir}/_diag`;
    void mkdir(dir, { recursive: true })
      .then(() => appendFile(`${dir}/pdf.log`, `${new Date().toISOString()} ${line}\n`))
      .catch(() => undefined);
  }

  async readHandnote(path: string): Promise<HandnoteData> {
    const file = this.resolveFile(path);
    if (!file) throw new Error(`File not found: ${path}`);
    const cached = this.handnoteCache.get(file.path);
    if (cached && cached.mtime === file.stat.mtime) return cached.data;
    const data = await loadHandnote(this.app.vault, file);
    this.handnoteCache.set(file.path, { mtime: file.stat.mtime, data });
    return data;
  }

  private readonly reviewQueue = new ReviewQueue();

  // PDF Ink wraps renderPage in older versions, so MCP, HTTP and active view
  // enter here directly. The non-PDF path remains compatible with HandNote.
  async renderReviewedPage(options: RenderOptions): Promise<RenderResult> {
    const file = this.resolveFile(options.path);
    if (!file || this.isSensitivePath(file.path)) throw new Error("[ink_path] 文档不可用。");
    if (file.extension.toLowerCase() !== "pdf") return this.renderPage(options);
    return this.reviewQueue.render(this,file,{
      ...options,path:file.path,page:options.page ?? 1,
      width:Math.max(240,Math.min(this.settings.maxImageWidth,Math.trunc(options.width ?? 1200))),
      format:options.format ?? "jpeg",quality:Math.max(0.4,Math.min(0.95,options.quality ?? 0.82)),
    });
  }

  async renderPage(options: RenderOptions): Promise<RenderResult> {
    const file = this.resolveFile(options.path);
    if (!file) throw new Error(`File not found: ${options.path}`);
    const page = Math.max(1, Math.trunc(options.page ?? 1));
    const width = Math.max(240, Math.min(this.settings.maxImageWidth, Math.trunc(options.width ?? 1200)));
    const format = options.format ?? "jpeg";
    const quality = Math.max(0.4, Math.min(0.95, options.quality ?? 0.82));

    if (file.extension.toLowerCase() === "pdf") return this.renderReviewedPage(options);

    if (file.extension === "handnote") {
      return this.renderHandnotePage(file, page, width, format, quality, options.includeText === true);
    }

    if (isImageExtension(file.extension)) {
      const bytes = new Uint8Array(await this.app.vault.readBinary(file));
      let imageWidth = 0;
      let imageHeight = 0;
      try {
        const bitmap = await createImageBitmap(new Blob([bytes], { type: imageMime(file.extension) }));
        imageWidth = bitmap.width;
        imageHeight = bitmap.height;
        bitmap.close();
      } catch {
        // Dimensions are optional; the image bytes are still returned.
      }
      return {
        base64: Buffer.from(bytes).toString("base64"),
        mimeType: imageMime(file.extension),
        width: imageWidth,
        height: imageHeight,
        page: 1,
        pageCount: 1,
        strokeCount: 0,
        source: "image",
      };
    }

    throw new Error(`render_page only supports PDF, .handnote, and image files. Got .${file.extension}`);
  }

  private async renderHandnotePage(
    file: TFile,
    page: number,
    width: number,
    format: "jpeg" | "png",
    quality: number,
    includeText: boolean,
  ): Promise<RenderResult> {
    const handnote = await this.readHandnote(file.path);
    if (handnote.pages.length === 0) throw new Error(`HandNote has no pages: ${file.path}`);
    const index = Math.max(0, Math.min(handnote.pages.length - 1, page - 1));
    const hp = handnote.pages[index];
    const docRef = hp.doc?.src;
    const source =
      handnote.sources.find((entry) => entry.id === docRef) ??
      handnote.sources.find((entry) => entry.path === docRef) ??
      handnote.sources.find((entry) => entry.kind === "pdf" && entry.path);
    const sourcePath = source?.path;
    const sourcePage = hp.doc?.n ?? index + 1;
    let canvas: HTMLCanvasElement;
    if (sourcePath) {
      const sourceFile = this.resolveFile(sourcePath);
      if (sourceFile && sourceFile.extension === "pdf") {
        const base = await this.pdf.renderPdfCanvas(sourceFile, sourcePage, width);
        canvas = base.canvas;
      } else {
        canvas = this.blankHandnoteCanvas(width, hp);
      }
    } else {
      canvas = this.blankHandnoteCanvas(width, hp);
    }
    const strokes = handnoteStrokesForPage(hp);
    const ctx = canvas.getContext("2d");
    if (ctx) drawInk(ctx, strokes, canvas.width, canvas.height);
    const { base64, mimeType } = canvasToBase64(canvas, format, quality);
    return {
      base64,
      mimeType,
      width: canvas.width,
      height: canvas.height,
      page: index + 1,
      pageCount: handnote.pages.length,
      strokeCount: strokes.length,
      handnotePath: handnote.path,
      source: "handnote",
      text: includeText ? undefined : undefined,
    };
  }

  private blankHandnoteCanvas(width: number, hp: HandnoteData["pages"][number]): HTMLCanvasElement {
    const ratio = hp.width > 0 ? hp.height / hp.width : 1.414;
    const canvas = document.createElement("canvas");
    canvas.width = Math.max(1, Math.round(width));
    canvas.height = Math.max(1, Math.round(width * ratio));
    const ctx = canvas.getContext("2d");
    if (ctx) {
      ctx.fillStyle = "#ffffff";
      ctx.fillRect(0, 0, canvas.width, canvas.height);
    }
    return canvas;
  }

  async getActiveView(includeImage: boolean, width = 1400): Promise<ActiveViewResult> {
    if (this.app.workspace.activeLeaf?.view.getViewType() === "ybt-mistakes") return {active:true,type:"ybt-mistakes",note:"Use render_review_ink for current handwriting."};
    const file = this.app.workspace.getActiveFile();
    if (!file) return { active: false, note: "No active file." };
    const leaf: WorkspaceLeaf | null = this.app.workspace.activeLeaf;
    const view = leaf?.view;
    const viewType = typeof (view as { getViewType?: () => string } | null)?.getViewType === "function"
      ? (view as { getViewType: () => string }).getViewType()
      : "unknown";

    if (file.extension === "pdf") {
      const page = activePdfPage(view) ?? 1;
      const render = includeImage ? await this.renderReviewedPage({
        path:file.path, page, width, format:"jpeg", quality:0.82, includeText:true,
      }) : undefined;
      const pageCount = render?.pageCount ?? await this.pdf.getPageCount(file).catch(() => null);
      return {
        active: true,
        type: viewType,
        path: file.path,
        page,
        pageCount,
        render,
      };
    }

    if (file.extension === "handnote") {
      const handnote = await this.readHandnote(file.path);
      const page = activeHandnotePage(view) ?? 1;
      let render: RenderResult | undefined;
      if (includeImage) {
        try {
          render = await this.renderPage({ path: file.path, page, width, format: "jpeg", quality: 0.82 });
        } catch {
          render = undefined;
        }
      }
      return {
        active: true,
        type: viewType,
        path: file.path,
        page: Math.min(page, Math.max(1, handnote.pages.length)),
        pageCount: handnote.pages.length,
        render,
      };
    }

    if (["md", "markdown"].includes(file.extension)) {
      const content = await this.app.vault.cachedRead(file);
      const lines = content.split(/\r?\n/);
      let cursorLine: number | undefined;
      const editor = (view as { editor?: { getCursor?: () => { line: number } } } | null)?.editor;
      const cursor = editor?.getCursor?.();
      if (cursor) cursorLine = cursor.line + 1;
      const center = Math.max(1, cursorLine ?? 1);
      const start = Math.max(0, center - 11);
      const end = Math.min(lines.length, center + 10);
      return {
        active: true,
        type: viewType,
        path: file.path,
        page: null,
        pageCount: null,
        cursorLine,
        excerpt: lines.slice(start, end).join("\n"),
        note: "Markdown has no fixed page count; this is the text around the cursor.",
      };
    }

    return {
      active: true,
      type: viewType,
      path: file.path,
      page: null,
      pageCount: null,
      note: "Active file is not a PDF, HandNote, or Markdown document.",
    };
  }

  async restartServer(): Promise<void> {
    const tunnelWasRunning = Boolean(this.tunnel.state().url);
    if (tunnelWasRunning) this.tunnel.stop();
    await this.server.stop();
    const port = await this.server.start(this.settings.port);
    if (port !== this.settings.port) {
      this.settings.port = port;
      await this.saveSettings();
    }
    if (tunnelWasRunning) await this.startTunnel(false);
    new Notice(`AI Bridge 已在 127.0.0.1:${port} 重启`);
    this.refreshStatus();
  }

  async rotateToken(): Promise<void> {
    const tunnelWasRunning = Boolean(this.tunnel.state().url);
    if (tunnelWasRunning) this.tunnel.stop();
    await this.server.stop();
    this.settings.token = randomBytes(24).toString("hex");
    this.server = new McpHttpServer(this, this.settings.token, this.pluginDir);
    await this.saveSettings();
    const port = await this.server.start(this.settings.port);
    if (port !== this.settings.port) {
      this.settings.port = port;
      await this.saveSettings();
    }
    if (tunnelWasRunning) await this.startTunnel(false);
    this.refreshStatus();
  }

  async startTunnel(notify = true): Promise<void> {
    try {
      if (!this.server.port) {
        const port = await this.server.start(this.settings.port);
        if (port !== this.settings.port) {
          this.settings.port = port;
          await this.saveSettings();
        }
      }
      new Notice("正在建立 tunnelmole 隧道（首次会下载依赖）…", 6000);
      const url = await this.tunnel.start(this.server.port);
      this.settings.tunnelEnabled = true;
      this.settings.lastTunnelUrl = url;
      await this.saveSettings();
      if (notify) new Notice(`公网地址已就绪：${url}`, 10000);
      this.refreshStatus();
    } catch (error) {
      this.settings.tunnelEnabled = false;
      await this.saveSettings();
      new Notice(`隧道启动失败: ${error instanceof Error ? error.message : String(error)}`, 12000);
      this.refreshStatus();
    }
  }

  stopTunnel(): void {
    this.tunnel.stop();
    this.settings.tunnelEnabled = false;
    this.settings.lastTunnelUrl = undefined;
    void this.saveSettings();
    this.refreshStatus();
  }

  async copyConnectionUrl(): Promise<void> {
    await navigator.clipboard.writeText(this.getConnectionUrl());
    new Notice("MCP 连接地址已复制");
  }

  refreshStatus(): void {
    if (!this.statusBarEl) return;
    const tunnel = this.tunnel?.state();
    const running = Boolean(this.server?.port);
    const fixed = this.settings.publicUrl?.trim();
    const label = fixed
      ? `AI Bridge · 固定域名`
      : tunnel?.url
        ? `AI Bridge · 临时公网`
        : running
          ? `AI Bridge · :${this.server.port}`
          : "AI Bridge · 停止";
    this.statusBarEl.setText(label);
    this.statusBarEl.toggleClass("is-error", Boolean(tunnel && tunnel.status === "error"));
  }

  openSettings(): void {
    const setting = (this.app as unknown as {
      setting?: { open: () => void; openTabById: (id: string) => void };
    }).setting;
    setting?.open();
    setting?.openTabById(this.manifest.id);
  }

  async findNotebooks(path: string): Promise<HandnoteData[]> {
    return findHandnotesForPdf(this.app, path);
  }
}

class BridgeSettingTab extends PluginSettingTab {
  constructor(
    app: App,
    private plugin: ObsidianAiBridgePlugin,
  ) {
    super(app, plugin);
  }

  display(): void {
    const { containerEl } = this;
    containerEl.empty();
    containerEl.createEl("h2", { text: "AI Bridge (MCP)" });
    containerEl.createEl("p", {
      text: "只读桥接：ChatGPT 网页版或其他 AI 通过 MCP 读取这个 Obsidian 库的文字，并把 PDF / 手写页渲染成图片。写操作没有暴露。",
    });
    const steps = containerEl.createEl("ol", { cls: "ai-bridge-steps" });
    steps.createEl("li", { text: "保持下面的本地服务和隧道处于运行状态。" });
    steps.createEl("li", { text: "复制 MCP 连接地址。" });
    steps.createEl("li", { text: "ChatGPT 网页版：设置 → 连接器 → 新建自定义连接器，粘贴地址；认证方式选“无”。" });
    steps.createEl("li", { text: "对话里让它调用 get_active_view（看当前页）或 render_page（看指定页）。" });

    const status = this.plugin["tunnel"]?.state();
    const running = Boolean(this.plugin["server"]?.port);

    new Setting(containerEl)
      .setName("本地服务")
      .setDesc(running ? `运行中 · 127.0.0.1:${this.plugin["server"].port}` : "未运行")
      .addButton((button) =>
        button.setButtonText("重启").onClick(async () => {
          await this.plugin.restartServer();
          this.display();
        }),
      );

    const url = this.plugin.getConnectionUrl();
    const fixedPublicUrl = this.plugin.settings.publicUrl?.trim();
    const urlBox = containerEl.createEl("div", { cls: "ai-bridge-url" });
    urlBox.createEl("code", { text: url });
    new Setting(containerEl)
      .setName("MCP 连接地址")
      .setDesc(
        fixedPublicUrl
          ? "这是固定公网地址，可直接填入 ChatGPT 的自定义连接器；认证方式选“无”。"
          : status?.url
            ? "这是临时公网地址，可直接填入 ChatGPT 的自定义连接器；认证方式选“无”。"
            : "当前是 localhost 地址，ChatGPT 网页访问不到；请设置固定公网域名或启动临时隧道。",
      )
      .addButton((button) =>
        button.setButtonText("复制地址").onClick(async () => {
          await navigator.clipboard.writeText(url);
          new Notice("连接地址已复制");
        }),
      )
      .addButton((button) =>
        button.setButtonText("复制 Token").onClick(async () => {
          await navigator.clipboard.writeText(this.plugin.settings.token);
          new Notice("Token 已复制");
        }),
      );

    new Setting(containerEl)
      .setName("固定公网域名")
      .setDesc("由独立的 cloudflared 命名隧道提供，例如 https://obsidian-mcp.example.com。留空则使用下面的临时隧道。")
      .addText((text) =>
        text
          .setPlaceholder("https://obsidian-mcp.example.com")
          .setValue(fixedPublicUrl ?? "")
          .onChange(async (value) => {
            const trimmed = value.trim();
            this.plugin.settings.publicUrl = trimmed || undefined;
            await this.plugin.saveSettings();
            this.plugin.refreshStatus();
          }),
      );

    new Setting(containerEl)
      .setName("端口")
      .setDesc("只监听 127.0.0.1。端口被占用时会自动向后寻找可用端口。")
      .addText((text) => {
        text.inputEl.type = "number";
        text.setValue(String(this.plugin.settings.port)).onChange(async (value) => {
          const port = Number.parseInt(value, 10);
          if (!Number.isFinite(port) || port < 1024 || port > 65535) return;
          this.plugin.settings.port = port;
          await this.plugin.saveSettings();
        });
      });

    new Setting(containerEl)
      .setName("Obsidian 启动时自动开服务")
      .setDesc("自动恢复本地 MCP 服务；如果上次隧道是开启状态，也会一并恢复，地址可能变化。")
      .addToggle((toggle) =>
        toggle.setValue(this.plugin.settings.autoStart).onChange(async (value) => {
          this.plugin.settings.autoStart = value;
          await this.plugin.saveSettings();
        }),
      );

    new Setting(containerEl)
      .setName("图片最大宽度")
      .setDesc("MCP 返回的 PDF/手写页图片宽度上限。")
      .addSlider((slider) =>
        slider
          .setLimits(600, 2000, 100)
          .setValue(this.plugin.settings.maxImageWidth)
          .setDynamicTooltip()
          .onChange(async (value) => {
            this.plugin.settings.maxImageWidth = value;
            await this.plugin.saveSettings();
          }),
      );

    containerEl.createEl("h3", { text: "公网访问（ChatGPT 网页版必需）" });
    containerEl.createEl("p", {
      text: "ChatGPT 网页版无法访问 127.0.0.1。推荐用上面的固定公网域名：本机运行 cloudflared 命名隧道，把固定域名转发到 127.0.0.1，地址不会随重启变化。下面的临时隧道只是备用方案，使用 tunnelmole，每次重启 URL 可能变化。",
    });

    new Setting(containerEl)
      .setName("隧道")
      .setDesc(
        status?.url
          ? `运行中：${status.url}`
          : status?.status === "starting"
            ? "正在启动…"
            : "停止状态。启动后把上面的公网 MCP 地址填入 ChatGPT。",
      )
      .addButton((button) =>
        button
          .setButtonText(status?.url ? "停止" : "启动")
          .setCta()
          .onClick(async () => {
            if (status?.url) {
              this.plugin.stopTunnel();
              this.display();
            } else {
              await this.plugin.startTunnel(true);
              this.display();
            }
          }),
      );

    if (status?.logTail) {
      containerEl.createEl("pre", { cls: "ai-bridge-log", text: status.logTail });
    }

    containerEl.createEl("h3", { text: "安全" });
    containerEl.createEl("p", {
      text: "每个请求都要带 token；.obsidian、.trash、.stversions、.git 路径不会通过 MCP 暴露。隧道是临时公网入口，不用时请停止。",
    });

    new Setting(containerEl)
      .setName("轮换 Token")
      .setDesc("会立即让旧连接地址失效，然后重启服务。")
      .addButton((button) =>
        button.setButtonText("轮换").onClick(async () => {
          try {
            await this.plugin.rotateToken();
            new Notice("Token 已更换，请重新复制连接地址");
          } catch (error) {
            new Notice(`Token 更换失败: ${error instanceof Error ? error.message : String(error)}`, 12000);
          }
          this.display();
        }),
      );
  }
}

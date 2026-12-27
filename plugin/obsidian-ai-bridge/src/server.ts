import * as fs from "node:fs/promises";
import * as http from "node:http";
import type { IncomingMessage, ServerResponse } from "node:http";
import * as path from "node:path";
import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { SSEServerTransport } from "@modelcontextprotocol/sdk/server/sse.js";
import { StreamableHTTPServerTransport } from "@modelcontextprotocol/sdk/server/streamableHttp.js";
import type { TFile } from "obsidian";
import type { BridgeSettings, RenderOptions, RenderResult } from "./types";

export interface BridgeHttpHost {
  readonly app: { vault: { getAbstractFileByPath(path: string): unknown } };
  readonly settings: BridgeSettings;
  createMcpServer(): McpServer;
  resolveFile(path: string): TFile | null;
  isSensitivePath(path: string): boolean;
  renderReviewedPage(options: RenderOptions): Promise<RenderResult>;
}

const MAX_BODY_BYTES = 512 * 1024;

function cors(res: ServerResponse): void {
  res.setHeader("Access-Control-Allow-Origin", "*");
  res.setHeader("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS");
  res.setHeader(
    "Access-Control-Allow-Headers",
    "Content-Type, Authorization, Mcp-Session-Id, MCP-Protocol-Version, X-MCP-Token",
  );
  res.setHeader("Access-Control-Expose-Headers", "Mcp-Session-Id, MCP-Protocol-Version, X-Obsidian-Page-Count, X-Obsidian-Page, X-Obsidian-Strokes, X-Obsidian-Ink-Hash, X-Obsidian-Ink-Status");
}

function sendJson(res: ServerResponse, status: number, value: unknown): void {
  const body = Buffer.from(JSON.stringify(value));
  res.statusCode = status;
  res.setHeader("Content-Type", "application/json; charset=utf-8");
  res.setHeader("Content-Length", body.length);
  res.end(body);
}

async function readBody(req: IncomingMessage): Promise<unknown> {
  return new Promise((resolve, reject) => {
    const chunks: Buffer[] = [];
    let total = 0;
    req.on("data", (chunk: Buffer) => {
      total += chunk.length;
      if (total > MAX_BODY_BYTES) {
        reject(new Error("Request body is too large"));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on("end", () => {
      if (chunks.length === 0) {
        resolve(undefined);
        return;
      }
      try {
        resolve(JSON.parse(Buffer.concat(chunks).toString("utf8")));
      } catch {
        reject(new Error("Invalid JSON body"));
      }
    });
    req.on("error", reject);
  });
}

const ASSET_TYPES: Record<string, string> = {
  ".bcmap": "application/octet-stream",
  ".bin": "application/octet-stream",
  ".pfb": "application/octet-stream",
  ".ttf": "font/ttf",
  ".otf": "font/otf",
  ".wasm": "application/wasm",
  ".js": "text/javascript; charset=utf-8",
};

export class McpHttpServer {
  private httpServer: http.Server | null = null;
  private actualPort = 0;
  private sseTransports = new Map<string, SSEServerTransport>();
  private activeTransports = new Set<StreamableHTTPServerTransport>();

  constructor(
    private host: BridgeHttpHost,
    private token: string,
    private pluginDir: string,
  ) {}

  get port(): number {
    return this.actualPort;
  }

  get baseUrl(): string {
    return `http://127.0.0.1:${this.actualPort}`;
  }

  get cmapUrl(): string {
    return `${this.baseUrl}/assets/${this.token}/cmaps/`;
  }

  get standardFontUrl(): string {
    return `${this.baseUrl}/assets/${this.token}/standard_fonts/`;
  }

  get wasmUrl(): string {
    return `${this.baseUrl}/assets/${this.token}/wasm/`;
  }

  async start(preferredPort: number): Promise<number> {
    if (this.httpServer) return this.actualPort;
    const server = http.createServer((req, res) => {
      void this.handle(req, res).catch((error: unknown) => {
        if (!res.headersSent) {
          sendJson(res, 500, { error: error instanceof Error ? error.message : String(error) });
        } else {
          res.destroy();
        }
      });
    });
    this.httpServer = server;

    let lastError: unknown = null;
    for (let offset = 0; offset < 12; offset++) {
      const port = preferredPort + offset;
      try {
        await new Promise<void>((resolve, reject) => {
          const onError = (error: unknown): void => {
            server.off("listening", onListening);
            reject(error);
          };
          const onListening = (): void => {
            server.off("error", onError);
            resolve();
          };
          server.once("error", onError);
          server.once("listening", onListening);
          server.listen(port, "127.0.0.1");
        });
        this.actualPort = port;
        return port;
      } catch (error) {
        lastError = error;
      }
    }
    this.httpServer = null;
    throw new Error(`Could not start the MCP server: ${lastError instanceof Error ? lastError.message : String(lastError)}`);
  }

  async stop(): Promise<void> {
    for (const transport of this.sseTransports.values()) {
      await transport.close().catch(() => undefined);
    }
    this.sseTransports.clear();
    for (const transport of this.activeTransports) {
      await transport.close().catch(() => undefined);
    }
    this.activeTransports.clear();
    const server = this.httpServer;
    this.httpServer = null;
    if (server) {
      await new Promise<void>((resolve) => server.close(() => resolve()));
    }
  }

  private tokenFromPath(parts: string[]): string | null {
    return parts.length >= 2 ? parts[1] : null;
  }

  private isAuthorized(req: IncomingMessage, url: URL, parts: string[]): boolean {
    const header = req.headers.authorization;
    if (typeof header === "string" && header.startsWith("Bearer ")) {
      if (header.slice(7).trim() === this.token) return true;
    }
    const custom = req.headers["x-mcp-token"];
    if (typeof custom === "string" && custom === this.token) return true;
    if (url.searchParams.get("token") === this.token) return true;
    return this.tokenFromPath(parts) === this.token;
  }

  private async handle(req: IncomingMessage, res: ServerResponse): Promise<void> {
    cors(res);
    const url = new URL(req.url ?? "/", `http://${req.headers.host ?? "127.0.0.1"}`);
    const parts = url.pathname.split("/").filter(Boolean);

    if (req.method === "OPTIONS") {
      res.statusCode = 204;
      res.end();
      return;
    }

    if (url.pathname === "/health") {
      sendJson(res, 200, { ok: true, name: "obsidian-ai-bridge", auth: false });
      return;
    }

    const isMcpPath = parts[0] === "mcp";
    const isSsePath = parts[0] === "sse";
    const isImagePath = parts[0] === "image";
    const isAssetPath = parts[0] === "assets";

    if (!isMcpPath && !isSsePath && !isImagePath && !isAssetPath) {
      sendJson(res, 404, { error: "Not found" });
      return;
    }

    if (!this.isAuthorized(req, url, parts)) {
      sendJson(res, 401, { error: "Unauthorized. Use the token shown in Obsidian settings." });
      return;
    }

    if (isAssetPath) {
      await this.serveAsset(url, parts, res);
      return;
    }

    if (isImagePath) {
      await this.serveImage(url, res);
      return;
    }

    if (isSsePath) {
      await this.handleSse(req, res, url, parts);
      return;
    }

    await this.handleMcp(req, res);
  }

  private async serveAsset(url: URL, parts: string[], res: ServerResponse): Promise<void> {
    const group = parts[2];
    const fileName = parts.slice(3).join("/");
    if (!group || !fileName || !["cmaps", "standard_fonts", "wasm"].includes(group)) {
      sendJson(res, 404, { error: "Asset not found" });
      return;
    }
    const safeName = path.basename(fileName);
    const filePath = path.join(this.pluginDir, "assets", group, safeName);
    try {
      const data = await fs.readFile(filePath);
      const ext = path.extname(safeName).toLowerCase();
      res.statusCode = 200;
      res.setHeader("Content-Type", ASSET_TYPES[ext] ?? "application/octet-stream");
      res.setHeader("Content-Length", data.length);
      res.setHeader("Cache-Control", "public, max-age=86400");
      res.end(data);
    } catch {
      sendJson(res, 404, { error: "Asset not found" });
    }
  }

  private async serveImage(url: URL, res: ServerResponse): Promise<void> {
    const filePath = url.searchParams.get("path");
    if (!filePath) {
      sendJson(res, 400, { error: "Missing path" });
      return;
    }
    if (this.host.isSensitivePath(filePath)) {
      sendJson(res, 403, { error: "This path is not exposed" });
      return;
    }
    const file = this.host.resolveFile(filePath);
    if (!file) {
      sendJson(res, 404, { error: `File not found: ${filePath}` });
      return;
    }
    const page = Math.max(1, Number.parseInt(url.searchParams.get("page") ?? "1", 10) || 1);
    const width = Math.max(
      240,
      Math.min(
        this.host.settings.maxImageWidth,
        Number.parseInt(url.searchParams.get("width") ?? "1200", 10) || 1200,
      ),
    );
    const format = url.searchParams.get("format") === "png" ? "png" : "jpeg";
    const quality = Math.max(0.4, Math.min(0.95, Number.parseFloat(url.searchParams.get("quality") ?? "0.82") || 0.82));
    const result = await this.host.renderReviewedPage({ path: file.path, page, width, format, quality });
    const data = Buffer.from(result.base64, "base64");
    res.statusCode = 200;
    res.setHeader("Content-Type", result.mimeType);
    res.setHeader("Content-Length", data.length);
    res.setHeader("Cache-Control", "no-store");
    res.setHeader("X-Obsidian-Page", String(result.page));
    res.setHeader("X-Obsidian-Page-Count", String(result.pageCount));
    res.setHeader("X-Obsidian-Strokes", String(result.strokeCount));
    if (result.inkInfo) {
      res.setHeader("X-Obsidian-Ink-Hash", String(result.inkInfo.pageInkHash));
      res.setHeader("X-Obsidian-Ink-Status", String(result.inkInfo.inkLoadStatus));
    }
    if (result.handnotePath) res.setHeader("X-Obsidian-Handnote", encodeURIComponent(result.handnotePath));
    res.end(data);
  }

  private async handleMcp(req: IncomingMessage, res: ServerResponse): Promise<void> {
    if (req.method === "DELETE") {
      sendJson(res, 405, { error: "Stateless server: DELETE is not needed" });
      return;
    }
    let body: unknown;
    if (req.method === "POST") {
      try {
        body = await readBody(req);
      } catch (error) {
        sendJson(res, 400, { error: error instanceof Error ? error.message : String(error) });
        return;
      }
    }

    const messages = Array.isArray(body) ? body : [body];
    const onlyNotifications =
      req.method === "POST" &&
      messages.length > 0 &&
      messages.every(
        (message) =>
          message !== null &&
          typeof message === "object" &&
          !Array.isArray(message) &&
          typeof (message as Record<string, unknown>).method === "string" &&
          !("id" in (message as Record<string, unknown>)),
      );
    if (onlyNotifications) {
      // Some tunnels mishandle an empty 202 and return 502. An explicit zero-length
      // response keeps notifications cheap and reliable for Streamable HTTP clients.
      res.statusCode = 202;
      res.setHeader("Content-Length", "0");
      res.setHeader("Connection", "close");
      res.end();
      return;
    }

    const server = this.host.createMcpServer();
    const transport = new StreamableHTTPServerTransport({
      sessionIdGenerator: undefined,
      enableJsonResponse: true,
    });
    this.activeTransports.add(transport);
    res.on("close", () => {
      this.activeTransports.delete(transport);
      void transport.close().catch(() => undefined);
      void server.close().catch(() => undefined);
    });
    try {
      await server.connect(transport);
      await transport.handleRequest(req, res, body);
    } catch (error) {
      this.activeTransports.delete(transport);
      if (!res.headersSent) {
        sendJson(res, 500, { error: error instanceof Error ? error.message : String(error) });
      }
    }
  }

  private async handleSse(
    req: IncomingMessage,
    res: ServerResponse,
    url: URL,
    parts: string[],
  ): Promise<void> {
    if (req.method === "GET") {
      const endpoint = `/sse/${this.token}`;
      const transport = new SSEServerTransport(endpoint, res);
      this.sseTransports.set(transport.sessionId, transport);
      res.on("close", () => {
        this.sseTransports.delete(transport.sessionId);
        void transport.close().catch(() => undefined);
      });
      const server = this.host.createMcpServer();
      try {
        await server.connect(transport);
      } catch (error) {
        this.sseTransports.delete(transport.sessionId);
        if (!res.headersSent) {
          sendJson(res, 500, { error: error instanceof Error ? error.message : String(error) });
        }
      }
      return;
    }

    if (req.method === "POST") {
      const sessionId = url.searchParams.get("sessionId") ?? "";
      const transport = this.sseTransports.get(sessionId);
      if (!transport) {
        sendJson(res, 404, { error: "Unknown SSE session" });
        return;
      }
      try {
        const body = await readBody(req);
        await transport.handlePostMessage(req, res, body);
      } catch (error) {
        if (!res.headersSent) {
          sendJson(res, 400, { error: error instanceof Error ? error.message : String(error) });
        }
      }
      return;
    }

    sendJson(res, 405, { error: "Method not allowed" });
  }
}

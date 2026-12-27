import { spawn, type ChildProcess } from "node:child_process";
import { appendFileSync, existsSync, mkdirSync } from "node:fs";
import * as https from "node:https";
import * as path from "node:path";

export type TunnelStatus = "stopped" | "starting" | "running" | "error";

export interface TunnelState {
  status: TunnelStatus;
  url: string | null;
  running: boolean;
  logTail: string;
}

const PUBLIC_URL = /https:\/\/[a-z0-9.-]+\.tunnelmole\.net/i;

function npxCommand(port: number): { command: string; args: string[]; shell?: boolean } {
  if (process.platform !== "win32") {
    return { command: "npx", args: ["--yes", "tunnelmole", String(port)] };
  }
  const roots = [
    process.env.ProgramFiles ? path.join(process.env.ProgramFiles, "nodejs") : "",
    process.env["ProgramFiles(x86)"] ? path.join(process.env["ProgramFiles(x86)"], "nodejs") : "",
    process.env.APPDATA ? path.join(process.env.APPDATA, "npm") : "",
  ].filter(Boolean);
  for (const root of roots) {
    const node = path.join(root, "node.exe");
    const npxCli = path.join(root, "node_modules", "npm", "bin", "npx-cli.js");
    if (existsSync(node) && existsSync(npxCli)) {
      return { command: node, args: [npxCli, "--yes", "tunnelmole", String(port)] };
    }
  }
  const npx = path.join("C:\\Program Files\\nodejs", "npx.cmd");
  return {
    command: `"${existsSync(npx) ? npx : "npx"}" --yes tunnelmole ${port}`,
    args: [],
    shell: true,
  };
}

function probeHealth(baseUrl: string, timeoutMs: number): Promise<void> {
  const deadline = Date.now() + timeoutMs;
  return new Promise((resolve, reject) => {
    const attempt = (): void => {
      const request = https.get(
        `${baseUrl.replace(/\/+$/, "")}/health`,
        { headers: { "User-Agent": "obsidian-ai-bridge/0.1.0" }, timeout: 8_000 },
        (response) => {
          response.resume();
          if (response.statusCode === 200) {
            resolve();
            return;
          }
          retry(new Error(`HTTP ${response.statusCode ?? "unknown"}`));
        },
      );
      request.on("timeout", () => request.destroy(new Error("Health check timed out")));
      request.on("error", retry);
    };
    const retry = (error: Error): void => {
      if (Date.now() >= deadline) {
        reject(new Error(`Tunnel URL is not reachable yet: ${error.message}`));
        return;
      }
      setTimeout(attempt, 2_000);
    };
    attempt();
  });
}

function killTree(child: ChildProcess): void {
  if (!child.pid) return;
  try {
    if (process.platform === "win32") {
      const killer = spawn("taskkill", ["/pid", String(child.pid), "/T", "/F"], {
        windowsHide: true,
        stdio: "ignore",
      });
      killer.unref();
    } else {
      child.kill("SIGTERM");
    }
  } catch {
    try {
      child.kill();
    } catch {
      // ignore
    }
  }
}

export class TunnelManager {
  private proc: ChildProcess | null = null;
  private status: TunnelStatus = "stopped";
  private url: string | null = null;
  private logs: string[] = [];
  private verifying = false;
  private waiter: {
    resolve: (url: string) => void;
    reject: (error: Error) => void;
    timer: NodeJS.Timeout;
  } | null = null;

  private readonly logFile: string;

  constructor(
    private _pluginDir: string,
    private onChange: () => void,
  ) {
    this.logFile = path.join(_pluginDir, "_diag", "tunnel.log");
  }

  state(): TunnelState {
    return {
      status: this.status,
      url: this.url,
      running: this.proc !== null,
      logTail: this.logs.slice(-10).join("\n"),
    };
  }

  async start(port: number): Promise<string> {
    this.stop();
    this.status = "starting";
    this.url = null;
    this.verifying = false;
    this.logs = [];
    this.onChange();

    const launcher = npxCommand(port);
    this.record(`launch ${launcher.command} ${launcher.args.join(" ")}`);
    const command = spawn(launcher.command, launcher.args, {
      windowsHide: true,
      shell: launcher.shell === true,
      stdio: ["ignore", "pipe", "pipe"],
    });

    this.proc = command;
    command.stdout?.setEncoding("utf8");
    command.stderr?.setEncoding("utf8");
    command.stdout?.on("data", (chunk: string) => this.consume(chunk));
    command.stderr?.on("data", (chunk: string) => this.consume(chunk));

    command.on("error", (error) => {
      if (this.proc !== command) return;
      this.status = "error";
      this.record(`tunnel error: ${error.message}`);
      this.failWaiter(new Error(error.message));
      this.onChange();
    });

    command.on("exit", (code) => {
      if (this.proc !== command) return;
      this.proc = null;
      this.url = null;
      if (this.status !== "stopped") this.status = "error";
      this.record(`tunnel exited with code ${code ?? "unknown"}`);
      this.failWaiter(new Error(`tunnel exited with code ${code ?? "unknown"}`));
      this.onChange();
    });

    return new Promise<string>((resolve, reject) => {
      const timer = setTimeout(() => {
        this.waiter = null;
        this.record("Timed out waiting for a tunnelmole URL");
        this.stop();
        reject(new Error("Timed out waiting for tunnelmole. See the plugin log for details."));
      }, 120_000);
      this.waiter = { resolve, reject, timer };
    });
  }

  stop(): void {
    this.status = "stopped";
    this.url = null;
    this.verifying = false;
    if (this.waiter) {
      clearTimeout(this.waiter.timer);
      this.waiter = null;
    }
    if (this.proc) {
      const child = this.proc;
      this.proc = null;
      killTree(child);
    }
    this.onChange();
  }

  private consume(chunk: string): void {
    for (const line of chunk.split(/\r?\n/)) {
      const trimmed = line.trim();
      if (!trimmed) continue;
      this.record(trimmed);
      if (this.url) continue;
      const match = trimmed.match(PUBLIC_URL);
      if (!match) continue;
      this.url = match[0].replace(/\/+$/, "");
      this.record(`public URL: ${this.url}`);
      this.onChange();
      void this.verify();
    }
  }

  private async verify(): Promise<void> {
    if (this.verifying || !this.url) return;
    this.verifying = true;
    try {
      await probeHealth(this.url, 40_000);
      if (this.status === "stopped" || !this.proc) return;
      this.status = "running";
      this.record("public health check passed");
      this.onChange();
      if (this.waiter) {
        const waiter = this.waiter;
        this.waiter = null;
        clearTimeout(waiter.timer);
        waiter.resolve(this.url);
      }
    } catch (error) {
      if (this.status === "stopped") return;
      this.status = "error";
      this.record(`health check failed: ${error instanceof Error ? error.message : String(error)}`);
      this.failWaiter(error instanceof Error ? error : new Error(String(error)));
      this.stop();
    }
  }

  private record(line: string): void {
    this.logs.push(line);
    if (this.logs.length > 120) this.logs.splice(0, this.logs.length - 120);
    try {
      mkdirSync(path.dirname(this.logFile), { recursive: true });
      appendFileSync(this.logFile, `${new Date().toISOString()} ${line}\n`, "utf8");
    } catch {
      // Logging must never break the tunnel.
    }
  }

  private failWaiter(error: Error): void {
    if (!this.waiter) return;
    const waiter = this.waiter;
    this.waiter = null;
    clearTimeout(waiter.timer);
    waiter.reject(error);
  }
}

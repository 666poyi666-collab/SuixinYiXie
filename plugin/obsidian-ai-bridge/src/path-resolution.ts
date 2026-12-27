import type { TFile } from "obsidian";
import type { ToolHost } from "./types";

// Only render requests may expand a unique basename. Mutations, active views and
// signed image reads already have a canonical path and must never be redirected.
export function sameNames(host: ToolHost, name: string): TFile[] {
  return host.app.vault.getFiles().filter(f => f.name === name && !host.isSensitivePath(f.path));
}

export function reviewPath(host: ToolHost, raw: string): string {
  const normalized = raw.trim().replace(/\\/g, "/");
  const explicit = normalized.includes("/");
  const clean = normalized.replace(/^\.?\//, "").replace(/\/+/g, "/");
  if (!clean || host.isSensitivePath(clean) || /(^|\/)\.\.?($|\/)|\0/.test(clean)) {
    throw new Error("[ink_path] 请使用仓库内的文件路径。");
  }
  if (explicit || !/\.pdf$/i.test(clean)) return clean;
  const choices = sameNames(host, clean);
  if (choices.length < 2) return choices[0]?.path ?? clean;
  const candidates = choices.slice(0, 12).map(f => f.path.includes("/") ? f.path : "./" + f.path);
  throw Object.assign(new Error("[ink_ambiguous] 同名 PDF，请按完整路径重试。根目录请加 ./ 。\n" + candidates.join("\n")),
    { inkCode: "ink_ambiguous", candidates });
}

import type { TFile } from "obsidian";
import type { ToolHost, RenderOptions, RenderResult } from "./types";
import { snapshot, fail, type DesktopInk } from "./ink-snapshot";

const wait = (ms: number) => new Promise(resolve => setTimeout(resolve,ms));
const retryable = new Set(["ink_sync_pending", "ink_invalid", "ENOENT", "EBUSY", "EAGAIN"]);
const syncPending = new Set(["ink_sync_pending", "ink_conflict", "ink_unconfirmed"]);
export function reviewError(error: unknown) {
  const value = error as { inkCode?: string; candidates?: string[] };
  if (!value?.inkCode) return null;
  const code = value.inkCode;
  const message = error instanceof Error ? error.message : code;
  const status = code === "ink_sync_pending" ? "pending" : code === "ink_conflict" ? "conflict"
    : code === "ink_unconfirmed" ? "unconfirmed" : "unknown";
  return {code, message, inkLoadStatus:syncPending.has(code) ? status : "load_failed",
    inkSyncStatus:status, retryable:retryable.has(code) || code === "ink_busy",
    ...(value.candidates ? {candidates:value.candidates} : {})};
}

async function once(host: ToolHost, file: TFile, args: RenderOptions) {
  const plugins = (host.app as unknown as {plugins:{getPlugin(id:string): DesktopInk | undefined}}).plugins;
  const ink = plugins.getPlugin("pdf-ink");
  if (!ink?.renderForReview || ink.unloading) return fail("ink_unavailable", "PDF 直写未就绪。");
  const page = args.page ?? 1;
  const {model,diagnostics,check} = await snapshot(host,ink,file,args);
  // Deliberately bypass the viewer canvas, including when the user is looking
  // at this page. It can represent an older set of embedded annotations.
  const view: DesktopInk = Object.create(ink);
  Object.defineProperties(view, {file:{value:null},loadDoc:{value:async () => model}});
  const result = await view.renderForReview({...args,path:file.path,page});
  await check();
  if (!result?.base64) return fail("ink_render", "PDF 底图或笔迹渲染失败。");
  if (result.page !== page || page > result.pageCount || (result.path && result.path !== file.path))
    return fail("ink_page", "返回的文档或物理页码不匹配，请检查页码。");
  if (result.strokeCount !== model.pages[page].length || result.overlayStrokeCount !== result.strokeCount)
    return fail("ink_partial", "部分笔迹未能绘制，不能按空白页批改。");
  result.inkInfo = {...diagnostics,renderedStrokeCount:result.overlayStrokeCount,
    renderedAt:new Date().toISOString(), backdropCacheHit:result.source === "pdf-ink-cache",
    backdropSource:result.source, reviewProtocol:3};
  return result;
}

// Serialize to bound native render buffers. Always check freshness when a
// request reaches the front, even if another request just rendered that page.
export class ReviewQueue {
  private waiting = 0;
  private tail: Promise<void> = Promise.resolve();

  async render(host: ToolHost, file: TFile, args: RenderOptions): Promise<RenderResult> {
    if (host.isSensitivePath(file.path)) return fail("ink_path","文件不在可访问范围。");
    if (this.waiting >= 6) return fail("ink_busy","批阅请求较多，请稍后重试。");
    this.waiting++;
    const start = Date.now();
    const work = this.tail.then(async () => {
      const queueMs = Date.now() - start;
      for (let attempt = 1; ; attempt++) {
        if (Date.now() - start > 12500) return fail("ink_busy","排队超时，请稍后重试。");
        try {
          const result = await once(host,file,args);
          Object.assign(result.inkInfo!,{attempts:attempt,queueMs,elapsedMs:Date.now()-start,
            imageBytes:Buffer.byteLength(result.base64,"base64")});
          return result;
        } catch (error) {
          const e = error as {inkCode?:string; code?:string};
          if (attempt < 3 && retryable.has(e?.inkCode ?? e?.code ?? "")) {
            await wait(120 * attempt);
            continue;
          }
          if (e?.inkCode) throw error;
          return fail("ink_read_failed","笔迹或底图读取失败，请检查本地文件及同步状态。");
        }
      }
    });
    this.tail = work.then(() => {}, () => {});
    try { return await work; } finally { this.waiting--; }
  }
}

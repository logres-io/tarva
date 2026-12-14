import type { SeroniRequest, StreamWriter } from "./http/types.js";
import { HttpException, SeroniResponse, ValidationException } from "./http/types.js";
import { Current, SCOPE } from "./scope.js";

export type ElementPatchMode =
  | "outer"
  | "inner"
  | "replace"
  | "prepend"
  | "append"
  | "before"
  | "after"
  | "remove";

export type DatastarNamespace = "html" | "svg" | "mathml";

export interface PatchElementsOptions {
  selector?: string;
  mode?: ElementPatchMode;
  useViewTransition?: boolean;
  namespace?: DatastarNamespace;
  eventId?: string;
  retryMillis?: number;
}

export interface PatchSignalsOptions {
  onlyIfMissing?: boolean;
  eventId?: string;
  retryMillis?: number;
}

const DEFAULT_RETRY_MILLIS = 1000;
const SAFE_ID = /^[A-Za-z][A-Za-z0-9_-]*$/;

export class ServerSentEventGenerator {
  private closed = false;

  constructor(private readonly writer: StreamWriter) {}

  async patchElements(html: string, opts: PatchElementsOptions = {}): Promise<void> {
    const mode = opts.mode ?? "outer";
    const isRemove = mode === "remove";
    if (opts.selector !== undefined && opts.selector.trim() === "") {
      throw new Error("selector must not be blank");
    }
    if (isRemove && !opts.selector && html.trim() === "") {
      throw new Error("removing needs a selector or elements");
    }
    if (!isRemove && html.trim() === "") {
      throw new Error("elements must not be blank");
    }
    let out = this.begin("datastar-patch-elements", opts.eventId, opts.retryMillis);
    if (opts.selector) {
      if (/[\r\n]/.test(opts.selector)) throw new Error("selector must be single-line");
      out += `data: selector ${opts.selector}\n`;
    }
    if (mode !== "outer") out += `data: mode ${mode}\n`;
    if (opts.useViewTransition) out += "data: useViewTransition true\n";
    if (opts.namespace && opts.namespace !== "html") out += `data: namespace ${opts.namespace}\n`;
    if (html.trim() !== "") {
      for (const line of html.split(/\r\n|\r|\n/)) {
        out += `data: elements ${line}\n`;
      }
    }
    await this.send(out);
  }

  async remove(selector: string): Promise<void> {
    await this.patchElements("", { selector, mode: "remove" });
  }

  async patchSignals(signals: string | Record<string, unknown>, opts: PatchSignalsOptions = {}): Promise<void> {
    const json = typeof signals === "string" ? signals : JSON.stringify(signals);
    try {
      JSON.parse(json);
    } catch {
      throw new Error("signals must be valid JSON");
    }
    let out = this.begin("datastar-patch-signals", opts.eventId, opts.retryMillis);
    if (opts.onlyIfMissing) out += "data: onlyIfMissing true\n";
    for (const line of json.split(/\r\n|\r|\n/)) {
      out += `data: signals ${line}\n`;
    }
    await this.send(out);
  }

  async redirect(localPath: string): Promise<void> {
    requireLocalPath(localPath);
    await this.appendHiddenInit(`window.location.assign(${JSON.stringify(localPath)}); el.remove()`);
  }

  async replaceUrl(localPath: string): Promise<void> {
    requireLocalPath(localPath);
    await this.appendHiddenInit(`history.replaceState({}, '', ${JSON.stringify(localPath)}); el.remove()`);
  }

  async focus(id: string): Promise<void> {
    requireSafeId(id);
    await this.appendHiddenInit(
      `requestAnimationFrame(() => document.getElementById('${id}')?.focus()); el.remove()`,
    );
  }

  async closeDialog(dialogId: string): Promise<void> {
    requireSafeId(dialogId);
    await this.appendHiddenInit(`document.getElementById('${dialogId}')?.close(); el.remove()`);
  }

  async ping(): Promise<void> {
    if (this.closed) throw new Error("the stream is closed");
    await this.writer.write(": ping\n\n");
  }

  close(): void {
    if (!this.closed) {
      this.closed = true;
      this.writer.close();
    }
  }

  private async appendHiddenInit(expr: string): Promise<void> {
    await this.patchElements(`<span hidden data-init="${escapeAttr(expr)}"></span>`, {
      selector: "body",
      mode: "append",
    });
  }

  private begin(event: string, eventId?: string, retryMillis?: number): string {
    let s = `event: ${event}\n`;
    if (eventId) s += `id: ${eventId}\n`;
    if (retryMillis !== undefined && retryMillis !== DEFAULT_RETRY_MILLIS) {
      s += `retry: ${retryMillis}\n`;
    }
    return s;
  }

  private async send(payload: string): Promise<void> {
    if (this.closed) throw new Error("the stream is closed");
    await this.writer.write(`${payload}\n`);
  }
}

export const Datastar = {
  MAX_SIGNAL_BYTES: 1 << 20,
  REQUEST_HEADER: "Datastar-Request",

  isDatastarRequest(req: SeroniRequest): boolean {
    return req.header("datastar-request")?.toLowerCase() === "true";
  },

  signals<T = Record<string, unknown>>(req: SeroniRequest): T {
    const inQuery = req.method === "GET" || req.method === "HEAD" || req.method === "DELETE";
    const field = inQuery ? "datastar" : "body";
    let raw: string;
    if (inQuery) {
      const q = req.query("datastar");
      if (!q || q.trim() === "") {
        throw new ValidationException({ [field]: "The datastar query parameter is required." });
      }
      raw = q;
    } else {
      if (req.body.byteLength > Datastar.MAX_SIGNAL_BYTES) {
        throw HttpException.payloadTooLarge();
      }
      raw = req.text();
    }
    try {
      const parsed = JSON.parse(raw);
      if (parsed === null || parsed === undefined) {
        throw new ValidationException({ [field]: "Signals are required." });
      }
      return parsed as T;
    } catch (e) {
      if (e instanceof ValidationException) throw e;
      throw new ValidationException({ [field]: "Signals are not valid JSON." });
    }
  },

  stream(
    _req: SeroniRequest,
    events: (sse: ServerSentEventGenerator) => void | Promise<void>,
  ): SeroniResponse {
    const capturedScope = SCOPE.getStore();
    return SeroniResponse.stream("text/event-stream; charset=utf-8", async (writer) => {
      const run = async (): Promise<void> => {
        const sse = new ServerSentEventGenerator(writer);
        try {
          await events(sse);
        } finally {
          sse.close();
        }
      };
      if (capturedScope && !Current.hasApp()) {
        await SCOPE.run(capturedScope, run);
      } else {
        await run();
      }
    })
      .withHeader("Cache-Control", "no-cache")
      .withHeader("Connection", "keep-alive")
      .withHeader("X-Accel-Buffering", "no");
  },
};

function requireLocalPath(path: string): void {
  if (!path.startsWith("/") || path.startsWith("//") || /[\r\n]/.test(path)) {
    throw new Error(`Datastar redirect path must be local: '${path}'`);
  }
}

function requireSafeId(id: string): void {
  if (!SAFE_ID.test(id)) {
    throw new Error(`invalid DOM element id: '${id}'`);
  }
}

function escapeAttr(value: string): string {
  return value
    .replaceAll("&", "&amp;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;");
}

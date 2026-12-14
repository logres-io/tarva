import type {
  HttpMethod,
  RequestDispatcher,
  RunningServer,
  ServeOptions,
  ServerAdapter,
  StreamWriter,
} from "@seroni/core";
import { SeroniRequest } from "@seroni/core";

const UTF8_ENCODER = new TextEncoder();

export class BunServerAdapter implements ServerAdapter {
  readonly engine = "Bun.serve";

  async listen(dispatcher: RequestDispatcher, options: ServeOptions = {}): Promise<RunningServer> {
    const host = options.host ?? "127.0.0.1";
    const port = options.port ?? 8000;

    const server = Bun.serve({
      hostname: host,
      port,
      fetch: async (webReq, srv) => {
        const url = new URL(webReq.url);
        const target = url.search ? `${url.pathname}${url.search}` : url.pathname;
        const headers: Record<string, string> = {};
        webReq.headers.forEach((value, key) => {
          headers[key] = value;
        });
        const method = webReq.method.toUpperCase() as HttpMethod;
        const body =
          method === "GET" || method === "HEAD"
            ? new Uint8Array(0)
            : new Uint8Array(await webReq.arrayBuffer());
        const remoteAddress = srv.requestIP(webReq)?.address;

        const req = new SeroniRequest({ method, target, headers, body, remoteAddress });
        const res = await dispatcher(req);

        const outHeaders = new Headers();
        for (const h of res.headers) {
          outHeaders.append(h.name, h.value);
        }

        if (res.body.kind === "empty") {
          return new Response(null, { status: res.status, headers: outHeaders });
        }
        if (res.body.kind === "bytes") {
          return new Response(res.body.bytes, { status: res.status, headers: outHeaders });
        }

        const callback = res.body.callback;
        const stream = new ReadableStream<Uint8Array>({
          async start(controller) {
            let closed = false;
            const writer: StreamWriter = {
              write(chunk) {
                if (closed) return;
                controller.enqueue(typeof chunk === "string" ? UTF8_ENCODER.encode(chunk) : chunk);
              },
              close() {
                if (!closed) {
                  closed = true;
                  controller.close();
                }
              },
            };
            try {
              await callback(writer);
            } finally {
              writer.close();
            }
          },
        });
        return new Response(stream, { status: res.status, headers: outHeaders });
      },
    });

    const boundPort = server.port ?? port;
    return {
      engine: this.engine,
      host,
      port: boundPort,
      url: `http://${host}:${boundPort}`,
      close: async () => {
        server.stop(true);
      },
    };
  }
}

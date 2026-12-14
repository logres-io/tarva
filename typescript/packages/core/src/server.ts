import type { SeroniRequest, SeroniResponse } from "./http/types.js";

export interface ServeOptions {
  host?: string;
  port?: number;
}

export interface RunningServer {
  readonly engine: string;
  readonly host: string;
  readonly port: number;
  readonly url: string;
  close(): Promise<void>;
}

export type RequestDispatcher = (request: SeroniRequest) => Promise<SeroniResponse>;

export interface ServerAdapter {
  readonly engine: string;
  listen(dispatcher: RequestDispatcher, options?: ServeOptions): Promise<RunningServer>;
}

export type ServerFactory = () => ServerAdapter;

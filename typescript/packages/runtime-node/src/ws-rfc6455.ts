import { createHash } from "node:crypto";
import type { IncomingMessage } from "node:http";
import type { Duplex } from "node:stream";
import type { ReverbSocketTransport } from "./reverb-hub.js";

const WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
const MAX_PAYLOAD_BYTES = 16 * 1024 * 1024; // 16 MiB safety cap

const OP_CONTINUATION = 0x0;
const OP_TEXT = 0x1;
const OP_BINARY = 0x2;
const OP_CLOSE = 0x8;
const OP_PING = 0x9;
const OP_PONG = 0xa;

export interface Rfc6455Handlers {
  onText?: (text: string) => void;
  onBinary?: (data: Buffer) => void;
  onClose?: (code: number, reason: string) => void;
}

/** Encodes a single unmasked server-to-client RFC 6455 WebSocket frame. */
export function encodeWebSocketFrame(opcode: number, payload: Buffer, fin = true): Buffer {
  const len = payload.length;
  const firstByte = (fin ? 0x80 : 0x00) | (opcode & 0x0f);
  let header: Buffer;

  if (len < 126) {
    header = Buffer.allocUnsafe(2);
    header[0] = firstByte;
    header[1] = len;
  } else if (len <= 0xffff) {
    header = Buffer.allocUnsafe(4);
    header[0] = firstByte;
    header[1] = 126;
    header.writeUInt16BE(len, 2);
  } else {
    header = Buffer.allocUnsafe(10);
    header[0] = firstByte;
    header[1] = 127;
    header.writeBigUInt64BE(BigInt(len), 2);
  }

  return len === 0 ? header : Buffer.concat([header, payload]);
}

/** Computes the RFC 6455 `Sec-WebSocket-Accept` handshake header value. */
export function computeWebSocketAccept(key: string): string {
  return createHash("sha1")
    .update(`${key.trim()}${WS_GUID}`, "utf8")
    .digest("base64");
}

/**
 * Zero-dependency RFC 6455 server-side WebSocket connection operating directly over a Node
 * `http.Server` upgraded `Duplex` socket.
 */
export class Rfc6455Connection implements ReverbSocketTransport {
  private buffer: Buffer = Buffer.alloc(0);
  private open = true;
  private closeFrameSent = false;
  private closeEmitted = false;
  private fragOpcode: number | undefined;
  private fragChunks: Buffer[] = [];
  private fragLength = 0;

  constructor(
    private readonly socket: Duplex,
    private readonly handlers: Rfc6455Handlers,
    initialHead?: Buffer,
  ) {
    const maybeTcp = socket as Duplex & { setNoDelay?: (noDelay?: boolean) => void };
    maybeTcp.setNoDelay?.(true);

    socket.on("data", (chunk: Buffer | string) => {
      const buf = typeof chunk === "string" ? Buffer.from(chunk, "binary") : chunk;
      this.onData(buf);
    });
    socket.on("close", () => this.emitClose(1006, ""));
    socket.on("end", () => this.emitClose(1000, ""));
    socket.on("error", () => {
      this.open = false;
      this.emitClose(1006, "");
    });

    if (initialHead && initialHead.length > 0) {
      this.onData(initialHead);
    }
  }

  get isOpen(): boolean {
    return this.open && !this.socket.destroyed && !this.socket.writableEnded;
  }

  sendText(text: string): void {
    if (!this.isOpen) return;
    const payload = Buffer.from(text, "utf8");
    this.socket.write(encodeWebSocketFrame(OP_TEXT, payload));
  }

  sendBinary(data: Buffer | Uint8Array): void {
    if (!this.isOpen) return;
    const payload = Buffer.isBuffer(data) ? data : Buffer.from(data.buffer, data.byteOffset, data.byteLength);
    this.socket.write(encodeWebSocketFrame(OP_BINARY, payload));
  }

  sendPing(payload: Buffer = Buffer.alloc(0)): void {
    if (!this.isOpen) return;
    this.socket.write(encodeWebSocketFrame(OP_PING, payload));
  }

  sendPong(payload: Buffer = Buffer.alloc(0)): void {
    if (!this.isOpen) return;
    this.socket.write(encodeWebSocketFrame(OP_PONG, payload));
  }

  close(code = 1000, reason = ""): void {
    if (this.closeFrameSent) {
      this.open = false;
      if (!this.socket.destroyed) this.socket.end();
      return;
    }
    this.closeFrameSent = true;
    this.open = false;
    try {
      const reasonBuf = Buffer.from(reason, "utf8");
      const payload = Buffer.allocUnsafe(2 + reasonBuf.length);
      payload.writeUInt16BE(code & 0xffff, 0);
      reasonBuf.copy(payload, 2);
      if (!this.socket.destroyed && !this.socket.writableEnded) {
        this.socket.write(encodeWebSocketFrame(OP_CLOSE, payload));
        this.socket.end();
      }
    } catch {
      try {
        this.socket.destroy();
      } catch {
        // ignore
      }
    }
    this.emitClose(code, reason);
  }

  private emitClose(code: number, reason: string): void {
    if (this.closeEmitted) return;
    this.closeEmitted = true;
    this.open = false;
    this.handlers.onClose?.(code, reason);
  }

  private onData(chunk: Buffer): void {
    if (chunk.length === 0) return;
    this.buffer = this.buffer.length === 0 ? chunk : Buffer.concat([this.buffer, chunk]);
    this.drainFrames();
  }

  private drainFrames(): void {
    while (this.open && this.buffer.length >= 2) {
      const b0 = this.buffer[0]!;
      const b1 = this.buffer[1]!;

      const fin = (b0 & 0x80) !== 0;
      const opcode = b0 & 0x0f;
      const masked = (b1 & 0x80) !== 0;
      const len7 = b1 & 0x7f;

      if (!masked) {
        // RFC 6455 section 5.1: client-to-server frames MUST be masked.
        this.close(1002, "Client frames must be masked");
        return;
      }

      let offset = 2;
      let payloadLen = len7;
      if (len7 === 126) {
        if (this.buffer.length < 4) return;
        payloadLen = this.buffer.readUInt16BE(2);
        offset = 4;
      } else if (len7 === 127) {
        if (this.buffer.length < 10) return;
        const bigLen = this.buffer.readBigUInt64BE(2);
        if (bigLen > BigInt(MAX_PAYLOAD_BYTES)) {
          this.close(1009, "Message too big");
          return;
        }
        payloadLen = Number(bigLen);
        offset = 10;
      }

      if (payloadLen > MAX_PAYLOAD_BYTES) {
        this.close(1009, "Message too big");
        return;
      }

      const maskOffset = offset;
      const payloadOffset = maskOffset + 4;
      const frameLen = payloadOffset + payloadLen;
      if (this.buffer.length < frameLen) return;

      const maskKey0 = this.buffer[maskOffset]!;
      const maskKey1 = this.buffer[maskOffset + 1]!;
      const maskKey2 = this.buffer[maskOffset + 2]!;
      const maskKey3 = this.buffer[maskOffset + 3]!;

      const payload = Buffer.allocUnsafe(payloadLen);
      for (let i = 0; i < payloadLen; i++) {
        const m = (i & 3) === 0 ? maskKey0 : (i & 3) === 1 ? maskKey1 : (i & 3) === 2 ? maskKey2 : maskKey3;
        payload[i] = this.buffer[payloadOffset + i]! ^ m;
      }

      this.buffer = frameLen === this.buffer.length ? Buffer.alloc(0) : this.buffer.subarray(frameLen);

      this.handleFrame(fin, opcode, payload);
    }
  }

  private handleFrame(fin: boolean, opcode: number, payload: Buffer): void {
    // Control frames (Close, Ping, Pong) may arrive interleaved between fragmented data frames.
    if (opcode >= 0x8) {
      if (!fin || payload.length > 125) {
        this.close(1002, "Invalid control frame");
        return;
      }
      if (opcode === OP_PING) {
        this.sendPong(payload);
        return;
      }
      if (opcode === OP_PONG) {
        return;
      }
      if (opcode === OP_CLOSE) {
        let code = 1000;
        let reason = "";
        if (payload.length >= 2) {
          code = payload.readUInt16BE(0);
          reason = payload.subarray(2).toString("utf8");
        }
        this.close(code, reason);
        return;
      }
      this.close(1002, "Unsupported control opcode");
      return;
    }

    if (opcode === OP_TEXT || opcode === OP_BINARY) {
      if (this.fragOpcode !== undefined) {
        this.close(1002, "Unexpected new data frame during fragmentation");
        return;
      }
      if (fin) {
        this.dispatchMessage(opcode, payload);
      } else {
        this.fragOpcode = opcode;
        this.fragChunks = [payload];
        this.fragLength = payload.length;
      }
      return;
    }

    if (opcode === OP_CONTINUATION) {
      if (this.fragOpcode === undefined) {
        this.close(1002, "Unexpected continuation frame");
        return;
      }
      this.fragLength += payload.length;
      if (this.fragLength > MAX_PAYLOAD_BYTES) {
        this.close(1009, "Message too big");
        return;
      }
      this.fragChunks.push(payload);
      if (fin) {
        const op = this.fragOpcode;
        const full = Buffer.concat(this.fragChunks, this.fragLength);
        this.fragOpcode = undefined;
        this.fragChunks = [];
        this.fragLength = 0;
        this.dispatchMessage(op, full);
      }
      return;
    }

    this.close(1002, "Unsupported opcode");
  }

  private dispatchMessage(opcode: number, payload: Buffer): void {
    if (opcode === OP_TEXT) {
      this.handlers.onText?.(payload.toString("utf8"));
    } else if (opcode === OP_BINARY) {
      this.handlers.onBinary?.(payload);
    }
  }
}

/**
 * Validates and completes an RFC 6455 HTTP/1.1 WebSocket Upgrade handshake on a Node `http.Server`
 * `'upgrade'` event. Returns `undefined` (and rejects the socket with HTTP 400) if headers are invalid.
 */
export function upgradeNodeWebSocket(
  req: IncomingMessage,
  socket: Duplex,
  head: Buffer,
  handlers: Rfc6455Handlers,
): Rfc6455Connection | undefined {
  const upgrade = req.headers["upgrade"];
  const key = req.headers["sec-websocket-key"];
  if (
    typeof upgrade !== "string" ||
    upgrade.toLowerCase() !== "websocket" ||
    typeof key !== "string" ||
    !key.trim()
  ) {
    socket.write("HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n");
    socket.destroy();
    return undefined;
  }

  const accept = computeWebSocketAccept(key);
  socket.write(
    "HTTP/1.1 101 Switching Protocols\r\n" +
      "Upgrade: websocket\r\n" +
      "Connection: Upgrade\r\n" +
      `Sec-WebSocket-Accept: ${accept}\r\n` +
      "\r\n",
  );

  return new Rfc6455Connection(socket, handlers, head);
}

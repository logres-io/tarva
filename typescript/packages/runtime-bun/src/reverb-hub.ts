import { createHmac, randomInt, timingSafeEqual } from "node:crypto";

/** Low-level WebSocket transport adapter plugged into `ReverbHub` by Node/Bun servers. */
export interface ReverbSocketTransport {
  sendText(text: string): void;
  close(code?: number, reason?: string): void;
  readonly isOpen?: boolean;
}

export interface ReverbHubOptions {
  /** Pusher/Reverb application key expected at `/app/{appKey}` (default: `"tarva-key"`). */
  readonly appKey?: string;
  /** Shared HMAC-SHA256 secret used to verify private & presence channel auth (default: `"tarva-secret"`). */
  readonly appSecret?: string;
  /** Activity timeout in seconds advertised in `pusher:connection_established` (default: `30`). */
  readonly activityTimeout?: number;
}

export interface ReverbServerOptions extends ReverbHubOptions {
  /** Existing `ReverbHub` instance to attach; when omitted a new hub is created from `appKey`/`appSecret`. */
  readonly hub?: ReverbHub;
  /** URL path prefix preceding `/{appKey}` (default: `"/app"`). */
  readonly pathPrefix?: string;
}

export interface ReverbPresenceMember {
  readonly user_id: string;
  readonly user_info: Record<string, unknown>;
}

export interface ReverbChannelInfo {
  readonly subscribers: number;
  readonly presence?: {
    readonly count: number;
    readonly ids: readonly string[];
  };
}

export interface ReverbStats {
  readonly connections: number;
  readonly channels: number;
  readonly subscriptions: number;
  readonly channelDetails: Record<string, ReverbChannelInfo>;
}

interface SocketEntry {
  readonly socketId: string;
  readonly transport: ReverbSocketTransport;
  readonly channels: Set<string>;
}

let socketSequence = 100_000;

function generateSocketId(): string {
  socketSequence += 1;
  const suffix = randomInt(100_000, 1_000_000);
  return `${socketSequence}.${suffix}`;
}

function isPrivateChannel(channel: string): boolean {
  return channel.startsWith("private-");
}

function isPresenceChannel(channel: string): boolean {
  return channel.startsWith("presence-");
}

function constantTimeHexEqual(a: string, b: string): boolean {
  const ba = Buffer.from(a, "utf8");
  const bb = Buffer.from(b, "utf8");
  if (ba.length !== bb.length) return false;
  return timingSafeEqual(ba, bb);
}

function parseIncomingData(raw: unknown): Record<string, unknown> | undefined {
  if (raw === null || raw === undefined) return undefined;
  if (typeof raw === "string") {
    try {
      const parsed: unknown = JSON.parse(raw);
      return parsed !== null && typeof parsed === "object" && !Array.isArray(parsed)
        ? (parsed as Record<string, unknown>)
        : undefined;
    } catch {
      return undefined;
    }
  }
  if (typeof raw === "object" && !Array.isArray(raw)) {
    return raw as Record<string, unknown>;
  }
  return undefined;
}

function parsePresenceMember(channelData: string | undefined): ReverbPresenceMember | undefined {
  if (!channelData || !channelData.trim()) return undefined;
  try {
    const parsed: unknown = JSON.parse(channelData);
    if (parsed === null || typeof parsed !== "object" || Array.isArray(parsed)) {
      return undefined;
    }
    const obj = parsed as Record<string, unknown>;
    const rawId = obj["user_id"];
    if (rawId === undefined || rawId === null || String(rawId).length === 0) {
      return undefined;
    }
    const rawInfo = obj["user_info"];
    const info =
      rawInfo !== null && typeof rawInfo === "object" && !Array.isArray(rawInfo)
        ? (rawInfo as Record<string, unknown>)
        : {};
    return {
      user_id: String(rawId),
      user_info: info,
    };
  } catch {
    return undefined;
  }
}

function encodeWireFrame(event: string, data: unknown, channel?: string): string {
  const frame: Record<string, unknown> = { event };
  if (channel !== undefined) {
    frame["channel"] = channel;
  }
  frame["data"] = typeof data === "string" ? data : JSON.stringify(data);
  return JSON.stringify(frame);
}

/**
 * Zero-dependency Pusher Protocol v7 / Laravel Reverb-compatible WebSocket hub.
 *
 * Manages connected sockets, public/private/presence channel subscriptions, HMAC-SHA256
 * authorization verification, presence member tracking, `client-*` whisper forwarding,
 * server broadcasts, and live hub statistics.
 */
export class ReverbHub {
  readonly appKey: string;
  readonly activityTimeout: number;
  private readonly appSecret: string;

  private readonly sockets = new Map<string, SocketEntry>();
  private readonly channels = new Map<string, Set<string>>();
  // channel -> (socketId -> member)
  private readonly presenceByChannel = new Map<string, Map<string, ReverbPresenceMember>>();

  constructor(options: ReverbHubOptions = {}) {
    this.appKey = options.appKey ?? "tarva-key";
    this.appSecret = options.appSecret ?? "tarva-secret";
    this.activityTimeout = options.activityTimeout ?? 30;
  }

  /**
   * Registers a connected WebSocket transport and immediately emits
   * `pusher:connection_established` with its assigned `socket_id`.
   */
  connect(transport: ReverbSocketTransport, socketId?: string): string {
    const id = socketId ?? generateSocketId();
    const entry: SocketEntry = {
      socketId: id,
      transport,
      channels: new Set(),
    };
    this.sockets.set(id, entry);
    this.sendToEntry(entry, "pusher:connection_established", {
      socket_id: id,
      activity_timeout: this.activityTimeout,
    });
    return id;
  }

  /**
   * Rejects a connection for an unknown app key with Pusher error `4001` and closes the socket.
   */
  rejectUnknownApp(transport: ReverbSocketTransport): void {
    try {
      transport.sendText(
        encodeWireFrame("pusher:error", {
          code: 4001,
          message: "Application does not exist",
        }),
      );
    } catch {
      // Ignore write failures on already-closing sockets.
    }
    try {
      transport.close(4001, "Application does not exist");
    } catch {
      // Ignore close failures.
    }
  }

  /** Processes an incoming Pusher Protocol v7 JSON text message from `socketId`. */
  handleMessage(socketId: string, rawText: string): void {
    const entry = this.sockets.get(socketId);
    if (!entry) return;

    let root: unknown;
    try {
      root = JSON.parse(rawText);
    } catch {
      this.sendError(entry, 4200, "Invalid JSON frame");
      return;
    }

    if (root === null || typeof root !== "object" || Array.isArray(root)) {
      return;
    }

    const frame = root as Record<string, unknown>;
    const event = typeof frame["event"] === "string" ? frame["event"] : undefined;
    if (!event) return;

    switch (event) {
      case "pusher:ping":
        this.sendToEntry(entry, "pusher:pong", {});
        return;
      case "pusher:subscribe":
        this.handleSubscribe(entry, parseIncomingData(frame["data"]));
        return;
      case "pusher:unsubscribe":
        this.handleUnsubscribe(entry, parseIncomingData(frame["data"]));
        return;
      default:
        if (event.startsWith("client-")) {
          this.handleClientWhisper(entry, event, frame);
        }
    }
  }

  /**
   * Signs a Pusher/Reverb v7 HMAC-SHA256 channel auth payload (matching `BroadcastManager`).
   */
  signAuth(
    socketId: string,
    channelName: string,
    channelData?: string | Record<string, unknown>,
  ): { readonly auth: string; readonly channel_data?: string } {
    if (channelData !== undefined) {
      const encoded = typeof channelData === "string" ? channelData : JSON.stringify(channelData);
      const sig = createHmac("sha256", this.appSecret)
        .update(`${socketId}:${channelName}:${encoded}`, "utf8")
        .digest("hex");
      return { auth: `${this.appKey}:${sig}`, channel_data: encoded };
    }
    const sig = createHmac("sha256", this.appSecret)
      .update(`${socketId}:${channelName}`, "utf8")
      .digest("hex");
    return { auth: `${this.appKey}:${sig}` };
  }

  /** Verifies a Pusher/Reverb v7 HMAC-SHA256 signature for private or presence subscriptions. */
  verifyAuth(
    socketId: string,
    channelName: string,
    auth: string | undefined,
    channelData?: string,
  ): boolean {
    if (typeof auth !== "string" || !auth) return false;
    const colon = auth.indexOf(":");
    if (colon <= 0) return false;
    const providedKey = auth.slice(0, colon);
    const providedSig = auth.slice(colon + 1);
    if (providedKey !== this.appKey || !providedSig) return false;

    const payload =
      channelData !== undefined
        ? `${socketId}:${channelName}:${channelData}`
        : `${socketId}:${channelName}`;
    const expectedSig = createHmac("sha256", this.appSecret)
      .update(payload, "utf8")
      .digest("hex");
    return constantTimeHexEqual(providedSig, expectedSig);
  }

  /**
   * Broadcasts `event` with `data` to every subscriber on `channel`, optionally excluding
   * `excludeSocketId`. Returns the number of sockets delivered to.
   */
  broadcast(channel: string, event: string, data: unknown, excludeSocketId?: string): number {
    const subscribers = this.channels.get(channel);
    if (!subscribers || subscribers.size === 0) return 0;

    const wire = encodeWireFrame(event, data, channel);
    let delivered = 0;
    for (const sid of subscribers) {
      if (excludeSocketId !== undefined && sid === excludeSocketId) continue;
      const entry = this.sockets.get(sid);
      if (!entry) continue;
      if (entry.transport.isOpen === false) continue;
      try {
        entry.transport.sendText(wire);
        delivered += 1;
      } catch {
        // Ignore transient write errors; socket close handler will clean up.
      }
    }
    return delivered;
  }

  /**
   * Disconnects `socketId`, unsubscribing it from every channel (emitting
   * `pusher_internal:member_removed` to presence peers as needed).
   */
  disconnect(socketId: string): void {
    const entry = this.sockets.get(socketId);
    if (!entry) return;
    const subscribed = [...entry.channels];
    for (const channel of subscribed) {
      this.unsubscribeFromChannel(entry, channel);
    }
    this.sockets.delete(socketId);
  }

  /** Closes all active sockets and clears hub state (used on server shutdown). */
  closeAll(code = 1001, reason = "Server shutting down"): void {
    const entries = [...this.sockets.values()];
    for (const entry of entries) {
      this.disconnect(entry.socketId);
      try {
        entry.transport.close(code, reason);
      } catch {
        // ignore
      }
    }
  }

  hasSocket(socketId: string): boolean {
    return this.sockets.has(socketId);
  }

  subscriberCount(channel: string): number {
    return this.channels.get(channel)?.size ?? 0;
  }

  channelMembers(channel: string): ReadonlyMap<string, Record<string, unknown>> {
    const bySocket = this.presenceByChannel.get(channel);
    const out = new Map<string, Record<string, unknown>>();
    if (!bySocket) return out;
    for (const m of bySocket.values()) {
      out.set(m.user_id, m.user_info);
    }
    return out;
  }

  /** Returns a live snapshot of connected sockets, active channels, and subscription counts. */
  stats(): ReverbStats {
    let subscriptions = 0;
    const channelDetails: Record<string, ReverbChannelInfo> = {};
    for (const [channel, subs] of this.channels) {
      subscriptions += subs.size;
      const presenceMap = this.presenceByChannel.get(channel);
      if (presenceMap) {
        const ids = new Set<string>();
        for (const m of presenceMap.values()) {
          ids.add(m.user_id);
        }
        channelDetails[channel] = {
          subscribers: subs.size,
          presence: {
            count: ids.size,
            ids: [...ids],
          },
        };
      } else {
        channelDetails[channel] = {
          subscribers: subs.size,
        };
      }
    }
    return {
      connections: this.sockets.size,
      channels: this.channels.size,
      subscriptions,
      channelDetails,
    };
  }

  private handleSubscribe(entry: SocketEntry, data: Record<string, unknown> | undefined): void {
    const channelName = typeof data?.["channel"] === "string" ? data["channel"].trim() : "";
    if (!channelName) {
      this.sendError(entry, 4009, "Missing channel name");
      return;
    }

    const priv = isPrivateChannel(channelName);
    const pres = isPresenceChannel(channelName);

    if (priv || pres) {
      const auth = typeof data?.["auth"] === "string" ? data["auth"] : undefined;
      const channelData =
        typeof data?.["channel_data"] === "string" ? data["channel_data"] : undefined;

      if (pres && !channelData) {
        this.sendError(entry, 4009, "Missing presence channel_data");
        return;
      }

      if (!this.verifyAuth(entry.socketId, channelName, auth, channelData)) {
        this.sendError(entry, 4009, "Invalid channel authorization signature");
        return;
      }

      if (pres) {
        const member = parsePresenceMember(channelData);
        if (!member) {
          this.sendError(entry, 4009, "Invalid presence channel_data");
          return;
        }
        this.subscribePresence(entry, channelName, member);
        return;
      }
    }

    this.addSubscription(entry, channelName);
    this.sendToEntry(entry, "pusher_internal:subscription_succeeded", {}, channelName);
  }

  private subscribePresence(
    entry: SocketEntry,
    channelName: string,
    member: ReverbPresenceMember,
  ): void {
    this.addSubscription(entry, channelName);

    let bySocket = this.presenceByChannel.get(channelName);
    if (!bySocket) {
      bySocket = new Map();
      this.presenceByChannel.set(channelName, bySocket);
    }

    const alreadyPresent = [...bySocket.values()].some((m) => m.user_id === member.user_id);
    bySocket.set(entry.socketId, member);

    const snapshot = this.buildPresenceSnapshot(bySocket);
    this.sendToEntry(entry, "pusher_internal:subscription_succeeded", snapshot, channelName);

    if (!alreadyPresent) {
      this.broadcast(
        channelName,
        "pusher_internal:member_added",
        {
          user_id: member.user_id,
          user_info: member.user_info,
        },
        entry.socketId,
      );
    }
  }

  private handleUnsubscribe(entry: SocketEntry, data: Record<string, unknown> | undefined): void {
    const channelName = typeof data?.["channel"] === "string" ? data["channel"].trim() : "";
    if (!channelName) return;
    this.unsubscribeFromChannel(entry, channelName);
  }

  private handleClientWhisper(
    entry: SocketEntry,
    event: string,
    frame: Record<string, unknown>,
  ): void {
    const channelName = typeof frame["channel"] === "string" ? frame["channel"] : "";
    if (!channelName || !entry.channels.has(channelName)) {
      return;
    }
    if (!isPrivateChannel(channelName) && !isPresenceChannel(channelName)) {
      // Pusher Protocol v7 only allows client-* whispers on private and presence channels.
      return;
    }
    const rawData = frame["data"] ?? {};
    const parsedData =
      typeof rawData === "string" ? (parseIncomingData(rawData) ?? rawData) : rawData;
    this.broadcast(channelName, event, parsedData, entry.socketId);
  }

  private addSubscription(entry: SocketEntry, channelName: string): void {
    let subs = this.channels.get(channelName);
    if (!subs) {
      subs = new Set();
      this.channels.set(channelName, subs);
    }
    subs.add(entry.socketId);
    entry.channels.add(channelName);
  }

  private unsubscribeFromChannel(entry: SocketEntry, channelName: string): void {
    entry.channels.delete(channelName);
    const subs = this.channels.get(channelName);
    if (subs) {
      subs.delete(entry.socketId);
      if (subs.size === 0) {
        this.channels.delete(channelName);
      }
    }

    const bySocket = this.presenceByChannel.get(channelName);
    if (bySocket) {
      const removed = bySocket.get(entry.socketId);
      if (removed) {
        bySocket.delete(entry.socketId);
        const stillPresent = [...bySocket.values()].some((m) => m.user_id === removed.user_id);
        if (!stillPresent) {
          this.broadcast(
            channelName,
            "pusher_internal:member_removed",
            { user_id: removed.user_id },
            entry.socketId,
          );
        }
      }
      if (bySocket.size === 0) {
        this.presenceByChannel.delete(channelName);
      }
    }
  }

  private buildPresenceSnapshot(
    bySocket: Map<string, ReverbPresenceMember>,
  ): {
    readonly presence: {
      readonly count: number;
      readonly ids: readonly string[];
      readonly hash: Record<string, Record<string, unknown>>;
    };
  } {
    const hash: Record<string, Record<string, unknown>> = {};
    const ids: string[] = [];
    for (const member of bySocket.values()) {
      if (!(member.user_id in hash)) {
        ids.push(member.user_id);
      }
      hash[member.user_id] = member.user_info;
    }
    return {
      presence: {
        count: ids.length,
        ids,
        hash,
      },
    };
  }

  private sendToEntry(
    entry: SocketEntry,
    event: string,
    data: unknown,
    channel?: string,
  ): void {
    if (entry.transport.isOpen === false) return;
    try {
      entry.transport.sendText(encodeWireFrame(event, data, channel));
    } catch {
      // Ignore write failures on disconnected sockets.
    }
  }

  private sendError(entry: SocketEntry, code: number, message: string): void {
    this.sendToEntry(entry, "pusher:error", { code, message });
  }
}

/**
 * Extracts `{appKey}` from an upgrade pathname matching `<pathPrefix>/{appKey}` (ignoring query string).
 * Returns `undefined` when the path does not start with `<pathPrefix>/`.
 */
export function extractReverbAppKey(
  rawUrl: string,
  pathPrefix = "/app",
): string | undefined {
  const normalizedPrefix = pathPrefix.endsWith("/")
    ? pathPrefix.slice(0, -1)
    : pathPrefix;
  const qIdx = rawUrl.indexOf("?");
  const pathname = qIdx >= 0 ? rawUrl.slice(0, qIdx) : rawUrl;
  const prefixWithSlash = `${normalizedPrefix}/`;
  if (!pathname.startsWith(prefixWithSlash)) return undefined;
  const rest = pathname.slice(prefixWithSlash.length);
  if (!rest || rest.includes("/")) return undefined;
  try {
    return decodeURIComponent(rest);
  } catch {
    return rest;
  }
}

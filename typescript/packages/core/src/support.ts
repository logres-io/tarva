import { randomBytes, randomUUID } from "node:crypto";

const ULID_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

/**
 * Laravel-style string helpers (`Str.*`) with UUID v4/v7, ULID, glob matching, and case transforms.
 */
export const Str = {
  slug(value: string, separator = "-"): string {
    return value
      .normalize("NFKD")
      .replace(/[\u0300-\u036f]/g, "")
      .toLowerCase()
      .replace(/[^a-z0-9]+/g, separator)
      .replace(new RegExp(`^${escapeRegExp(separator)}+|${escapeRegExp(separator)}+$`, "g"), "");
  },

  snake(value: string, delimiter = "_"): string {
    return value
      .replace(/([a-z0-9])([A-Z])/g, `$1${delimiter}$2`)
      .replace(/[\s-]+/g, delimiter)
      .toLowerCase();
  },

  kebab(value: string): string {
    return Str.snake(value, "-");
  },

  camel(value: string): string {
    const studly = Str.studly(value);
    return studly.length > 0 ? studly[0]!.toLowerCase() + studly.slice(1) : "";
  },

  studly(value: string): string {
    return value
      .replace(/([a-z0-9])([A-Z])/g, "$1 $2")
      .split(/[^a-zA-Z0-9]+/)
      .filter(Boolean)
      .map((w) => w[0]!.toUpperCase() + w.slice(1).toLowerCase())
      .join("");
  },

  headline(value: string): string {
    return value
      .replace(/([a-z0-9])([A-Z])/g, "$1 $2")
      .split(/[\s_-]+/)
      .filter(Boolean)
      .map((w) => w[0]!.toUpperCase() + w.slice(1).toLowerCase())
      .join(" ");
  },

  title(value: string): string {
    return value.replace(/\b\w/g, (c) => c.toUpperCase());
  },

  squish(value: string): string {
    return value.trim().replace(/\s+/g, " ");
  },

  limit(value: string, limit = 100, end = "..."): string {
    return value.length <= limit ? value : value.slice(0, limit).trimEnd() + end;
  },

  words(value: string, count = 100, end = "..."): string {
    const parts = value.trim().split(/\s+/);
    return parts.length <= count ? value : parts.slice(0, count).join(" ") + end;
  },

  mask(value: string, character: string, index: number, length?: number): string {
    const start = index < 0 ? Math.max(0, value.length + index) : Math.min(index, value.length);
    const len = length === undefined ? value.length - start : Math.min(length, value.length - start);
    if (len <= 0) return value;
    return value.slice(0, start) + character.repeat(len) + value.slice(start + len);
  },

  before(value: string, search: string): string {
    if (!search) return value;
    const idx = value.indexOf(search);
    return idx === -1 ? value : value.slice(0, idx);
  },

  after(value: string, search: string): string {
    if (!search) return value;
    const idx = value.indexOf(search);
    return idx === -1 ? value : value.slice(idx + search.length);
  },

  between(value: string, from: string, to: string): string {
    if (!from || !to) return value;
    return Str.before(Str.after(value, from), to);
  },

  isMatch(pattern: string, value: string): boolean {
    const regex = new RegExp(
      `^${pattern.split("*").map(escapeRegExp).join(".*")}$`,
      "s",
    );
    return regex.test(value);
  },

  uuid(): string {
    return randomUUID();
  },

  uuidv7(nowMs = Date.now()): string {
    const bytes = randomBytes(16);
    const ts = BigInt(nowMs);
    bytes[0] = Number((ts >> 40n) & 0xffn);
    bytes[1] = Number((ts >> 32n) & 0xffn);
    bytes[2] = Number((ts >> 24n) & 0xffn);
    bytes[3] = Number((ts >> 16n) & 0xffn);
    bytes[4] = Number((ts >> 8n) & 0xffn);
    bytes[5] = Number(ts & 0xffn);
    bytes[6] = (bytes[6]! & 0x0f) | 0x70;
    bytes[8] = (bytes[8]! & 0x3f) | 0x80;
    const hex = bytes.toString("hex");
    return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
  },

  ulid(nowMs = Date.now()): string {
    let ts = nowMs;
    const timeChars = new Array<string>(10);
    for (let i = 9; i >= 0; i--) {
      timeChars[i] = ULID_ALPHABET[ts % 32]!;
      ts = Math.floor(ts / 32);
    }
    const rand = randomBytes(16);
    const randChars = new Array<string>(16);
    for (let i = 0; i < 16; i++) {
      randChars[i] = ULID_ALPHABET[rand[i]! % 32]!;
    }
    return timeChars.join("") + randChars.join("");
  },

  isUuid(value: string): boolean {
    return /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
  },

  isUlid(value: string): boolean {
    return /^[0-7][0-9A-HJKMNP-TV-Z]{25}$/i.test(value);
  },

  isJson(value: string): boolean {
    try {
      JSON.parse(value);
      return true;
    } catch {
      return false;
    }
  },

  random(length = 16): string {
    const chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    const bytes = randomBytes(length);
    let out = "";
    for (let i = 0; i < length; i++) {
      out += chars[bytes[i]! % chars.length];
    }
    return out;
  },
} as const;

function escapeRegExp(s: string): string {
  return s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

/** Immutable date/time helper matching Seroni Java's `Time`. */
export class Time {
  private readonly date: Date;

  constructor(value: Date | number | string = new Date()) {
    this.date = value instanceof Date ? new Date(value.getTime()) : new Date(value);
  }

  static now(): Time {
    return new Time();
  }

  toDate(): Date {
    return new Date(this.date.getTime());
  }

  toIso(): string {
    return this.date.toISOString();
  }

  unix(): number {
    return Math.floor(this.date.getTime() / 1000);
  }

  addSeconds(n: number): Time {
    return new Time(this.date.getTime() + n * 1000);
  }

  addMinutes(n: number): Time {
    return this.addSeconds(n * 60);
  }

  addHours(n: number): Time {
    return this.addSeconds(n * 3600);
  }

  addDays(n: number): Time {
    return this.addSeconds(n * 86_400);
  }

  startOfDay(): Time {
    const d = this.toDate();
    d.setUTCHours(0, 0, 0, 0);
    return new Time(d);
  }

  endOfDay(): Time {
    const d = this.toDate();
    d.setUTCHours(23, 59, 59, 999);
    return new Time(d);
  }

  isPast(reference: Date = new Date()): boolean {
    return this.date.getTime() < reference.getTime();
  }

  isFuture(reference: Date = new Date()): boolean {
    return this.date.getTime() > reference.getTime();
  }

  isToday(reference: Date = new Date()): boolean {
    return this.toIso().slice(0, 10) === reference.toISOString().slice(0, 10);
  }

  isWeekend(): boolean {
    const day = this.date.getUTCDay();
    return day === 0 || day === 6;
  }

  diffForHumans(reference: Date = new Date()): string {
    const diffSec = Math.round((this.date.getTime() - reference.getTime()) / 1000);
    const abs = Math.abs(diffSec);
    const future = diffSec > 0;

    let label: string;
    if (abs < 60) label = `${abs} second${abs === 1 ? "" : "s"}`;
    else if (abs < 3600) {
      const m = Math.round(abs / 60);
      label = `${m} minute${m === 1 ? "" : "s"}`;
    } else if (abs < 86_400) {
      const h = Math.round(abs / 3600);
      label = `${h} hour${h === 1 ? "" : "s"}`;
    } else {
      const d = Math.round(abs / 86_400);
      label = `${d} day${d === 1 ? "" : "s"}`;
    }
    return future ? `in ${label}` : `${label} ago`;
  }
}

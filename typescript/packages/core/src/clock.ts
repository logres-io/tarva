/**
 * Injected clock interface (matching Seroni Java's `InstantSource` rule — framework code never
 * reads wall-clock time directly, keeping tests deterministic).
 */
export interface Clock {
  epochMillis(): number;
  epochSeconds(): number;
  now(): Date;
}

export const SystemClock: Clock = {
  epochMillis: () => Date.now(),
  epochSeconds: () => Math.floor(Date.now() / 1000),
  now: () => new Date(),
};

export function fixedClock(isoOrMillis: string | number | Date): Clock {
  const ms =
    typeof isoOrMillis === "number"
      ? isoOrMillis
      : isoOrMillis instanceof Date
        ? isoOrMillis.getTime()
        : Date.parse(isoOrMillis);
  return {
    epochMillis: () => ms,
    epochSeconds: () => Math.floor(ms / 1000),
    now: () => new Date(ms),
  };
}

export class MutableClock implements Clock {
  private currentMs: number;
  private readonly initialMs: number;

  constructor(initial: string | number | Date = Date.now()) {
    const ms =
      typeof initial === "number"
        ? initial
        : initial instanceof Date
          ? initial.getTime()
          : Date.parse(initial);
    this.initialMs = ms;
    this.currentMs = ms;
  }

  epochMillis(): number {
    return this.currentMs;
  }

  epochSeconds(): number {
    return Math.floor(this.currentMs / 1000);
  }

  now(): Date {
    return new Date(this.currentMs);
  }

  travel(deltaMs: number): this {
    this.currentMs += deltaMs;
    return this;
  }

  travelSeconds(seconds: number): this {
    return this.travel(seconds * 1000);
  }

  travelTo(target: string | number | Date): this {
    this.currentMs =
      typeof target === "number"
        ? target
        : target instanceof Date
          ? target.getTime()
          : Date.parse(target);
    return this;
  }

  travelBack(): this {
    this.currentMs = this.initialMs;
    return this;
  }
}

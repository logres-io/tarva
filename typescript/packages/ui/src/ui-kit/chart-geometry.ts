import type { ChartSeriesProps } from "./props.js";
import { or } from "./markup.js";

// Values are whole thousandths and positions whole tenths of a pixel, so that every implementation of
// the kit draws the same chart to the last digit.

export interface Plot {
  readonly w: number;
  readonly h: number;
  readonly x0: number;
  readonly x1: number;
  readonly labelY: number;
  readonly ticks: readonly { y: string; label: string; zero: boolean }[];
  readonly labels: readonly { x: string; text: string }[];
  readonly bars: readonly { series: number; d?: string; x?: string; y?: string; w?: string; h?: string; tip: string }[];
  readonly lines: readonly {
    series: number;
    area?: string;
    points: string;
    dots: readonly { x: string; y: string; tip: string }[];
  }[];
  readonly rows: readonly (readonly string[])[];
  readonly empty: boolean;
}

type Series = readonly ChartSeriesProps[];

const MAX_SERIES = 8;
const EMPTY: Plot = { w: 0, h: 0, x0: 0, x1: 0, labelY: 0, ticks: [], labels: [], bars: [], lines: [], rows: [], empty: true };

const floorDiv = (a: number, b: number): number => Math.floor(a / b);

/** `a * b / c`, rounded to the nearest whole number. The product can be more than a number holds. */
function scale(a: number, b: number, c: number): number {
  const top = 2n * BigInt(a) * BigInt(b) + BigInt(c);
  const bottom = 2n * BigInt(c);
  return Number(top / bottom - (top % bottom < 0n ? 1n : 0n));
}

function milli(value: number): number {
  if (typeof value !== "number" || !Number.isFinite(value) || Math.abs(value) > 1e10) {
    throw new RangeError(`kit: chart: a value must be finite and within +/-10,000,000,000, got ${value}`);
  }
  return Math.floor(value * 1000 + 0.5);
}

function tenths(value: number): string {
  const whole = floorDiv(value, 10);
  const rest = value - whole * 10;
  return rest === 0 ? `${whole}` : `${whole}.${rest}`;
}

function decimalText(value: number, div: number): string {
  const size = Math.abs(value);
  const rest = size % div;
  const fraction = `${rest}`.padStart(`${div}`.length - 1, "0").replace(/0+$/, "");
  return `${value < 0 ? "-" : ""}${(size - rest) / div}${rest === 0 ? "" : `.${fraction}`}`;
}

class Axis {
  readonly x0 = 48;
  readonly x1: number;
  readonly yBase: number;
  readonly plotW: number;
  readonly plotH: number;
  readonly min: number;
  readonly max: number;
  readonly step: number;
  readonly unit: readonly [div: number, suffix: string];
  readonly w: number;
  readonly h: number;

  constructor(low: number, high: number, w: number, h: number) {
    this.w = w;
    this.h = h;
    this.x1 = w - 12;
    this.yBase = h - 28;
    this.plotW = this.x1 - this.x0;
    this.plotH = this.yBase - 12;
    const lo = Math.min(0, low);
    const hi = Math.max(0, high) || (lo === 0 ? 1000 : 0);
    let step = 0;
    for (let k = 1; step === 0; k *= 10) {
      step = [1, 2, 5].map((base) => base * k).find((s) => Math.ceil(hi / s) - floorDiv(lo, s) <= 5) ?? 0;
    }
    this.step = step;
    this.min = floorDiv(lo, step) * step;
    this.max = Math.ceil(hi / step) * step;
    const most = Math.max(-this.min, this.max);
    this.unit = most >= 1e12 ? [1e12, "B"] : most >= 1e9 ? [1e9, "M"] : most >= 1e7 ? [1e6, "K"] : [1000, ""];
  }

  y(value: number): number {
    return this.yBase * 10 - scale(value - this.min, this.plotH * 10, this.max - this.min);
  }

  center(i: number, n: number): number {
    return this.x0 * 10 + floorDiv((2 * i + 1) * this.plotW * 10, 2 * n);
  }

  plot(categories: readonly string[], values: readonly (readonly number[])[], bars: Plot["bars"], lines: Plot["lines"]): Plot {
    const ticks = [];
    for (let v = this.min; v <= this.max; v += this.step) {
      const label = v === 0 ? "0" : decimalText(v, this.unit[0]) + this.unit[1];
      ticks.push({ y: tenths(this.y(v)), label, zero: v === 0 });
    }
    const n = categories.length;
    const every = Math.ceil(n / Math.max(2, floorDiv(this.plotW, 48)));
    return {
      w: this.w,
      h: this.h,
      x0: this.x0,
      x1: this.x1,
      labelY: this.h - 8,
      ticks,
      labels: categories.map((text, i) => ({ x: tenths(this.center(i, n)), text })).filter((_, i) => i % every === 0),
      bars,
      lines,
      rows: categories.map((name, i) => [name, ...values.map((of) => decimalText(of[i]!, 1000))]),
      empty: false,
    };
  }
}

function chartSize(width: number, height: number): readonly [number, number] {
  const w = width || 480;
  const h = height || 200;
  if (!(w >= 160 && w <= 2000 && h >= 100 && h <= 2000)) {
    throw new RangeError(`kit: chart: width must be 160 to 2000 and height 100 to 2000, got ${w} by ${h}`);
  }
  return [w, h];
}

function chartValues(categories: readonly string[], series: Series): number[][] {
  if (series.length > MAX_SERIES) {
    throw new RangeError(`kit: chart: at most ${MAX_SERIES} series, got ${series.length}`);
  }
  return series.map((one, j) => {
    const values = one.values ?? [];
    if (values.length !== categories.length) {
      throw new RangeError(`kit: chart: series ${j} has ${values.length} values for ${categories.length} categories`);
    }
    return values.map(milli);
  });
}

function tip(categories: readonly string[], series: Series, j: number, i: number, value: number): string {
  const text = `${categories[i]}: ${decimalText(value, 1000)}`;
  return series.length === 1 ? text : `${or(series[j]!.label, "")}, ${text}`;
}

export function barPlot(categories: readonly string[], series: Series, stacked: boolean, width: number, height: number): Plot {
  const [w, h] = chartSize(width, height);
  const values = chartValues(categories, series);
  const n = categories.length;
  const s = series.length;
  if (n === 0 || s === 0) return EMPTY;
  const negative = stacked ? values.flat().find((v) => v < 0) : undefined;
  if (negative !== undefined) {
    throw new RangeError(`kit: chart: a stacked bar chart takes no negative value, got ${decimalText(negative, 1000)}`);
  }
  const all = stacked ? categories.map((_, i) => values.reduce((sum, of) => sum + of[i]!, 0)) : values.flat();
  const axis = new Axis(Math.min(0, ...all), Math.max(0, ...all), w, h);
  const bars: Plot["bars"][number][] = [];
  const available = floorDiv(floorDiv(axis.plotW * 10, n) * 7, 10);
  for (let i = 0; i < n; i++) {
    const center = axis.center(i, n);
    if (stacked) {
      const bw = Math.min(240, available);
      const x = center - floorDiv(bw, 2);
      let base = 0;
      for (let j = 0; j < s; j++) {
        const v = values[j]![i]!;
        if (v === 0) continue;
        const top = axis.y(base + v);
        let size = axis.y(base) - top;
        if (base > 0 && size > 20) size -= 20; // a gap between the parts
        base += v;
        if (size <= 0) continue;
        bars.push({ series: j + 1, x: tenths(x), y: tenths(top), w: tenths(bw), h: tenths(size), tip: tip(categories, series, j, i, v) });
      }
      continue;
    }
    const bw = Math.max(10, Math.min(240, floorDiv(available - 20 * (s - 1), s)));
    const left = center - floorDiv(bw * s + 20 * (s - 1), 2);
    const y0 = axis.y(0);
    for (let j = 0; j < s; j++) {
      const v = values[j]![i]!;
      if (v === 0) continue;
      const x = left + j * (bw + 20);
      const y = v > 0 ? Math.min(axis.y(v), y0 - 10) : Math.max(axis.y(v), y0 + 10);
      const r = Math.min(40, floorDiv(bw, 2), Math.abs(y0 - y));
      const inner = tenths(v < 0 ? y - r : y + r);
      const [x1, x2, x3, x4] = [x, x + r, x + bw - r, x + bw].map(tenths);
      const [bottom, top] = [tenths(y0), tenths(y)];
      const d = `M${x1},${bottom}V${inner}Q${x1},${top} ${x2},${top}H${x3}Q${x4},${top} ${x4},${inner}V${bottom}Z`;
      bars.push({ series: j + 1, d, tip: tip(categories, series, j, i, v) });
    }
  }
  return axis.plot(categories, values, bars, []);
}

export function linePlot(categories: readonly string[], series: Series, area: boolean, width: number, height: number): Plot {
  const [w, h] = chartSize(width, height);
  const values = chartValues(categories, series);
  const n = categories.length;
  if (n === 0 || series.length === 0) return EMPTY;
  const axis = new Axis(Math.min(0, ...values.flat()), Math.max(0, ...values.flat()), w, h);
  const y0 = tenths(axis.y(0));
  const lines = values.map((of, j) => {
    const at = of.map((v, i) => ({ x: tenths(axis.center(i, n)), y: tenths(axis.y(v)), tip: tip(categories, series, j, i, v) }));
    const points = at.map(({ x, y }) => `${x},${y}`).join(" ");
    return {
      series: j + 1,
      ...(area ? { area: `${at[0]!.x},${y0} ${points} ${at[n - 1]!.x},${y0}` } : {}),
      points,
      dots: n <= 24 ? at : [],
    };
  });
  return axis.plot(categories, values, [], lines);
}

export interface Spark {
  readonly w: number;
  readonly h: number;
  readonly viewBox: string;
  readonly points: string;
  readonly lastX: string;
  readonly lastY: string;
}

export function sparkline(values: readonly number[], width: number, height: number): Spark {
  const w = width || 96;
  const h = height || 24;
  if (!(w >= 16 && w <= 2000 && h >= 8 && h <= 2000)) {
    throw new RangeError(`kit: sparkline: width must be 16 to 2000 and height 8 to 2000, got ${w} by ${h}`);
  }
  const all = values.map(milli);
  const lo = Math.min(...all);
  const hi = Math.max(...all);
  const n = all.length;
  const at = all.map((v, i) => [
    tenths(n > 1 ? 30 + floorDiv(i * (w - 6) * 10, n - 1) : w * 5),
    tenths(lo === hi ? h * 5 : (h - 3) * 10 - scale(v - lo, (h - 6) * 10, hi - lo)),
  ]);
  const last = at[n - 1]!;
  return { w, h, viewBox: `0 0 ${w} ${h}`, points: at.map((p) => p.join(",")).join(" "), lastX: last[0]!, lastY: last[1]! };
}

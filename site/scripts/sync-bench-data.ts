import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import path from "node:path";

const REPO_ROOT = path.resolve(import.meta.dir, "../..");
const TARVA_OUT_PATH = path.resolve(import.meta.dir, "../public/assets/bench-data.json");
const SERONI_DOCS_OUT_PATH = "/Users/andrewgraaff/Developer/flowcatalyst-docs/src/data/seroni-benchmarks.json";
const SERONI_WEB_OUT_PATH = "/Users/andrewgraaff/Developer/tarva-web/assets/seroni-benchmarks.json";
const LOGRES_SERONI_WEB_OUT_PATH = "/Users/andrewgraaff/Developer/logres-web/seroni/assets/seroni-benchmarks.json";

interface RawEndpoint {
  requests_per_sec: number;
  cold_requests_per_sec: number;
  p50_us: number;
  p99_us: number;
  peak_footprint_bytes: number;
  cpu_cores: number;
}

interface RawRound {
  startup_ms: number;
  idle_footprint_bytes: number;
  peak_footprint_bytes: number;
  endpoints: Record<string, RawEndpoint>;
}

interface RawApp {
  name: string;
  rounds: RawRound[];
}

function median(nums: number[]): number {
  const s = [...nums].sort((a, b) => a - b);
  const mid = Math.floor(s.length / 2);
  return s.length % 2 === 1 ? s[mid]! : (s[mid - 1]! + s[mid]!) / 2;
}

function fmtUs(us: number): string {
  if (us < 1000) return `${Math.round(us)} µs`;
  const ms = us / 1000;
  return ms >= 100 ? `${ms.toFixed(1)} ms` : `${ms.toFixed(2)} ms`;
}

function mb(bytes: number): number {
  return Math.max(1, Math.round(bytes / (1024 * 1024)));
}

interface CatalogEntry {
  id: string;
  aliases: readonly string[];
  name: string;
  short: string;
  family: string;
  badge: string;
  group: "tarva" | "laravel" | "seroni";
}

const CATALOG: readonly CatalogEntry[] = [
  {
    id: "tarva-default-jvm",
    aliases: ["tarva-default-jvm"],
    name: "Tarva Java (Default JVM)",
    short: "Tarva Java JVM",
    family: "tarva-jvm",
    badge: "Java 27 G1GC",
    group: "tarva",
  },
  {
    id: "tarva-native-pgo",
    aliases: ["tarva-native-pgo"],
    name: "Tarva Java (Native PGO)",
    short: "Tarva Native PGO",
    family: "tarva-native",
    badge: "GraalVM Native PGO",
    group: "tarva",
  },
  {
    id: "tarva-ts-bun",
    aliases: ["tarva-ts-bun-aot", "tarva-ts-bun"],
    name: "Tarva TS (Bun AOT, multi-core SO_REUSEPORT)",
    short: "Tarva TS Bun AOT",
    family: "tarva-ts",
    badge: "Bun 1.5 AOT",
    group: "tarva",
  },
  {
    id: "tarva-ts-node",
    aliases: ["tarva-ts-node"],
    name: "Tarva TS (Node uWebSockets.js, multi-core)",
    short: "Tarva TS Node",
    family: "tarva-ts-node",
    badge: "Node 24 uWS",
    group: "tarva",
  },
  {
    id: "laravel-rust",
    aliases: ["laravel-rust"],
    name: "Laravel Rust",
    short: "Laravel Rust",
    family: "laravel-rust",
    badge: "Rust 1.100",
    group: "laravel",
  },
  {
    id: "laravel-go",
    aliases: ["laravel-go"],
    name: "Laravel Go (GOGC=400)",
    short: "Laravel Go",
    family: "laravel-go",
    badge: "Go 1.27",
    group: "laravel",
  },
  {
    id: "seroni-java",
    aliases: ["seroni-java-iouring", "seroni-java"],
    name: "Seroni Java (Vert.x io_uring + VirtualConnectionPool)",
    short: "Seroni Java JVM",
    family: "seroni-java",
    badge: "Java 25 io_uring",
    group: "seroni",
  },
  {
    id: "seroni-java-native",
    aliases: ["seroni-java-native-pgo", "seroni-java-native"],
    name: "Seroni Java (GraalVM Native PGO)",
    short: "Seroni Native PGO",
    family: "seroni-java-native",
    badge: "GraalVM 25 PGO",
    group: "seroni",
  },
  {
    id: "seroni-go",
    aliases: ["seroni-go-heap", "seroni-go"],
    name: "Seroni Go (net/http + pgxpool, GOGC=400)",
    short: "Seroni Go",
    family: "seroni-go",
    badge: "Go 1.27",
    group: "seroni",
  },
  {
    id: "seroni-rust",
    aliases: ["seroni-rust"],
    name: "Seroni Rust (hyper + sqlx)",
    short: "Seroni Rust",
    family: "seroni-rust",
    badge: "Rust 1.100",
    group: "seroni",
  },
  {
    id: "seroni-ts-bun",
    aliases: ["seroni-ts-bun-aot", "seroni-ts-bun"],
    name: "Seroni TS (Bun AOT, multi-core SO_REUSEPORT)",
    short: "Seroni TS Bun AOT",
    family: "seroni-ts-bun",
    badge: "Bun 1.5 AOT",
    group: "seroni",
  },
  {
    id: "seroni-ts-node",
    aliases: ["seroni-ts-node"],
    name: "Seroni TS (Node uWebSockets.js, multi-core)",
    short: "Seroni TS Node",
    family: "seroni-ts-node",
    badge: "Node 24 uWS",
    group: "seroni",
  },
];

const ROUTE_IDS = ["text", "json", "echo", "post", "posts", "comment"] as const;

function extractTier(files: string[]) {
  const byName = new Map<string, RawApp>();
  for (const rel of files) {
    const abs = path.join(REPO_ROOT, rel);
    if (!existsSync(abs)) {
      throw new Error(`Missing benchmark result file: ${abs}`);
    }
    const parsed = JSON.parse(readFileSync(abs, "utf8")) as { apps: RawApp[] };
    for (const app of parsed.apps) {
      if (app.rounds && app.rounds.length > 0) {
        byName.set(app.name, app);
      }
    }
  }
  const allApps = [...byName.values()];

  return CATALOG.map((spec) => {
    const found = allApps.find((a) => spec.aliases.includes(a.name));
    if (!found || found.rounds.length === 0) {
      throw new Error(`Missing benchmark data for ${spec.id} in ${files.join(", ")}`);
    }
    const rounds = found.rounds;
    const metrics: Record<string, unknown> = {};
    for (const rid of ROUTE_IDS) {
      const eps = rounds.map((r) => r.endpoints[rid]!).filter(Boolean);
      metrics[rid] = {
        rps: Math.round(median(eps.map((e) => e.requests_per_sec))),
        cold: Math.round(median(eps.map((e) => e.cold_requests_per_sec))),
        p50: fmtUs(median(eps.map((e) => e.p50_us))),
        p99: fmtUs(median(eps.map((e) => e.p99_us))),
        memMb: mb(median(eps.map((e) => e.peak_footprint_bytes))),
        cores: Number(median(eps.map((e) => e.cpu_cores)).toFixed(1)),
      };
    }
    return {
      id: spec.id,
      name: spec.name,
      short: spec.short,
      family: spec.family,
      badge: spec.badge,
      group: spec.group,
      startupMs: Math.round(median(rounds.map((r) => r.startup_ms))),
      idleMb: mb(median(rounds.map((r) => r.idle_footprint_bytes))),
      peakMb: mb(median(rounds.map((r) => r.peak_footprint_bytes))),
      metrics,
    };
  });
}

const archs = [
  {
    id: "arm64",
    label: "ARM64 (Axion)",
    short: "ARM64",
    chip: "Google Axion ARM64 (Neoverse V2)",
    host: "GCP c4a-standard-16-lssd (Google Axion ARMv9 Neoverse V2, 16 physical cores, Local NVMe SSD, Ubuntu 24.04 ARM64) · App pinned to 1, 2, or 4 physical cores · wrk on CPUs 4–7 · PostgreSQL 18.7 (synchronous_commit=on, Local NVMe) on CPUs 8–12",
  },
  {
    id: "amd64",
    label: "x86_64 (Xeon)",
    short: "x86_64",
    chip: "Intel Xeon Sapphire Rapids (x86_64)",
    host: "GCP c3-standard-22-lssd (Intel Xeon Platinum 8481C Sapphire Rapids, 22 vCPUs, Local NVMe SSD, Ubuntu 24.04) · App pinned to 1, 2, or 4 vCPUs · wrk on CPUs 4–7 · PostgreSQL 18.7 (synchronous_commit=on, Local NVMe) on CPUs 8–12",
  },
];

const TYPESCRIPT_RUN_DATE = "2026-12-24";

const meta = {
  runDate: "2026-12-23",
  typescriptRunDate: TYPESCRIPT_RUN_DATE,
  host: archs[0]!.host,
  load: "wrk -t4 -c64 -d8s --latency after 10s warmup · HTTP_WORKERS=auto (SO_REUSEPORT) on TS · GOGC=400 GOMEMLIMIT=256MiB on Go · 0 errors across every reported run",
};

const tiers = [
  { id: "4", label: "4 CPUs", cpus: "0–3" },
  { id: "2", label: "2 CPUs", cpus: "0–1" },
  { id: "1", label: "1 CPU", cpus: "0" },
];

const routes = [
  { id: "post", label: "GET /api/posts/{id}", short: "1-Row PG Read", desc: "Single-row PostgreSQL 18 lookup by primary key, serialized to JSON" },
  { id: "posts", label: "GET /api/posts?page=N", short: "15-Row Paginated", desc: "Paginated 15-row PostgreSQL query with eager User + comments count" },
  { id: "comment", label: "POST /api/posts/{id}/comments", short: "PG Write Tx", desc: "Validated JSON body, DB exists check, insert comment + update post in one ACID transaction" },
  { id: "json", label: "GET /api/json", short: "Plain JSON", desc: "Small JSON payload, zero database calls" },
  { id: "text", label: "GET /api/text", short: "Plain Text", desc: "Plain text response, zero database calls" },
  { id: "echo", label: "GET /api/echo/{name}/{n}", short: "Route Params", desc: "Regex-constrained path parameters, zero database calls" },
];

/** The last full run, then the TypeScript apps measured after it (`run-gcp-ts.sh`), which replace theirs. */
function tierFiles(dir: string, cpus: number): string[] {
  const later = `bench/results/${dir}/typescript/linux-${cpus}cpu/results.json`;
  const full = `bench/results/${dir}/linux-${cpus}cpu/results.json`;
  return existsSync(path.join(REPO_ROOT, later)) ? [full, later] : [full];
}

const byArch = {
  arm64: {
    "4": extractTier(tierFiles("gcp-linux-arm64-nvme", 4)),
    "2": extractTier(tierFiles("gcp-linux-arm64-nvme", 2)),
    "1": extractTier(tierFiles("gcp-linux-arm64-nvme", 1)),
  },
  amd64: {
    "4": extractTier(tierFiles("gcp-linux-nvme", 4)),
    "2": extractTier(tierFiles("gcp-linux-nvme", 2)),
    "1": extractTier(tierFiles("gcp-linux-nvme", 1)),
  },
};

const defaultArch = "arm64";
const byTier = byArch[defaultArch];

const fullDataset = { meta, defaultArch, archs, tiers, routes, byArch, byTier };
writeFileSync(TARVA_OUT_PATH, JSON.stringify(fullDataset, null, 2) + "\n");
console.log("Wrote Tarva + Laravel + Seroni ARM64 + x86_64 Linux NVMe dataset ->", TARVA_OUT_PATH);

const seroniByArch = {
  arm64: {
    "4": byArch.arm64["4"].filter((a) => a.group === "seroni"),
    "2": byArch.arm64["2"].filter((a) => a.group === "seroni"),
    "1": byArch.arm64["1"].filter((a) => a.group === "seroni"),
  },
  amd64: {
    "4": byArch.amd64["4"].filter((a) => a.group === "seroni"),
    "2": byArch.amd64["2"].filter((a) => a.group === "seroni"),
    "1": byArch.amd64["1"].filter((a) => a.group === "seroni"),
  },
};

// `--seroni-typescript` changes only Seroni's TypeScript apps in the other repositories' data, and keeps the rest.
if (process.argv.includes("--seroni-typescript")) {
  for (const outPath of [SERONI_DOCS_OUT_PATH, SERONI_WEB_OUT_PATH, LOGRES_SERONI_WEB_OUT_PATH]) {
    const data = JSON.parse(readFileSync(outPath, "utf8"));
    for (const arch of ["arm64", "amd64"] as const) {
      for (const tier of ["4", "2", "1"] as const) {
        data.byArch[arch][tier] = data.byArch[arch][tier].map(
          (app: { id: string }) =>
            (app.id.startsWith("seroni-ts-") && seroniByArch[arch][tier].find((a) => a.id === app.id)) || app,
        );
      }
    }
    data.byTier = data.byArch[data.defaultArch];
    data.meta.typescriptRunDate = TYPESCRIPT_RUN_DATE;
    writeFileSync(outPath, JSON.stringify(data, null, 2) + "\n");
    console.log("Updated Seroni TypeScript ->", outPath);
  }
}

const seroniOnlyDataset = {
  meta,
  defaultArch,
  archs,
  tiers,
  routes,
  byArch: seroniByArch,
  byTier: seroniByArch[defaultArch],
};

// `--tarva-only` updates this site and leaves the Seroni data in the other repositories alone.
const seroniOutPaths = ["--tarva-only", "--seroni-typescript"].some((flag) => process.argv.includes(flag))
  ? []
  : [SERONI_DOCS_OUT_PATH, SERONI_WEB_OUT_PATH, LOGRES_SERONI_WEB_OUT_PATH];
for (const outPath of seroniOutPaths) {
  mkdirSync(path.dirname(outPath), { recursive: true });
  writeFileSync(outPath, JSON.stringify(seroniOnlyDataset, null, 2) + "\n");
  console.log("Wrote Seroni-only Linux NVMe dataset ->", outPath);
}

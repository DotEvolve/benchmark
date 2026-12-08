# Web & API Plan — Scheduled Runs & Strict Validation (`benchmark.dotevolve.net`)

**Web Repository:** `DotEvolve/benchmark.dotevolve.net` (`https://benchmark.dotevolve.net` / `https://benchmark-dev.dotevolve.net`)  
**Companion Android Plan:** [`docs/SCHEDULED_RUNS_MIGRATION_PLAN.md`](SCHEDULED_RUNS_MIGRATION_PLAN.md)  
**Deployment Rule:** Deploy these backend/API changes to `benchmark-dev.dotevolve.net` and `benchmark.dotevolve.net` **before** releasing the updated Android app.

---

## 1. API Contract Changes (`POST /api/v1/benchmarks`)

### 1.1 `runType` Acceptance
- Update request schema validation (Zod / TypeScript validator) for `runType`:
  - **Accept:** `"full"` (manual foreground run) and `"scheduled"` (background scheduled run).
  - **Reject (`400 Bad Request`):** `"legacy"` or any unknown `runType` value (or optionally accept `"legacy"` with `400` since Android will no longer send it and missing timings will fail validation anyway).

### 1.2 Strict Completeness Validation (Reject Missing/Zero Parameters)
Enforce server-side validation matching Android's pre-upload check so incomplete runs are never stored in D1:
- **Required non-empty strings:** `clientRunId` (UUID), `clientDeviceId` (recommended/required), `runType` (`"full"` | `"scheduled"`), `deviceModel`, `androidVersion`, `architecture`, `benchmarkVersion` (`"2.0.0"`).
- **Optional non-empty strings (trimmed, nullable in D1):** `deviceManufacturer`, `deviceBrand`.
- **Required positive integers (`> 0`):**
  - `cpuCores` (`1..256`)
  - `totalMemory` (`> 0`)
  - `clientTimestampMs` (`> 0`)
  - All **9 active benchmark timings** (`> 0` nanoseconds):
    - `sha1TotalTime` (SHA-512)
    - `md5TotalTime`
    - `aesTotalTime`
    - `loopOverheadTime`
    - `matrixMultiplicationTime`
    - `sortingTime`
    - `compressionTime`
    - `memoryBandwidthTime`
    - `multiThreadedTime`
- **Backward-compatible zero field:**
  - `rsaTotalTime`: integer `>= 0` (currently always `0` from Android v2.0.0).
- **Required bounded integers (`0..100`):**
  - `overallScore`, `cryptoScore`, `computationalScore`, `memoryScore`, `efficiencyScore`, `stabilityScore`, `multiThreadingScore`.
- Return `400 Bad Request` with a clear `{ "error": "...", "field": "..." }` JSON body on validation failure.

---

## 2. Cloudflare D1 Database & Query Behavior

### 2.1 Existing D1 Schema Compatibility
- No breaking column renames needed (`run_type` column already exists in D1).
- Ensure any index on `(run_type, ...)` supports `IN ('full', 'scheduled')` or explicit `run_type = 'full'` / `run_type = 'scheduled'`.

### 2.2 Leaderboard vs. Personal History & Trends Decisions
Decide how `"scheduled"` runs appear across `benchmark.dotevolve.net` views:

1. **Public Leaderboard (`/`, `/leaderboard`, device rankings):**
   - **Recommended Option A:** Include both `"full"` and `"scheduled"` runs in device averages / rankings (since both run the exact same 9-test `v2.0.0` suite), **OR** deduplicate/aggregate by `client_device_id` so a single device running 4×/day does not flood the "Recent Runs" feed.
   - **Option B:** Show only `"full"` (manual) runs on the public "Recent Runs" stream, while still aggregating `"scheduled"` runs into device-level stats and `/my-runs`.
   - **Important:** Because scheduled runs will happen **3–4×/day per active install**, **do not let raw unaggregated scheduled runs spam the public "Recent Runs" list** — filter recent public feed to `run_type = 'full'` (or group by device / add a filter toggle), while keeping `"scheduled"` visible in `/my-runs?id=<clientDeviceId>` and `/run/<id>`.
2. **My Runs (`/my-runs?id=<clientDeviceId>`):**
   - Show both `"full"` and `"scheduled"` runs with a subtle **`Manual`** vs **`Scheduled`** badge.
   - Great value-add: plot score trends over time from daily/6-hour scheduled runs to highlight thermal throttling or OS update regressions!
3. **Single Run Detail (`/run/<id>`):**
   - Works identically for both `"full"` and `"scheduled"` runs; display run type badge (`Manual` / `Scheduled`).
4. **D1 Cleanup of Old `"legacy"` Rows (if any exist):**
   - Run a one-off D1 migration/cleanup if any historical `run_type = 'legacy'` rows exist so global stats aren't skewed by old `50`-fallback scores.

---

## 3. Rate Limiting & Abuse Protection (3–4×/day Scheduled Traffic)

With scheduled runs **enabled by default at 3–4×/day per user**, request volume to `POST /api/v1/benchmarks` will increase substantially compared to manual-only runs:
- **Per-`clientDeviceId` rate limit:** Allow e.g. up to `8–12` scheduled submissions per `clientDeviceId` per 24h (generous headroom for 4×/day + retries), returning `429 Too Many Requests` if exceeded (Android treats `429` as transient backoff).
- **IP-based rate limit:** Ensure NAT'd mobile carrier IPs aren't overly throttled across distinct `clientDeviceId`s.
- **App Check verification:** Verify how `X-Firebase-AppCheck` behaves for background Play Integrity tokens and ensure `benchmark-dev.dotevolve.net` supports debug App Check tokens / dev testing.
- **D1 write budget:** Cloudflare D1 free tier allows `100,000` row writes/day — monitor daily write counts once default-on scheduled runs roll out to the user base.

---

## 4. Verification Checklist for `benchmark.dotevolve.net`

1. `POST /api/v1/benchmarks` with `runType: "scheduled"` and all 9 timings `> 0` returns `201 Created` (and `200 OK` on idempotent `clientRunId` replay).
2. `POST /api/v1/benchmarks` with `runType: "legacy"` or any timing `== 0` (except `rsaTotalTime`) returns `400 Bad Request`.
3. `/run/<id>` and `/my-runs?id=<clientDeviceId>` render `"scheduled"` runs cleanly with a `"Scheduled"` badge.
4. Public leaderboard / recent runs feed handles 3–4×/day scheduled volume without spamming the feed or inflating one device's weight unfairly.

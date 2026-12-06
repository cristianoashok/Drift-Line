# Steadfast Shared Core Specification (`SPEC.md`)

All platforms (`android:shared-kotlin`, `android:app`, `android:wear`, `windows`) MUST adhere to this specification so blocking, unlock delays, and risk escalation behave identically everywhere.

---

## 1. Domain Blocklist & DNS Filtering

### 1.1 Blocklist Format (`domains.txt.gz`)
- UTF-8, newline-separated (`\n`), lowercase, sorted, deduplicated domains with **no** wildcards, IP prefixes, or comments.
- Minimal covering set (**compaction**): if `example.com` is in the set, `sub.example.com` is omitted because matching is **suffix-based** (`host == d || host.endsWith("." + d)`).
- Ships gzip-compressed (`domains.txt.gz`) inside Android `assets/` and Windows service resources.

### 1.2 Upstream DNS & SafeSearch Enforcement
- **Primary local check:** Query domain against the compacted blocklist. If matched → return `NXDOMAIN` (or `0.0.0.0` / `::` depending on record type).
- **Encrypted-DNS bypass prevention:** Known DoH/DoT resolvers (`dns.google`, `cloudflare-dns.com`, `mozilla.cloudflare-dns.com`, `dns.quad9.net`, `doh.opendns.com`, `dns.adguard-dns.com`, etc.) are included in the blocklist so browsers cannot silently bypass the local filter.
- **Forced SafeSearch / Restricted Mode:**
  - `www.google.com` (and country TLDs if configured) → CNAME/A resolution mapped to `forcesafesearch.google.com` (`216.239.38.120`).
  - `www.bing.com` → mapped to `strict.bing.com` (`204.79.197.220`).
  - `duckduckgo.com` → mapped to `safe.duckduckgo.com`.
  - `www.youtube.com`, `m.youtube.com`, `youtubei.googleapis.com` → mapped to `restrict.youtube.com` (`216.239.38.120`) when strict mode or Elevated+ risk is active.
- **Upstream resolver:** All non-blocked queries forward over UDP/TCP to **Cloudflare Family (`1.1.1.3` / `1.0.0.3`)** (blocks malware + adult content). **Never** fall back to ISP DNS or `8.8.8.8`/`1.1.1.1`; if `1.1.1.3` is unreachable, fail closed (`SERVFAIL`).

---

## 2. Tamper-Resistant 48-Hour Delayed Unlock State Machine

### 2.1 Core Rule
- **Stricter changes apply immediately:** enabling blocking, adding domains to `extra-blocklist.txt`, increasing delay duration (e.g., 48h → 72h), or turning on Strict Mode takes effect at once.
- **Looser changes require the unlock window:** stopping the blocker, uninstalling/disabling admin, removing a blocked domain, adding an allowlist entry, or shortening the delay duration is **only permitted** while state == `UNLOCK_WINDOW_OPEN`.

### 2.2 States
- `LOCKED`: Normal protected state. No loosening allowed.
- `COUNTDOWN`: User requested unlock. Waiting for `delayMillis` (default: `48 * 3600 * 1000` ms = 48h) of **trusted elapsed time**. User can cancel at any time to return immediately to `LOCKED`.
- `UNLOCK_WINDOW_OPEN`: Countdown completed. Remains open for `windowMillis` (default: `15 * 60 * 1000` ms = 15 min) of trusted elapsed time, after which it automatically transitions back to `LOCKED`.

### 2.3 Trusted Clock Anti-Tamper
To defeat rolling the system wall clock forward (`Date` / `System.currentTimeMillis()`):
- Every tick / check receives `(wallClockMs, monotonicUptimeMs, networkTimeMs?)`.
- **Trusted elapsed delta** between two observations `(prev, curr)`:
  1. If `monotonicUptimeMs >= prev.monotonicUptimeMs` (device did not reboot), `trustedDelta = curr.monotonicUptimeMs - prev.monotonicUptimeMs`. (Wall clock jumps are ignored!)
  2. If `monotonicUptimeMs < prev.monotonicUptimeMs` (device rebooted):
     - If **both** `prev.networkTimeMs` and `curr.networkTimeMs` are available and `curr.networkTimeMs > prev.networkTimeMs`, `trustedDelta = curr.networkTimeMs - prev.networkTimeMs`.
     - Otherwise (rebooted offline without verified NTP time), `trustedDelta = 0` for the unverified reboot gap — the countdown simply pauses until online or resumes counting uptime from 0, never advancing from forged wall-clock jumps.
- Note: An active **High/Critical Risk** state from the Risk Engine can **pause** or **extend** an active countdown if `autoTightenOnHighRisk` is enabled (strictening is always allowed immediately).

---

## 3. Unified Risk Engine (`shared/config/risk-thresholds.json`)

Signals are combined into a score `0..100`:
- **Sleep deficit (Health Connect):** `< 6.0h` (+25), `6.0–7.0h` (+12).
- **Streak Danger Zone:** Days `7–14` of clean streak (+20), Days `15–21` (+10).
- **Late-night / High-risk window:** `22:00–02:00` local time (+15).
- **Watch physiological spike (while sedentary, NOT in an active exercise session):** HR elevated ≥ 15% above 7-day resting baseline AND HRV depressed ≥ 20% (+25).
- **Recent craving logged (last 3 hours):** (+15).
- **Skipped/delayed meal window (sugar-craving protection):** > 5.5 waking hours since last balanced meal check-in (+10).

### Risk Tiers
- `0–24`: **LOW** — Normal filtering.
- `25–49`: **ELEVATED** — Watch nudge / meal check-in prompt; YouTube Restricted Mode enabled.
- `50–74`: **HIGH** — Pause food-delivery apps (if Accessibility guard enabled), extend active unlock countdown or block unlock requests, alert user on watch & phone.
- `75–100`: **CRITICAL** — Urge-surfing intervention prompt on watch & phone, full strict blocking + delivery app lock + optional accountability alert (when configured).

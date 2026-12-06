# Steadfast — Cross-Platform Habit, Fitness & Blocker System

Everything for this project lives inside this folder. Deleting this folder removes all project notes, configuration, and code.

## Architecture

1. **`shared/`** — Single source of truth across Android, Wear OS, and Windows:
   - `blocklist/build_blocklist.py`: Merges HaGeZi NSFW + StevenBlack porn blocklists, encrypted DNS (DoH/DoT) bypass domains, and `extra-blocklist.txt` into a single gzipped domain list (`domains.txt.gz`).
   - `unlock/unlock_spec_vectors.json`: Cross-language test vectors (11+ cases) for the tamper-resistant **48-hour delayed unlock** state machine using a trusted monotonic clock (resists system-clock roll-forward).
   - `config/risk-thresholds.json`: Shared risk scoring rules (sleep deficit, sedentary HR/HRV spike, late-night hours, days 7–14 high-risk streak window).

2. **`android/`** — Gradle multi-module project:
   - `:shared-kotlin`: Pure Kotlin implementation of `UnlockStateMachine`, `DomainMatcher`, and `RiskEngine` (verified against `unlock_spec_vectors.json`).
   - `:app` (**Phone Hub** — built first):
     - **Health Connect** reader: sleep duration/efficiency, steps, exercise sessions (auto-splits workout HR vs. resting HR), and HRV when synced by Samsung Health.
     - **Craving & Meal/Urge Log**: One-tap logging for Porn, Sugar, or Junk/Delivery cravings, intensity (1–5), trigger context, and balanced-meal check-ins.
     - **Risk Engine**: Combines sleep, streak day (flagging days 7–14), time of day, and live watch signals into Low / Elevated / High / Critical risk tiers.
     - **Gemini AI Coach**: Sends anonymized weekly/daily *summaries* (never raw sensitive logs unless you opt in via checkboxes) to the Gemini API—plus a **"Send to AI" Share** export for free ChatGPT/Claude.
     - **Android Porn & Delivery Guard**: Local `VpnService` DNS filter (blocking merged adult + DoH domains, forwarding to Cloudflare Family `1.1.1.3` with zero unfiltered fallback, forcing SafeSearch) + optional Device Admin & Accessibility guard to pause food-delivery apps during high-risk hours.
   - `:wear` (**Galaxy Watch 7 Wear OS App** — scaffolded and ready for watch-phase expansion):
     - One-tap **Craving Button** + 90-second **Urge Surfing** breathing/grounding timer.
     - **Samsung Health Sensor SDK** integration hooks (HR, IBI/HRV, skin temp, accelerometer) + Wear Data Layer sync to phone.

3. **`windows/`** — C# (.NET 10) Windows Blocker scaffold (shared unlock & DNS filter core):
   - Windows `SYSTEM` service enforcing local DNS filtering + Cloudflare `1.1.1.3` + browser policies (disables DoH & Incognito/InPrivate) + tray countdown UI.

## Quick Start & Commands

### 1. Build the Full Blocklist (~115k domains)
The repo currently ships an offline seed (`domains.txt.gz` with DoH bypass domains). When online, run:
```powershell
python shared/blocklist/build_blocklist.py
Copy-Item shared/blocklist/domains.txt.gz android/app/src/main/assets/domains.txt.gz -Force
```

### 2. Run Shared Core & Windows Tests
```powershell
python shared/blocklist/test_blocklist.py
python shared/unlock/verify_unlock.py
dotnet run --project windows/Steadfast.Core.Tests/Steadfast.Core.Tests.csproj
dotnet build windows/Steadfast.Service/Steadfast.Service.csproj
```

### 3. Open & Build Android Phone + Watch Apps
Open `android/` in Android Studio (AGP `9.4.1`, Kotlin `2.2.10`, `compileSdk 35`, `minSdk 28`).
Run unit tests or build APK:
```powershell
gradle -p android :shared-kotlin:test
gradle -p android :app:assembleDebug
```

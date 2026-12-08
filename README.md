<p align="center">
  <img src="docs/assets/brand/gyst-play-feature-1024x500.png" alt="Gyst — Your money, without the noise." width="820" />
</p>

<h1 align="center">Gyst — Offline-First Personal Finance</h1>

<p align="center">
  <strong>Your money, without the noise.</strong><br />
  Real monthly cycles, spending pace, credit card limit radar, 12-month cash-flow forecast, BYOK Open Finance, and a native MCP server for AI assistants — built with Kotlin Multiplatform &amp; Compose.
</p>

<p align="center">
  <a href="https://gyst.samluiz.com">Website</a> ·
  <a href="https://github.com/samluiz/gyst/releases/latest">Latest Releases</a> ·
  <a href="docs/play-store-release-guide.md">Play Store Guide</a> ·
  <a href="docs/legal/privacy-policy.html">Privacy Policy</a>
</p>

---

## Highlights

- **100% Local SQLite (`Long` cents):** Offline-first by default, with optional Google Drive backup/sync between Android and Desktop.
- **Real Financial Reality:** Custom payday cycles, real inflows (`income_entry`) with planned budget fallback, credit card closing/due dates, **Card Limit Radar**, and **Open-Bill Partials** with automatic Open Finance reconciliation.
- **12-Month Horizon & Replanning:** Subscriptions, installment plans, fixed vs. realistic variable-cap projection, and an interactive **mid-month what-if simulator** (1x–12x purchases, spend cuts, extra income).
- **BYOK Open Finance & Offline Imports:** Pluggy Open Finance sync using your own credentials, offline CSV/OFX/QFX statement importer with merchant learning, opt-in local Android notification detection, and optional BYOK AI Advisor / Image Import.
- **Desktop-Native Dashboard:** 2-column dashboard layout, retractible sidebar (`1280×840` default), universal **Linux AppImage** (Fedora / Ubuntu / Arch / Gear Lever ready), and Windows MSI/portable builds.
- **Native MCP Server (`:mcpServer`):** 16 structured financial tools (9 read + 7 guarded write with `dryRun` & `--read-only`) over **Stdio** or **Streamable HTTP** (`--http`, Bearer token auth) so Gemini CLI, Claude Desktop, Cursor, and remote agents can read and plan with Gyst safely.

---

## Module Structure

- **`shared/`** — Kotlin Multiplatform core (`domain`, `data`/SQLDelight, `presentation`/`MainStore`, shared Compose UI, themes, and i18n `pt-BR` / `en`).
- **`androidApp/`** — Android host app with Material You adaptive/monochrome icons, Android 12+ splash, branded notifications, and a dedicated Play Store `playRelease` `.aab` build type.
- **`desktopApp/`** — Desktop JVM host app (Linux AppImage, Windows MSI/ZIP, macOS DMG).
- **`mcpServer/`** — Standalone JVM Model Context Protocol server (`Stdio` + `Streamable HTTP`) reusing `:shared` repositories and use cases directly.
- **`docs/`** — Editorial landing page (`gyst.samluiz.com`), Horizon Area `G` brand assets, legal policies, and architecture docs.

---

## Build & Test Commands

```bash
# Compile shared desktop code (fast smoke check)
bash ./gradlew :shared:compileKotlinDesktop

# Run shared unit tests + headless E2E financial & visual audit
bash ./gradlew :shared:desktopTest

# Run desktop app locally
bash ./gradlew :desktopApp:run

# Test & package MCP server (Stdio + Streamable HTTP)
bash ./gradlew :mcpServer:test :mcpServer:installDist

# Build Android APK (direct) and Google Play AAB (playRelease)
bash ./gradlew :androidApp:assembleRelease :androidApp:bundlePlayRelease -Papp.version=v3.16.0
```

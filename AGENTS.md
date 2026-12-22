# Repository Guidelines

## Project Structure & Module Organization
- `shared/`: main Kotlin Multiplatform logic.
  - `src/commonMain/`: domain, data, presentation, and shared Compose UI.
  - `src/commonTest/`: domain/use-case tests.
  - `src/commonMain/sqldelight/`: SQLDelight schema and migrations (e.g., `finance.sq`, `2.sqm`).
- `androidApp/`: Android host app (`MainActivity`, platform DI/driver setup).
- `desktopApp/`: Desktop JVM host app entrypoint.
- `iosApp/`: iOS host scaffold (not primary target yet).
- Root Gradle files: `build.gradle.kts`, `settings.gradle.kts`, `gradle/libs.versions.toml`.

## Build, Test, and Development Commands
- `./gradlew :shared:compileKotlinDesktop`  
  Compiles shared code quickly (best smoke check).
- `./gradlew :desktopApp:run`  
  Runs desktop app.
- `./gradlew :androidApp:installDebug`  
  Installs Android debug build on connected device/emulator.
- `./gradlew :shared:desktopTest`  
  Runs shared tests without requiring Android SDK test tasks.
- `./gradlew :androidApp:assembleRelease -Papp.version=v1.2.3`  
  Builds Android release artifact with tag-style version.

## Coding Style & Naming Conventions
- Language: Kotlin (KMP + Compose). Use 4-space indentation.
- Keep architecture boundaries clear: `domain` (pure), `data` (repos/drivers), `presentation` (store/state/UI events).
- Names:
  - Types/objects: `PascalCase`
  - functions/properties: `camelCase`
  - constants: `UPPER_SNAKE_CASE`
- Money values must remain `Long` cents (never floating-point).
- **Financial cycle dates:** Never hardcode calendar month boundaries (`LocalDate(ym.year, ym.month, 1)` or `YearMonth.fromDate(...)`) in financial, sync, reminder, or forecast logic — always use `FinancialCycle.bounds(...)` and `FinancialCycle.cycleMonthForDate(...)`.
- **External sync 3-state contract (Pluggy / Google Drive):** Every synced entity must handle and test all 3 states: (1) created/updated → persist while preserving user manual overrides; (2) disappeared or zeroed on a **successful** upstream fetch → prune/deactivate local record; (3) upstream error/partial failure (HTTP 5xx/timeout) → preserve cached local state without wiping anything.
- Prefer small, focused composables and immutable UI state.
- Do not use shortcuts that bypass established architecture, even temporarily. If a change seems to require duplicated logic, hardcoded localization, provider-specific branching in UI, or another workaround, improve the abstraction first. Treat a perceived need for a shortcut as a signal of an architectural gap, and ask for guidance when the correct design materially changes scope.

## Testing Guidelines
- Framework: `kotlin.test` with coroutine test utilities.
- Put tests under `shared/src/commonTest/kotlin/...`.
- Test naming: behavior-focused (e.g., `forecastShowsFreedCashAfterCommitmentEnds`).
- Cover business rules (validation, rollover, forecast, guards) before UI details.
- CI workflows:
  - `CI/CD Quality Gate` on pushes to `main`
  - `CI/CD Release Android` (manual dispatch with `tag`)
  - `CI/CD Release Windows` (manual dispatch with `tag`)

### Self-Audit & Headless Visual Verification
Before shipping financial, sync, forecast, or UI changes, agents must run the automated E2E audit and visually inspect both the generated Markdown scorecard and headless mobile screenshots (`412dp` width):

- **CI-safe synthetic fixture run (runs automatically in `:shared:desktopTest`):**
  ```bash
  bash ./gradlew :shared:desktopTest --rerun-tasks --tests "com.samluiz.gyst.app.GystEndToEndVisualAuditTest"
  ```
  Outputs:
  - Report: `shared/build/reports/gyst-audit/audit-report.md`
  - Mobile PNG screenshots (`obsidian_brass` dark + `paper_editorial` light): `shared/build/reports/gyst-audit/screenshots/`
- **Local real Pluggy replay run (NEVER commit dumps or personal outputs to git):**
  ```bash
  bash ./gradlew :shared:desktopTest --rerun-tasks --tests "com.samluiz.gyst.app.GystEndToEndVisualAuditTest" \
    -Dgyst.audit.pluggyDump=/path/to/local/pluggy_dump.json \
    -Dgyst.audit.outputDir=/path/to/local/audit-output
  ```
- **What the harness verifies (`FinancialAuditHarness` + `GystEndToEndVisualAuditTest`):**
  - Replays the real `PluggyOpenFinanceClient` → `DefaultOpenFinanceSyncService` → in-memory SQLite (`GystDatabase`) → `MainStore` → `GoogleSheetsSnapshotBuilder` → `AdvisorPromptBuilder` → Compose `ImageComposeScene` mobile rendering.
  - Enforces 12 financial invariants (zero invoice/RDB/adjustment noise, no auto-reserve double counting, full-cycle ledger sum parity, `forecast[+1]` vs `MonthlySummary[+1]` parity, refund exclusion from future income, zero cleaner-truncated titles, zero duplicate rounded or ghost completed installments, Sheets card bill parity, future projected `Prevista` bills, Advisor XML alignment, outlier-resistant variable baseline, error-free sync).
  - Always read `audit-report.md` and inspect the rendered PNGs for layout truncation, spacing defects, chart issues, or numeric discrepancies before finalizing changes.
- **Release dispatch rule:** When releasing after a full local quality gate has passed, dispatch `ci-cd-release.yml` on the tag ref (`--ref vX.Y.Z`) with `-f skip_quality_gate=true` so CI does not redundantly re-run the quality gate.

## Commit & Pull Request Guidelines
- No established commit history yet; use Conventional Commits:
  - `feat: ...`, `fix: ...`, `refactor: ...`, `test: ...`, `docs: ...`.
- PRs should include:
  - concise summary
  - affected modules/files
  - test/compile commands executed
  - screenshots or short video for UI changes.

## Security & Configuration Tips
- App is offline-first; avoid introducing external data sync by default.
- Do not commit secrets, keystores, or machine-specific SDK paths.
- For Android local setup, keep SDK path in `local.properties` only.
- Never commit `google-services.json` or release keystore files.
- GitHub Actions secrets expected for releases:
  - `GOOGLE_SERVICES_JSON_B64`
  - `GYST_KEYSTORE_B64`
  - `GYST_KEYSTORE_PASSWORD`
  - `GYST_KEY_ALIAS`
  - `GYST_KEY_PASSWORD`
- If a secret file is ever committed, rotate credentials and rewrite history before release.

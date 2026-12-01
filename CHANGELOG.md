# Changelog

All notable changes are documented here. Versions follow Semantic Versioning.

## [2.3.0] - 2026-12-01

### Fixed

- Migrated Pluggy transactions sync from deprecated `GET /transactions` (`HTTP 410`) to `GET /v2/transactions` with cursor pagination (`next`, `dateFrom`, `dateTo`), enabling full historical pulls across all connected banks.

### Added

- **Dual App Mode (`Manual` vs `Open Finance`):** choose whether Gyst runs manually or in **Open Finance-centered mode** as your single source of truth for real-world transactions while keeping Planning, 12M Forecast, What-If Replan, AI Advisor, and Google Sheets focused on analysis and forecasting.
- **Bank-grade consistency engine:** ignores `PENDING` authorizations, automatically detects & excludes paired internal transfers across your own connected banks (`±2 days`, same amount), reconciles matching `DUE` subscriptions/installments (`DUE` → `PAID`) to prevent double-counting, expands card-posting deduplication to `±3 days`, and disables synthetic recurring-expense materialization while in Open Finance mode.
- **Pull full history** and **Replace history from Open Finance** (clean rebuild preserving categories, credit cards, subscriptions, and installments) actions, plus a live Open Finance strip on `Summary` and streamlined sync controls on `Expenses`.

## [2.2.0] - 2026-12-01

### Added

- **Open Finance BYOK (Meu Pluggy):** connect personal Brazilian bank accounts and credit cards directly from the app using your own Pluggy `Client ID`, `Client Secret` (stored exclusively in hardware/OS encrypted local secret storage, never backed up to Drive), and `Item ID`s.
- Automatic account discovery (`BANK` and `CREDIT`) with per-account enable toggles and 1-tap linking of credit card accounts to Gyst `CreditCard` entries.
- **Import directly without review** toggle (auto-imports new expenses and inflows while skipping `externalId` duplicates, heuristic duplicates, and credit-card bill-payment noise) alongside manual review mode.
- **Keep updated in real time** toggle that syncs automatically on app launch, Android foreground resume, and every 3 minutes while open (and triggers Google Sheets auto-sync when enabled).
- SQLDelight schema v10 (`9.sqm`) adding `open_finance_imported_tx` for idempotent cross-device deduplication.

## [2.1.3] - 2026-12-01

### Fixed

- Fixed `#ERROR!` in multi-argument Google Sheets formulas (`Poupança (%)` in `Resumo`, `% Histórico` in `Categorias`, and `Total Ativos` `SUMIF` in `Compromissos`) by detecting the target spreadsheet's `properties.locale` and emitting `;` argument separators on comma-decimal locales (`pt_BR`, `de_DE`, `fr_FR`, etc.) and `,` on dot-decimal locales (`en_US`, etc.).

## [2.1.2] - 2026-12-01

### Fixed

- Fixed HTTP 400 error when updating Google Sheets (`Não foi possível atualizar a planilha`) caused by `fontFamily` and `fontSize` inside `addConditionalFormatRule` text formats (disallowed by Google Sheets API v4).
- Made the `Resumo` savings-rate conditional formatting threshold locale-independent (`20%`) and moved the summary chart anchor below the frozen header rows (`H8`).
- Decoupled core spreadsheet data/styling updates from optional visual enhancements (conditional rules and charts) so data always syncs reliably, and added structured API error message logging.

## [2.1.1] - 2026-12-01

### Fixed

- Fixed `#ERROR!` in the Google Sheets `Poupança (%)` column on `pt_BR` spreadsheets by writing cells through `updateCells` with locale-independent canonical `formulaValue` and native Sheets serial dates (`dd/mm/yyyy` and `mmm/yyyy`).
- Fixed completed installments (`endYearMonth < currentMonth`) showing as `Ativo` in `Compromissos` (now classified as `Concluído`, `Futuro`, `Ativo`, or `Cancelado`) and omitted empty zero-only months from `Resumo`.

### Changed

- Upgraded the Google Sheets live mirror to a designed 5-tab layout (`Resumo`, `Lançamentos`, `Categorias`, `Compromissos`, `Projeção 12M`) featuring an executive KPI header, zebra striping, hidden gridlines, color-coded tabs, auto-filter on `Lançamentos`, conditional formatting badges/balances, total rows, and 3 embedded native charts (while preserving user-created custom tabs).

## [2.1.0] - 2026-12-01

### Added

- **Google Sheets Live Mirror (`drive.file` + Sheets API v4):** creates and maintains a 4-tab spreadsheet in Google Drive with full historical data (`Resumo`/`Summary`, `Lançamentos`/`Transactions`, `Compromissos`/`Commitments`, and `Projeção 12M`/`Forecast 12M`), native BRL formatting, savings-rate formulas, and frozen headers while leaving user-created custom tabs untouched.
- Optional **Update on Drive sync** toggle and 1-tap **Open sheet** link in `Profile`.

## [2.0.0] - 2026-12-01

### Added

- Collapsible **What-If / Mid-Month Replan** simulator in `Planning` to test unexpected expenses (1x–12x), monthly cuts, and extra income with instant impact on current-month free cash, daily safe-to-spend pace, and the 6-month forecast.
- Local **CSV export** for current-month expenses and inflows on Android (system share sheet) and Desktop (file save dialog).
- Responsive Desktop layout with left `NavigationRail` and centered max-width content on wide viewports (`>= 840dp`).
- AI Provider (BYOK) configuration shortcut in `Profile` and subtle semantic surplus/warning accents across Dark, AMOLED, and Light themes.

### Fixed

- `ComputeCashFlowForecastUseCase` now incorporates actual current-month expenses and logged monthly inflows instead of ignoring one-time spend in month 0.

### Changed

- The default application version is now `2.0.0` (`versionCode` `20000`).

## [1.8.0] - 2026-12-01

### Added

- Offline **CSV / OFX / QFX bank and credit card statement import** supporting common Brazilian formats (Nubank account & fatura, Inter, Itaú, C6, BTG, generic CSV/OFX), with automatic duplicate detection, 1-tap credit card assignment, and merchant-history category learning.
- Expanded local Brazilian bank and wallet notification rules (credit card purchases, installments, Pix sent/received, trailing card-noise stripping) and merchant-history category inference for Android notification detection.

### Fixed

- Replaced raw internal field/warning slugs with localized strings in the Android suggestion review screen.
- Persisted image-import privacy consent in `app_setting`.

## [1.7.0] - 2026-12-01

### Added

- SQLDelight schema v9 (`8.sqm`) adding `income_entry` (real monthly inflows & refunds), `credit_card` (lightweight closing/due day cards), and `PaymentMethod.CREDIT` with optional `credit_card_id` on `expense`.
- `Inflows` section, expense date/payment/card editing, search & category filtering, and full-height list layout in `Expenses`.
- Daily safe-to-spend pace and 14-day **Upcoming Bills** card with 1-tap `Mark Paid` in `Summary`.

## [1.6.0] - 2026-12-01

### Changed

- Removed cloud AI, WorkManager, and Keystore envelope boilerplate from Android notification detection in favor of fast, private, local rule-based detection.
- Removed fake iOS local sync stub and dead hot-reload restart flags; unified GitHub release update checking (with ETag caching & SemVer prerelease comparison) and Google Drive backup transfer into shared Ktor clients.
- Added Desktop image downscaling (`ImageIO`) up to 40 MB source images.

## [1.5.4] - 2026-12-01

### Fixed

- Prevented Android/Desktop WAL checkpointing from overwriting database timestamps prior to Google Drive sync comparison, fixed Android `Activity` leak on recreation, and fixed legacy Desktop schema migration detection.
- Made startup bootstrap non-blocking, fixed installment edit total rounding, eliminated per-chunk keyring reads during Desktop Advisor streaming, and fixed stale cached Android update APKs.

## [1.5.2] - 2026-07-14

### Fixed

- Simplified image imports with current-day date defaults, conservative category and payment inference, recovered merchant descriptions, and expense-only filtering.
- Made fallback-category creation atomic with confirmed imports and preserved deterministic multi-image provenance.
- Refreshed ledger totals immediately after image imports and displayed imported merchant descriptions in existing expense rows and edit forms.
- Stopped generating an automatic advisor overview when opening an empty or newly created conversation.
- Improved the image-import layout on narrow screens, accessible touch targets, editable preview stability, and localized review guidance.

### Changed

- Installed applications in Android automatic-detection settings now show their actual app icons when available.
- Finance applications are not guessed or automatically enabled because Android does not expose a reliable finance-app classification for installed packages.
- The default application version is now `1.5.2` (`versionCode` `10502`).

## [1.5.0] - 2026-07-14

### Added

- Persistent advisor conversations with independent histories, deterministic ordering, titles, rename/delete actions, durable message states, cancellation, and retry-safe exchanges.
- Explicit AI-provider capability profiles for text, vision, structured output, streaming, and tool calling.
- Multi-image transaction extraction through the configured BYOK provider, followed by an editable validation and duplicate-review preview before atomic insertion.
- A shared provider-independent transaction-candidate pipeline for image imports and Android notification detection.
- Opt-in Android notification-listener integration with per-application source controls and local Portuguese/English financial filtering.
- Durable transaction suggestions, a dedicated `Transaction detections` Android notification channel, stable notification identifiers, and deep links to the exact review item.
- Android 13+ application-notification permission handling, independently from notification-listener access.
- Durable bounded background analysis with network constraints, unique work, retry/backoff behavior, and cancellation when detection is disabled.

### Changed

- The default application version is now `1.5.0` (`versionCode` `10500`).
- Advisor context is loaded from the selected persisted conversation rather than a process-global in-memory list.
- Provider credentials remain outside the finance database while provider profiles and capability metadata are persisted locally.
- SQLDelight schema version 8 is reached through additive migration `7.sqm`, preserving all existing finance rows.

### Privacy and safety

- Images are selected explicitly, held only in app-controlled temporary storage, and cleaned up after completion, cancellation, or expiry; only hashes and import provenance remain.
- Notification content is read only after feature/source checks, locally filtered before optional AI use, and authentication-code notifications are rejected before durable ingestion.
- Optional AI notification analysis sends only bounded normalized relevant text to the provider selected by the user.
- API keys, complete images, complete notification bodies, one-time passwords, and sensitive provider payloads are excluded from logs; keys and temporary images are also excluded from database backups.
- System detection notifications use private lock-screen visibility and redacted summaries.

### Current ledger limitation

- Extraction preserves expense, income, transfer, refund, and unknown candidate types, but confirmed import currently supports BRL expenses only. Unsupported types remain reviewable and are never silently converted or inserted.

## [1.4.4] - 2026-07-14

- Kept the advisor composer visible above the Android software keyboard.

## [1.4.3] - 2026-07-14

- Added secure in-app Android update download and installation flow.

## [1.4.2] - 2026-07-13

- Improved advisor prompting, expense workflows, input ergonomics, and active navigation state.

## [1.4.1] - 2026-07-13

- Corrected desktop ktlint release validation.

## [1.4.0] - 2026-07-13

- Added the BYOK financial advisor and provider templates.

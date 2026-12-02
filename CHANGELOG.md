# Changelog

All notable changes are documented here. Versions follow Semantic Versioning.

## [3.3.0] - 2026-12-01

### Added

- **Monthly Credit Card Bills Breakdown (`Expenses` & `Summary`):** dedicated editorial **Faturas do mês** section showing the combined total across all connected credit cards, a proportional multi-segment color breakdown bar, per-card share percentages, exact closing/due dates, automatic differentiation of multiple cards from the same bank (by account holder first name or last 4 digits), and 1-tap filtering of each card's transactions.
- **4-Layer Automatic Classification Engine (Brand + IBGE CNAE + Pluggy Category + Guaranteed `Outros`):** maps official Brazilian IBGE CNAE codes (e.g. `35xx` electricity → `Moradia`, `68xx` real estate/rent → `Moradia`, `4772` cosmetics → `Vestuário`), expands Pluggy `providerCategory` synonyms (`Electricity`, `Healthcare`, `Services`, `Water`, `Telecommunications`, etc.), auto-creates a safe `Outros` fallback category when absent, promotes real merchant/counterparty names on generic descriptors (`Pagamento de Pix QR Code` → `Equatorial Piaui`), and runs automatically on sync and on 1-tap `Reclassificar histórico`.
- **Dynamic Connected-Account Internal Transfer Detection:** reads account `owner` and `taxNumber` dynamically from Pluggy `/accounts` (zero hardcoded names) to automatically detect and retroactively clean self-transfers and household cross-account Pix transfers across connected banks—plus a 1-tap `Transferência interna (ignorar)` action in expense and income details.
- **Non-Card Essential Recurring Bills (`Aluguel`, `Luz`, `Água`, `Internet`, `Condomínio`):** automatically detects essential monthly utility & housing bills (with seasonal ±45% tolerance for utilities) and adds a 1-tap **"Marcar como conta fixa mensal"** toggle inside `Detalhes da despesa` so any non-card bill feeds `Fixos`, `Próximas cobranças`, and the 12-month forecast without double-counting the current cycle.
- **Detail Inspector & AI Consultant Polish:** translates Brazilian COMPE bank codes (`001` → `Banco do Brasil (001)`, `237` → `Bradesco (237)`), pins action buttons cleanly at the bottom of detail modals, lets users permanently hide any synced reserve, and feeds the monthly credit card bills breakdown into the **AI Financial Consultant**.

### Fixed

- Removed checking-account `"Reserva automática"` (`automaticallyInvestedBalance`) entries from `Reservas & Investimentos` and automatically cleans up legacy `pluggy:autoinv:*` rows so checking balances are never double-counted as savings/investments.
- Fixed missing credit card installments across older connected banks by scanning a 45-day lookback + 45-day lookahead window on credit accounts, supporting `PARC k/N` and `k de N` formats plus persisted `entityMetadata`, and completely hiding the manual detected-installments banner when Open Finance auto-import is enabled.
- Fixed open credit card bill calculation prioritizing Pluggy's actual current open bill (`GET /bills`) and current billing cycle spend instead of total future-installment card balance.

## [3.2.0] - 2026-12-01

### Added

- **Universal Open Finance Detail Inspector (`TransactionDetailSheet`):** tap any expense, income, installment, or investment/reserve to inspect full institution metadata returned by Pluggy Open Finance (`paymentData` counterparty name, masked CPF/CNPJ, bank; `merchant` trade name, Razão Social, CNPJ, CNAE; `creditCardMetadata` card last 4 digits, installment `k/N`, total purchase amount, purchase date; `operationType`, `providerCategory`, raw bank description; and investment `code`, `ISIN`, `issuer`, yield/rate, gross amount, profit, taxes, and maturity date), complete with 1-tap quick category switching and 1-tap goal linking.
- **SQLDelight Schema v12 (`11.sqm`):** adds `open_finance_entity_metadata` and automatically backfills rich Pluggy details onto existing imported transactions during the next sync without requiring a ledger rebuild.
- **Editorial Redesign of `Expenses` Tab:** removes the legacy outer card frame in favor of a canvas-first Swiss-Editorial layout with an equal-width 4-tab underline bar (`Despesas | Receitas | Fixos | Parcelas`), top cycle summary & inline search bar, color-coded category dots, date-grouped timeline (`Hoje`, `Ontem`, `29 nov`) with daily subtotals, installment progress bars, and a 1-tap **Reclassify history** (`Reclassificar histórico`) action.
- **Zero-Manual Open Finance Intelligence:**
  - Automatically cleans raw bank prefixes (`Compra no débito|`, `Transferência enviada pelo Pix|`, leading terminal numbers, repeated merchant tokens) and categorizes Brazilian merchants via `BrazilianMerchantBrain` with a safe `Outros` fallback.
  - Auto-tracks detected active credit card installments during auto-import sync (zero manual clicks needed).
  - Predictive `Upcoming bills` (`Próximas cobranças`) automatically surfaces expected recurring bills from trailing cycles alongside tracked commitments and bank-scheduled debits, and hides the manual `Paid` (`Pago`) button in Open Finance mode where bank sync reconciles payments automatically.

### Fixed

- Fixed header & profile financial cycle ranges showing relative phrases like `"Há 4 dias – 29 dez 2026"` by formatting exact short calendar dates (`"27 nov – 29 dez"`).
- Fixed Android status bar and navigation bar icon contrast on light themes (`Paper Editorial` and `Matcha Sage`) when the device OS is in Dark Mode.
- Fixed vertical 1-character wrapping in the detected installments banner on narrow phones by stacking actions cleanly below the text.
- Automatically cleans up stale future-dated posted expenses (e.g. `Pagamento agendado — Amanhã`) imported prior to `v3.1.0`.

## [3.1.0] - 2026-12-01

### Added

- **Brazilian Payday Financial Cycle (`Profile`):** align your monthly budget cycle to when your paycheck actually arrives (`Penúltimo dia útil`, `Último dia útil`, `Último dia do mês`, `5º dia útil`, common fixed paydays `Dia 5/10/15/20/25`, or `Dia personalizado`), accounting for weekends and all Brazilian national & FEBRABAN banking holidays (including Consciência Negra, Carnival, Good Friday, and Corpus Christi). Displays the active cycle date range in the header and powers pace-adjusted category drift and cycle-to-date monthly comparisons.
- **Savings, Investments & Financial Goals (`Planning → Goals` / `Patrimônio & Metas`):**
  - SQLDelight schema v11 (`10.sqm`) adding `savings_reserve` and `savings_goal`.
  - Automatically syncs Pluggy `GET /investments`, savings accounts (`SAVINGS_ACCOUNT`), and automatic bank reserves (`automaticallyInvestedBalance`, e.g. Nubank Caixinhas / RDB) alongside **manual reserves** (partner/family savings, physical cash, external brokerages).
  - Create goals (`Emergency Fund`, `Car`, `Home`, `PC / Tech`, `Videogame`, `Travel`, `Education`, `Retirement`, `Custom`), link reserves directly to goals, dedicate a monthly `%` of your budget (integer basis points, deducted cleanly from monthly & 12-month available cash), track ETA & deadline monthly gaps, and feed full patrimony & goals data into the **AI Financial Consultant (`advisor-v3`)**.
- **Real Brazilian Bank Names & Brand Badges:** automatically resolves bank identities behind `MeuPluggy` proxy items with crisp offline brand badges (`Nubank`, `Itaú`, `Caixa`, `Mercado Pago`, `Inter`, `Bradesco`, `Santander`, `BB`, `C6`, `BTG`, `PicPay`, `XP`, etc.) plus a 1-tap bank picker in Open Finance settings.
- **Realistic 12-Month Forecast & Recurring Bill Detection:** adds a `Realistic` vs `Fixed only` forecast toggle (incorporating trailing 3-cycle median variable spend + monthly goal allocations), auto-detects repeating monthly bills from Open Finance history with 1-tap tracking, fetches Pluggy `GET /bills` & `creditData` closing/due dates, auto-links credit cards, and detects structured `creditCardMetadata` installments across both `POSTED` and `PENDING` card transactions with 1-tap bulk tracking.

### Fixed

- Fixed `ComputeCashFlowForecastUseCase` allowing small interest/refund credits (e.g. `R$ 0,01`) to override carried-forward monthly income.
- Fixed future-dated scheduled bank debits (e.g. `Pagamento agendado`) being imported as already-spent expenses—they now stay out of spent totals and surface in `Upcoming bills`.
- Expanded invoice-payment noise filtering to block Caixa/bank card-bill boleto payments (`Pagamento de boleto CARTOES C...`) from double-counting.
- Filtered past completed installments out of `Commitment relief` (`Eventos de alívio`), fixed Day 1–2 `-99%` category drift noise, and fixed mobile sub-tab clipping on `Expenses`.

## [3.0.0] - 2026-12-01

### Added

- **Swiss-Editorial Design Overhaul & 6 Curated Themes:** bundled `Plus Jakarta Sans` (display) and `IBM Plex Sans` (body/tabular numerals `tnum`) across Android and Desktop, replaced heavy boxed layouts with hairline-ruled editorial surfaces and tinted neutral palettes, and added a visual 6-theme switcher in `Profile` (`Obsidian Brass`, `Paper Editorial`, `Midnight Slate`, `Matcha Sage`, `Nordic Espresso`, `OLED Pitch`) with automatic legacy theme migration.
- **4 Native Interactive Compose Charts:**
  - **Daily Burn Pace (`Summary`):** cumulative spend vs ideal linear budget pace and trailing 3-month baseline with touch/hover day scrubbing.
  - **Interactive Category Donut (`Summary`):** tap/click slices to inspect spend, budget share, and **3-month category drift** (`+X% vs 3M`).
  - **Historical + 9M Projected Cash Flow (`Planning`):** grouped income vs outflow bars with net free-balance curve wired live to the **What-If / Mid-Month Replan** simulator.
  - **Commitment Relief Step-Down (`Planning`):** stepped commitment timeline highlighting months where active installment plans end and free up cash.
- **Open Finance Intelligence & Ergonomics:**
  - **1-tap bulk merchant recategorization** banner when editing a transaction's category and matching past transactions exist.
  - **Auto-detected credit card installments** from Open Finance `(k/N)` descriptions with 1-tap tracking into `InstallmentPlan`.
  - **1-tap Ignore / Exclude** transaction action that deletes the entry while keeping its `external_id` permanently blocked against Open Finance re-import.
  - **Per-bank consent health pills** (`UPDATED`, `CONSENT_EXPIRED`, `LOGIN_ERROR`) with a direct `Renew on Meu Pluggy` (`meu.pluggy.ai`) CTA.
  - **Open Credit Card Bills (`Summary`):** live cycle spend, closing/due countdowns, and 1-tap drill-down into filtered card transactions.
  - **Pre-payday income clarity:** avoids artificially dropping monthly available balance when small refunds arrive before salary is deposited.
- **Google Sheets Live Balances:** appends a formatted `Contas & Cartões` / `Accounts & Cards` live balance block to the `Resumo` tab whenever connected Open Finance accounts have balances.
- **Android Periodic Background Sync:** `OpenFinanceSyncWorker` (`WorkManager`, every 2 hours on connected network + non-low battery) silently refreshes live Open Finance connections and updates Google Sheets auto-sync when new transactions arrive.

### Fixed

- Fixed `MainStore.refreshInternal()` occasionally resetting in-memory `ledgerMode` and `openFinance` state during full store refreshes.

### Changed

- Upgraded GitHub Actions CI/CD workflows to `actions/checkout@v5`, `actions/setup-java@v5`, `gradle/actions/setup-gradle@v4`, and `gradle/actions/wrapper-validation@v4` with native Gradle caching to prevent Maven Central rate-limit flakes.
- Default application version updated to `3.0.0` (`versionCode` `30000`).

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

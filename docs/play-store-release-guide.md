# Google Play Store Release Guide — Gyst

Everything required to publish Gyst (`com.samluiz.gyst`) on Google Play Console is now prepared in this repository.

## 1. Signed Play Store Bundle (`.aab`)
Gyst has a dedicated **`playRelease`** Android build type in [androidApp/build.gradle.kts](file:///home/samluiz/projects/gyst/androidApp/build.gradle.kts) with [androidApp/src/playRelease/AndroidManifest.xml](file:///home/samluiz/projects/gyst/androidApp/src/playRelease/AndroidManifest.xml) that automatically strips `REQUEST_INSTALL_PACKAGES` (required by Google Play policy, since Google Play handles updates directly).

- **Local build:**
  ```bash
  bash ./gradlew :androidApp:bundlePlayRelease -Papp.version=v3.16.0
  ```
  Output: `androidApp/build/outputs/bundle/playRelease/androidApp-playRelease.aab`
- **CI release:** `ci-cd-release.yml` automatically builds and attaches `gyst-<version>-play.aab` to every GitHub Release alongside the direct-install `gyst-<version>.apk`.

## 2. Ready-to-Upload Store Listing Assets
All graphics follow Google Play dimensions & safe zones:
- **Hi-res App Icon (`512×512` PNG, full-bleed square):** `docs/assets/brand/gyst-icon-512.png`
- **Feature Graphic (`1024×500` PNG):** `docs/assets/brand/gyst-play-feature-1024x500.png`
- **Phone Screenshots (`412dp` / `1080px`):** `docs/assets/screenshots/` (or freshly exported from `GystEndToEndVisualAuditTest`)

## 3. Store Listing URLs & Compliance
- **Website:** `https://gyst.samluiz.com`
- **Privacy Policy URL (required by Play Console):** `https://gyst.samluiz.com/legal/privacy-policy.html`
- **Terms of Service:** `https://gyst.samluiz.com/legal/terms-of-service.html`
- **App Category:** Finance
- **Data Safety Disclosure:**
  - Data is stored locally on-device in SQLite (`gyst.db`).
  - Optional Google Drive backup uses the user's own Google account (`drive.appdata` / user-authorized Drive file).
  - Optional Open Finance (Pluggy) and AI Advisor are BYOK (Bring Your Own Key) — no developer-hosted user financial database.
  - Optional `BIND_NOTIFICATION_LISTENER_SERVICE` is strictly opt-in and processed 100% on-device.

## 4. Recommended Play Store Short & Full Description
- **Short description (EN, ≤80 chars):** `Offline-first personal finance: real cycles, card bills, and 12-month forecast.`
- **Short description (PT-BR, ≤80 chars):** `Finanças pessoais offline: ciclos reais, faturas e previsão de 12 meses.`

# Google Play Store Release Guide — Gyst

Everything required to publish Gyst (`com.samluiz.gyst`) on Google Play Console is prepared in this repository.

## 1. Signed Play Store Bundle (`.aab`)
Gyst has a dedicated **`playRelease`** Android build type in `androidApp/build.gradle.kts` with `androidApp/src/playRelease/AndroidManifest.xml` that automatically strips `REQUEST_INSTALL_PACKAGES` (required by Google Play policy, since Google Play handles updates directly).

- **Local build:**
  ```bash
  bash ./gradlew :androidApp:bundlePlayRelease -Papp.version=v3.19.0
  ```
  Output: `androidApp/build/outputs/bundle/playRelease/androidApp-playRelease.aab`
- **CI release:** `ci-cd-release.yml` automatically builds and attaches `gyst-<version>-play.aab` to every GitHub Release alongside the direct-install `gyst-<version>.apk`.

## 2. Ready-to-Upload Store Listing Assets
All graphics follow Google Play dimensions & safe zones:
- **Hi-res App Icon (`512×512` PNG, full-bleed square):** `docs/assets/brand/gyst-icon-512.png`
- **Feature Graphic (`1024×500` PNG):** `docs/assets/brand/gyst-play-feature-1024x500.png`
- **Phone Screenshots (`412dp` / `1080px`):** `docs/assets/screenshots/` (or freshly exported from `GystEndToEndVisualAuditTest`)

## 3. Store Listing URLs & Contact
- **Website:** `https://gyst.samluiz.com`
- **Privacy Policy URL (required):** `https://gyst.samluiz.com/legal/privacy-policy.html`
- **Data Deletion URL (if asked):** `https://gyst.samluiz.com/legal/privacy-policy.html#data-deletion`
- **Terms of Service:** `https://gyst.samluiz.com/legal/terms-of-service.html`
- **Publisher / Developer Account:** Saurs
- **Support Email:** `saursdev@gmail.com`
- **App Category:** Finance
- **Ads:** No (`This app does not contain ads`)
- **In-app purchases:** No (100% free)

## 4. Play Console — Data Safety Form (Gabarito)
1. **Does your app collect or share any of the required user data types?**
   - Answer: **Yes** (only if user enables optional Google Drive/Sheets backup, Pluggy Open Finance BYOK, or AI Advisor BYOK).
   - **Important:** Check **"Data is encrypted in transit" = Yes** (HTTPS/TLS).
   - **Do you provide a way for users to request that their data is deleted?**
     - Answer: **Yes** (or explain app does not create developer-hosted accounts; users can delete all local data, disconnect Google, and delete Drive/Sheets backups at any time — link `https://gyst.samluiz.com/legal/privacy-policy.html#data-deletion`).
2. **Data types (all optional, user-initiated, never shared for ads/marketing):**
   - **Personal info → Name, Email address:** Collected only if user signs in with Google (for Drive backup / Sheets export). Optional, App functionality only, not shared.
   - **Financial info → User payment info / Purchase history / Other financial info:** Processed on-device; only transmitted off-device when user explicitly enables Google Drive backup (`appDataFolder`), Google Sheets export, Pluggy Open Finance (BYOK), or AI Advisor (BYOK). Optional, App functionality only, not shared with third parties for ads/analytics.
   - **Photos and videos → Photos:** Only when user explicitly picks a receipt/statement image for BYOK AI import; temporary cache auto-deleted after completion/24h. Optional, App functionality only.

## 5. Play Console — Financial Features Declaration
- Select **"My app doesn't provide any financial features"** (or **"Personal financial management / budgeting"** if listed as non-regulated):
  - Gyst does **not** offer loans, credit, banking, payments, crypto wallets, or regulated investment brokerage.
  - It is strictly an offline-first personal budgeting and cash-flow planning tool; Open Finance is Bring-Your-Own-Key (BYOK) via Pluggy.

## 6. Play Console — App Access & Sensitive Permissions Notes
- **App Access:** All core features work without login (`offline-first`). No demo credentials are required to review the app.
- **`BIND_NOTIFICATION_LISTENER_SERVICE`:** Strictly opt-in and disabled by default (only available in Manual mode). When enabled by the user, it parses transaction alerts from user-selected banking apps locally on-device to suggest expense drafts; OTPs, chats, calls, and media are discarded locally.
- **Google OAuth Verification (Google Cloud Console):** Before public launch, verify your Google OAuth consent screen for the `drive.appdata` and `spreadsheets` scopes using `https://gyst.samluiz.com/legal/privacy-policy.html` so users do not see an "Unverified app" warning.

## 7. Recommended Play Store Short & Full Description
- **Short description (EN, ≤80 chars):** `Offline-first personal finance: real cycles, card bills, and 12-month forecast.`
- **Short description (PT-BR, ≤80 chars):** `Finanças pessoais offline: ciclos reais, faturas e previsão de 12 meses.`

## 8. Final Pre-Submission Checklist (Saurs Play Console)
- [ ] Publish a release tag (e.g. `v3.19.1`) so `gyst-<version>-play.aab` includes the in-app **Privacy & Terms** card in Profile.
- [ ] Upload `gyst-<version>-play.aab` to the **Saurs** Play Console account (Internal Testing or Production track).
- [ ] Copy the **App Signing key SHA-1** from Play Console (*Setup → App signing*) and add it to the Android OAuth client in Firebase / Google Cloud Console so Google Sign-In works on Play Store installs.
- [ ] Complete Play Console declarations: **Data Safety**, **Financial Features**, **App Access** (no login required), **Content Rating (IARC)**, **Target Audience (13+)**, and **No Ads**.
- [ ] Set Privacy Policy URL to `https://gyst.samluiz.com/legal/privacy-policy.html` and Support Email to `saursdev@gmail.com`.
- [ ] Verify the Google Cloud OAuth consent screen (`drive.appdata` & `spreadsheets` scopes) with `saursdev@gmail.com` and `https://gyst.samluiz.com/legal/privacy-policy.html`.

## 9. Automated Deploy to Google Play (GitHub Actions)
After the **first manual `.aab` upload** creates the app in the Saurs Play Console:
1. In **Google Cloud Console**, enable **Google Play Android Developer API** (`androidpublisher.googleapis.com`).
2. Create a Service Account (e.g. `gyst-play-deployer`) and generate a JSON key.
3. In **Google Play Console (Saurs)** → *Users and permissions* → *Invite new users*, invite the Service Account email with permission to **Manage production releases** and **Manage testing track releases** for **Gyst**.
4. In GitHub repo *Settings → Secrets and variables → Actions*, add the secret `PLAY_STORE_SERVICE_ACCOUNT_JSON` with the full contents of the JSON key.
5. Dispatch future releases with automatic Play Store upload:
   ```bash
   gh workflow run ci-cd-release.yml --ref v3.19.1 \
     -f skip_quality_gate=true \
     -f build_android=true \
     -f publish_play_store=true \
     -f play_track=internal \
     -f play_status=completed
   ```

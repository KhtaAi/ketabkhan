# AGENTS.md

## 0. Purpose of this file
This repository contains an Android application. Any AI agent or automation
assistant working in this repository must read this entire file before making
CI/CD, build, signing, versioning, UI typography, or release changes, and must
follow it.

This file is a reusable, portable standard. It is NOT the memory of any
specific repository. When copied into a new repository, treat sections 1-15 as
the target state and section 16 as an empty living record to be filled after
the first verified run.

The goal is to create a safe, repeatable Android release pipeline with GitHub
Actions that:
1. Builds automatically when code is pushed.
2. Builds release artifacts for multiple Android CPU architectures.
3. Enforces Persian typography standards (Vazirmatn) when Persian text exists.
4. Creates a GitHub Release with a clear version name.
5. Ensures the new release can update an already installed previous release.
6. **Never leaks signing secrets, especially in public repositories.**
7. Automates signing through secure channels (GitHub Secrets via GitHub CLI).

If any instruction in this file conflicts with security, signing safety, or
Android update rules, stop and explain the conflict instead of guessing.

---

## 0.5. CRITICAL MANDATE: Post-Fix Prompt Evolution & Maintenance
- **Immediate Review on Issue Resolution**: Whenever the user reports an
  issue, bug, CI/CD failure, or deployment error, after resolving the issue,
  you MUST inspect this `AGENTS.md` file.
- **Prompt Gap Analysis**: Check whether the root cause and its solution are
  already covered here.
- **Proactive Prompt Update**:
  - If the issue or rule is missing, you MUST immediately append a clear,
    actionable standard or rule to this file.
  - If an existing rule is incomplete or inaccurate, you MUST update and
    refine it.
  - You may only append or refine rules. You MUST NOT rewrite, summarize, or
    reformat the whole file, and you MUST NOT modify section 16 recorded
    values except as explicitly allowed by section 16 itself.
- **Goal**: Maintain this file as a comprehensive, self-healing, master
  reference standard.

---

## 0.6. Repository Visibility & Fresh-Start Policy (MANDATORY FIRST STEP)
This repository is **PUBLIC from day one**. Therefore:

1. Run: `gh repo view --json isPrivate --jq .isPrivate` (requires `gh` CLI).
2. Store the result and apply the signing policy:
   - **Public repository (this project's state)**: ONLY Path A (GitHub
     Secrets) is allowed. Any attempt to commit keystore material to the
     repository is **FORBIDDEN** and constitutes a critical security
     vulnerability.
   - **Private repository**: Path A is preferred; Path C (committed stable
     fallback) is allowed as a convenience fallback.
3. **Fresh-Start Rule**: Since this project launches as a brand-new public
   repository, there is NO legacy committed keystore, NO prior rotation
   history, and NO migration needed. Path B (manual handoff) and Path C
   (committed fallback) are **permanently disabled** for this repository.
4. If visibility cannot be determined, the agent MUST assume **Public** and
   apply the stricter rules.

---

## 1. Non-negotiable Android update rules
For a new Android build to install over an old build, all of the following
must be true:
1. `applicationId` must remain unchanged.
2. The APK/AAB must be signed with the same signing key/certificate as the
   previously installed app.
3. The new `versionCode` must be strictly greater than the old `versionCode`.
4. If the previous app was installed from Google Play using Play App Signing,
   direct GitHub APK updates may require the final app signing key, not only
   the upload key. If this situation is detected, document it and ask the
   maintainer.
5. If the previous app was installed as a debug build, a release build signed
   with a different key will not update it unless the same debug key is used.

The agent must never do anything that breaks these rules unless explicitly
instructed by a human maintainer.

---

## 2. Agent mission
The agent must implement or repair the following pipeline:
- Trigger on push to the main branch and on version tags.
- Build release APKs for relevant ABIs.
- Build an AAB if the project supports it.
- Sign release artifacts with a stable release keystore stored in GitHub
  Secrets (never committed).
- Generate a monotonic `versionCode`.
- Generate a human-readable `versionName`.
- Apply Vazirmatn font for Persian/RTL text.
- Automate the generation and injection of signing secrets securely via
  `gh secret set`.
- Publish ONLY release artifacts to GitHub Releases as stable releases.
- Ensure the workflow fails clearly if signing configuration is missing.

The agent should prefer small, reviewable changes and must not introduce
unrelated refactors.

---

## 3. Repository discovery checklist
Before changing anything, the agent must inspect the repository and identify:
1. The Android application module, usually `app`.
2. Whether Gradle files use Kotlin DSL or Groovy DSL.
3. Whether Jetpack Compose or XML layouts are used.
4. Existing `applicationId`.
5. Existing `versionCode` and `versionName` strategy.
6. Existing signing configurations.
7. Existing product flavors.
8. Existing GitHub Actions workflows.
9. Existing `.gitignore` rules for keystores and secrets.
10. Whether `gradlew` exists, is executable, and its jar passes integrity
    checks (see 15.1 / 15.3).
11. Whether native libraries exist, and for which ABIs.
12. **Repository visibility (Public/Private) — see 0.6.**

If multiple application modules exist, the agent must ask which module should
be released unless the repository clearly indicates one.

---

## 4. UI & Typography Standards (Persian Localization)
Whenever the application includes Persian/Farsi text or supports RTL layouts,
the agent MUST integrate and use the **Vazirmatn** font as the primary
typeface to ensure excellent readability and correct layout flow.

### 4.1. Jetpack Compose Implementation
If using Compose, the agent must add Vazirmatn font files (`.ttf` or `.otf`)
to `app/src/main/res/font/` (e.g., `vazirmatn_regular.ttf`,
`vazirmatn_bold.ttf`, `vazirmatn_medium.ttf`) and configure the `Typography`:

```kotlin
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val VazirmatnFontFamily = FontFamily(
    Font(R.font.vazirmatn_regular, FontWeight.Normal),
    Font(R.font.vazirmatn_medium, FontWeight.Medium),
    Font(R.font.vazirmatn_bold, FontWeight.Bold)
)

val AppTypography = Typography(
    displayLarge = TextStyle(fontFamily = VazirmatnFontFamily, fontWeight = FontWeight.Bold, fontSize = 57.sp),
    headlineLarge = TextStyle(fontFamily = VazirmatnFontFamily, fontWeight = FontWeight.Bold, fontSize = 32.sp),
    titleLarge = TextStyle(fontFamily = VazirmatnFontFamily, fontWeight = FontWeight.Medium, fontSize = 22.sp),
    bodyLarge = TextStyle(fontFamily = VazirmatnFontFamily, fontWeight = FontWeight.Normal, fontSize = 16.sp),
    bodyMedium = TextStyle(fontFamily = VazirmatnFontFamily, fontWeight = FontWeight.Normal, fontSize = 14.sp),
    labelLarge = TextStyle(fontFamily = VazirmatnFontFamily, fontWeight = FontWeight.Medium, fontSize = 14.sp)
    // Apply to all necessary text styles
)
```

### 4.2. XML Layout Implementation
If using XML, the agent must create a custom `TextView` style or use
`android:fontFamily="@font/vazirmatn_regular"` in `themes.xml` as the default
font family for the application theme.

### 4.3. RTL Enforcement
Ensure `android:supportsRtl="true"` is in `AndroidManifest.xml` and layouts
use `start`/`end` instead of `left`/`right`.

### 4.4. Global Coverage Requirement
ALL `Text` composables must render with Vazirmatn, including ones that set an
ad-hoc `fontSize` without a Typography style. The agent MUST additionally set
the default text style at the theme root so inheritance covers ad-hoc texts:

```kotlin
CompositionLocalProvider(
    LocalTextStyle provides TextStyle(fontFamily = VazirmatnFontFamily)
) { content() }
```

### 4.5. Binary Asset Protocol (human-in-the-loop, base64 edition)
1. **Assumption:** in web IDEs (Google AI Studio), the agent can NEVER commit
   a valid binary `.ttf` (see 15.5): direct `.ttf` commits are silently
   re-encoded as text and crash the app at first font render (Cartino crash
   incident, 2026-08-07). Asking the maintainer to upload `.ttf` files is
   therefore a BROKEN protocol and MUST NOT be used.
2. The agent **MUST NOT silently skip** font integration and **MUST NOT ship
   `FontFamily.Default`** while Persian text exists. This is an uncertainty
   per section 13: **stop and ask the maintainer.**
3. The agent MUST issue a precise "Font Request (base64 edition)", e.g.:
   > «برای تایپوگرافی فارسی به فونت **وزیرمتن (Vazirmatn)** نیاز است. لطفاً
   > نسخه رسمی را دانلود کنید و روی سیستم خودتان سه فایل متنی base64 بسازید:
   > `base64 -w 0 vazirmatn_regular.ttf > vazirmatn_regular.b64` (و همین‌طور
   > برای medium و bold). سپس **فقط فایل‌های `.b64`** را در مسیر
   > `app/fontsrc/` آپلود کنید (هرگز `.ttf`) و پیام «fonts placed» بدهید.»
4. After confirmation, the agent MUST wire the crash-proof pipeline:
   - `decodeVazirmatnFonts` Gradle task (before `preBuild`) decoding
     `app/fontsrc/*.b64` into `app/src/main/res/font/*.ttf`;
   - `.gitignore` line `app/src/main/res/font/*.ttf` (decoded binaries are
     never committed);
   - `VazirmatnFontFamily` + full Typography (4.1) and global `LocalTextStyle`
     coverage (4.4);
   - verify the build resolves `R.font.*` and the preview renders Vazirmatn.
5. Downloadable-font XML remains a fallback ONLY with explicit maintainer
   approval; any deviation must be reported per section 14 — never silently.

**RED RULE:** silently skipping section 4, or leaving `FontFamily.Default`
while Persian text exists, is a policy violation equal to a security bypass.

---

## 5. Versioning policy
The project uses two Android version fields:
- `versionName`: human-readable version, such as `1.2.3`.
- `versionCode`: internal integer used by Android for updates. It must always
  increase.

### 5.1. `versionName`
- If the workflow is triggered by a Git tag like `v1.2.3`, use `1.2.3` as
  `versionName`.
- If the workflow is triggered by a push to `main` or `master`, use a
  continuous version such as: `0.1.<commit-count>` (e.g., `0.1.182`).

### 5.2. `versionCode`
Use a monotonic integer formula based on commit count plus a base offset:
```text
versionCode = BASE_VERSION_CODE + commit-count
```
Default example: `BASE_VERSION_CODE: "100000"`.

If the project already has a known production `versionCode`, the agent must
choose `BASE_VERSION_CODE` high enough so that all future generated values are
greater than the current production value.

Rules:
- `versionCode` must be an integer.
- `versionCode` must not exceed `2100000000`.
- The agent must never reduce `versionCode`.

---

## 6. Gradle requirements
The agent must modify the Android application module Gradle configuration to
support CI-driven versioning and signing. Do not enable minification,
shrinking, or obfuscation if the project is not already configured for it.

### 6.1. Accept CI-provided version values
The build must accept:
```bash
./gradlew assembleRelease -PversionCode=123 -PversionName=1.0.0
```

Kotlin DSL reference:
```kotlin
val ciVersionCode = (findProperty("versionCode") as String?)?.toIntOrNull()
val ciVersionName = (findProperty("versionName") as String?)

android {
    defaultConfig {
        if (ciVersionCode != null) {
            versionCode = ciVersionCode
        }
        if (!ciVersionName.isNullOrBlank()) {
            versionName = ciVersionName
        }
    }
}
```

For Groovy DSL, implement the equivalent behavior.

### 6.2. Release signing from environment variables (Secrets only)
Required environment variables:
`SIGNING_STORE_FILE`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`,
`SIGNING_KEY_PASSWORD`.

Kotlin DSL reference:
```kotlin
val hasReleaseSigning = !System.getenv("SIGNING_STORE_FILE").isNullOrBlank()

android {
    signingConfigs {
        maybeCreate("release").apply {
            val storePath = System.getenv("SIGNING_STORE_FILE")
            if (!storePath.isNullOrBlank()) {
                storeFile = file(storePath)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            } else {
                // IMPORTANT: For public repos, DO NOT fall back to debug keystore.
                // Fail at EXECUTION TIME ONLY for release-producing tasks (e.g., via a
                // VerifyReleaseSigningTask wired to preReleaseBuild/assembleRelease/bundleRelease),
                // NOT during Gradle configuration so debug builds, unit tests, and IDE/web previews
                // remain functional without release secrets.
                throw GradleException(
                    "Release signing is missing. Set SIGNING_STORE_FILE, " +
                    "SIGNING_STORE_PASSWORD, SIGNING_KEY_ALIAS, SIGNING_KEY_PASSWORD."
                )
            }
        }
    }
    buildTypes {
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
}
```

**Execution-Time Guard Rule (Refinement to 6.2):** Missing release signing
variables MUST NOT throw during Gradle configuration time, because doing so
breaks debug builds, unit tests, and web/IDE previews. Instead, leave
`buildTypes.release.signingConfig` unset when variables are absent and fail at
**task execution time** (e.g., via a configuration-cache-safe verification task
attached to `preReleaseBuild`, `assembleRelease`, `bundleRelease`, and split
release packaging tasks) before any release APK/AAB is produced. Fallback to
`debug.keystore` remains strictly forbidden.

### 6.3. ABI splits
Default ABI set: `armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`. Also generate a
universal APK.

Kotlin DSL reference:
```kotlin
android {
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            isUniversalApk = true
        }
    }
}
```

If the project contains native libraries only for some ABIs, adjust the
include list to match supported ABIs.

---

## 7. Automated Secret Provisioning & Keystore Generation
**CRITICAL MANDATE:** The user should not have to manually generate keystores
or encode them. The agent MUST automate this process securely.

If the project does not have a configured release keystore, the agent MUST
execute the following steps:

### Step 1: Generate Keystore Locally
Use the local JDK `keytool` and `openssl` to generate a strong release
keystore in a temporary directory OUTSIDE any repository clone (e.g., `cd ~`):

```bash
export MSYS_NO_PATHCONV=1  # Required on Windows Git Bash to prevent path mangling of -subj
STORE_PASS=$(openssl rand -hex 16)
KEY_PASS="$STORE_PASS"  # Single password avoids BadPaddingException

openssl req -x509 -newkey rsa:2048 -keyout key.pem -out cert.pem -days 10000 -nodes \
  -subj "/CN=Android Release/OU=Dev/O=MyOrg/L=City/ST=State/C=IR"

openssl pkcs12 -export -out release.keystore -inkey key.pem -in cert.pem \
  -name release_key -passout "pass:$STORE_PASS"
```

### Step 2: Encode to Base64
```bash
base64 -w 0 release.keystore > keystore_base64.txt
```

### Step 3: Inject Secrets via GitHub CLI (Path A — ONLY allowed path for this public repo)
`gh` (GitHub CLI) MUST be installed and authenticated. Execute:

```bash
gh secret set KEYSTORE_BASE64  -R OWNER/REPO < keystore_base64.txt
gh secret set KEYSTORE_PASSWORD -R OWNER/REPO -b"$STORE_PASS"
gh secret set KEY_ALIAS         -R OWNER/REPO -b"release_key"
gh secret set KEY_PASSWORD      -R OWNER/REPO -b"$STORE_PASS"
gh secret list -R OWNER/REPO
```

If successful, **immediately**:
1. Move `release.keystore` and a copy of `$STORE_PASS` to a secure password
   manager or encrypted drive (this is the ONLY backup — losing it means
   losing the ability to update installed users). Store the key and the
   password in SEPARATE locations.
2. Delete all temporary local files:
   ```bash
   rm -f release.keystore keystore_base64.txt key.pem cert.pem PASS.txt
   ```

### ⛔ Forbidden Paths (for this public repository)
- **Path B (Manual Handoff)**: Creating `__SECRETS_TO_COPY.txt` is forbidden
  for new public projects. Use `gh secret set` directly.
- **Path C (Committed Stable Fallback)**: Committing `ci.keystore.base64`
  and `ci-signing.env` to a public repository is a **CRITICAL SECURITY
  VULNERABILITY** — any person on Earth can extract the key and sign
  malicious APKs under your identity. **Absolutely forbidden.**

---

## 7.5. Fresh-Start Launch Checklist (for first-ever release)
Before tagging `v1.0.0` in a brand-new public repository, the agent MUST:
1. Confirm `applicationId` is final and will never change.
2. Confirm the release keystore is backed up in a password manager.
3. Confirm all 4 GitHub Secrets are set via `gh secret list`.
4. Run a dry-run: `gh workflow run android-release.yml` and watch with
   `gh run watch` to verify the workflow succeeds end-to-end.
5. Confirm `.gitignore` contains: `*.keystore`, `*.jks`, `*.pem`,
   `keystore_base64.txt`, `ci.keystore.base64`, `ci-signing.env`,
   `__SECRETS_TO_COPY.txt`, `local.properties`.
6. Confirm commit history contains ZERO traces of keystore material (if this
   is a truly fresh repo, this is automatic).
7. Tag `v1.0.0` only after the dry-run succeeds with a green "production
   mode" log line.

---

## 8. GitHub Actions requirements
The agent must create or update this workflow file:
`.github/workflows/android-release.yml`

The following YAML is the verified reference implementation. Implement it
verbatim; only adapt artifact paths if the application module is not `app`.

```yaml
name: Android Build and Release
on:
  push:
    branches: [main, master]
    tags: ["v*"]
  workflow_dispatch:
permissions:
  contents: write
concurrency:
  group: android-release-${{ github.ref }}
  cancel-in-progress: false
env:
  JAVA_VERSION: "17"
  BASE_VERSION_CODE: "100000"
jobs:
  build-and-release:
    runs-on: ubuntu-latest
    steps:
      - name: Checkout repository
        uses: actions/checkout@v4
        with:
          fetch-depth: 0
      - name: Set up JDK
        uses: actions/setup-java@v5
        with:
          distribution: temurin
          java-version: ${{ env.JAVA_VERSION }}
      - name: Setup Gradle
        uses: gradle/actions/setup-gradle@v4
        with:
          validate-wrappers: false
      - name: Prepare signing configuration
        run: |
          set -euo pipefail
          if [ -n "${KEYSTORE_BASE64:-}" ]; then
            echo "Using GitHub Secrets keystore (production mode)."
            echo "$KEYSTORE_BASE64" | base64 -d > "$RUNNER_TEMP/release.keystore"
            echo "SIGNING_STORE_FILE=$RUNNER_TEMP/release.keystore" >> "$GITHUB_ENV"
            echo "SIGNING_STORE_PASSWORD=$KEYSTORE_PASSWORD" >> "$GITHUB_ENV"
            echo "SIGNING_KEY_ALIAS=$KEY_ALIAS" >> "$GITHUB_ENV"
            echo "SIGNING_KEY_PASSWORD=$KEY_PASSWORD" >> "$GITHUB_ENV"
          else
            echo "::error::GitHub Secrets are required for this public repository."
            echo "::error::Set KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD via 'gh secret set'."
            echo "::error::Committing keystore material to a public repo is FORBIDDEN."
            exit 1
          fi
        env:
          KEYSTORE_BASE64: ${{ secrets.KEYSTORE_BASE64 }}
          KEYSTORE_PASSWORD: ${{ secrets.KEYSTORE_PASSWORD }}
          KEY_ALIAS: ${{ secrets.KEY_ALIAS }}
          KEY_PASSWORD: ${{ secrets.KEY_PASSWORD }}
      - name: Calculate version
        id: version
        run: |
          set -euo pipefail
          COMMITS=$(git rev-list --count HEAD)
          VERSION_CODE=$((BASE_VERSION_CODE + COMMITS))
          if [[ "$GITHUB_REF" == refs/tags/v* ]]; then
            TAG="${GITHUB_REF#refs/tags/}"
            VERSION_NAME="${TAG#v}"
          else
            VERSION_NAME="0.1.${COMMITS}"
          fi
          echo "version_code=$VERSION_CODE" >> "$GITHUB_OUTPUT"
          echo "version_name=$VERSION_NAME" >> "$GITHUB_OUTPUT"
        env:
          BASE_VERSION_CODE: ${{ env.BASE_VERSION_CODE }}
      - name: Build release artifacts
        run: |
          set -euo pipefail
          GRADLE_CMD=""
          if [ -f ./gradlew ]; then
            chmod +x ./gradlew
            if ./gradlew --version >/dev/null 2>&1; then
              GRADLE_CMD="./gradlew"
            else
              echo "Committed Gradle wrapper is broken - falling back to system Gradle."
            fi
          fi
          if [ -z "$GRADLE_CMD" ]; then
            GRADLE_CMD="gradle"
          fi
          echo "Using Gradle command: $GRADLE_CMD"
          "$GRADLE_CMD" assembleRelease bundleRelease \
            -PversionCode=${{ steps.version.outputs.version_code }} \
            -PversionName=${{ steps.version.outputs.version_name }} \
            --stacktrace
      - name: Verify release artifacts exist
        run: |
          set -euo pipefail
          find app/build/outputs -type f \( -name "*.apk" -o -name "*.aab" \) | sort
          find app/build/outputs -type f \( -name "*.apk" -o -name "*.aab" \) | grep -q . || {
            echo "No APK or AAB release artifacts found."
            exit 1
          }
      - name: Publish GitHub Release
        uses: softprops/action-gh-release@v2
        with:
          tag_name: v${{ steps.version.outputs.version_name }}
          target_commitish: ${{ github.sha }}
          name: v${{ steps.version.outputs.version_name }}
          generate_release_notes: true
          prerelease: false
          files: |
            app/build/outputs/apk/release/*.apk
            app/build/outputs/bundle/release/*.aab
```

Rules:
- The agent must adapt artifact paths if the application module is not `app`
  or if product flavors change output paths.
- The final workflow MUST ONLY upload `release` artifacts. Debug artifacts are
  strictly forbidden from release attachments.
- The workflow MUST NOT read any keystore material from the repository.
  Signing must come exclusively from GitHub Secrets.
- Do not regress: `validate-wrappers: false`, the Gradle health-check
  launcher, the signing priority order, and `prerelease: false` are mandatory
  (see section 15).

---

## 9. Secrets and security requirements
The agent must require these GitHub Actions repository secrets:
`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.

The agent must never:
- Commit a keystore file.
- Commit a `.jks`, `.keystore`, or `.pem` private key file.
- Commit base64-encoded keystore content (`ci.keystore.base64`).
- Commit signing environment files (`ci-signing.env`).
- Print secret values in logs.
- Echo base64 keystore content.
- Store secrets in `gradle.properties`, `local.properties`, or source files.
- Use a production keystore in pull request workflows.
- Create fake secrets and pretend they are valid.
- Disable secret validation to make a workflow pass.
- Generate a new keystore inside the CI workflow at build time (this would
  break update compatibility for all installed users).

The agent must add or verify `.gitignore` entries such as:
```gitignore
*.keystore
*.jks
*.pem
keystore.properties
local.properties
__SECRETS_TO_COPY.txt
release.keystore
keystore_base64.txt
key.pem
cert.pem
ci.keystore.base64
ci-signing.env
```

---

## 10. Pull request safety
The release workflow must not require secrets for pull requests from forks.
If the repository needs CI checks for pull requests, the agent should create
or maintain a separate workflow such as `.github/workflows/android-ci.yml`
that only performs non-release builds (e.g., `gradle assembleDebug` with the
same fallback launcher as section 8).

---

## 11. Verification checklist
After implementing changes, the agent must verify:
1. Vazirmatn font is integrated and applied to Typography/Themes (if Persian
   text exists).
2. The Gradle build files parse correctly.
3. Gradle execution follows 15.1/15.3: wrapper is optional and must pass a
   `./gradlew --version` health-check; system `gradle` fallback is always
   available.
4. The GitHub Actions YAML is valid.
5. `versionCode` is monotonic and never reduced.
6. Release signing uses environment variables with the priority order from
   15.2.
7. The workflow fails clearly if no signing configuration exists.
8. `.gitignore` prevents committing secrets.
9. Existing `applicationId` has not changed.
10. ABI outputs are generated as expected.
11. Secrets are provisioned via Path A only (`gh secret set`), and the chosen
    path is reported to the maintainer.
12. **Repository visibility is detected and respected (section 0.6).**
13. **Zero keystore material, base64-encoded or otherwise, exists in the
    repository tree or any commit in history.**
14. **Zero binary assets (e.g., `.ttf`) exist in the repository tree; font
    binaries are materialized at build time per 4.5/15.5.**

---

## 12. Definition of Done
The task is complete when:
- [ ] Pushing to `main` or `master` builds the Android app automatically.
- [ ] Every push to `main` publishes a stable GitHub Release that becomes
      `Latest`.
- [ ] Version tags starting with `v` create releases named after the tag.
- [ ] Release APKs are built for the selected ABIs plus a universal APK.
- [ ] Artifacts are uploaded to a GitHub Release (NO debug APKs).
- [ ] The release uses a version name derived from tag or commit count.
- [ ] The `versionCode` is higher than previous builds.
- [ ] The app is signed with one stable keystore stored in GitHub Secrets.
- [ ] Vazirmatn font is correctly applied to Persian/RTL texts.
- [ ] Existing installed app can update if the same keystore and
      applicationId are used.
- [ ] No secret is present in source control or logs.
- [ ] The workflow fails clearly when no signing configuration exists.
- [ ] **Zero keystore material is committed to the repository.**

---

## 13. Behavior when uncertain
If the agent encounters any of the following, it must stop and ask a human
maintainer:
- Existing app already published with unknown signing key.
- Existing `versionCode` higher than the proposed future values.
- Multiple application modules with unclear release target.
- Product flavors with different application IDs.
- Evidence that changing the keystore would affect real users.
- Unclear whether Google Play App Signing is used.
- **Ambiguity about repository visibility (Public vs Private).**
- **Evidence that a private-repo Path C keystore has ever been committed to
  a public fork or public clone of this repository.**
- **Any prior keystore material in commit history of this repository** —
  requires the leak remediation sequence in 15.4 before any release.
- **Inability to add a required binary asset (e.g., font) in a web IDE** —
  follow the base64 protocol in 4.5; never silently skip.

Do not guess in security-critical or release-critical situations.

---

## 14. Final agent summary requirement
After completing the work, the agent must output a summary containing:
1. Files changed/created (including UI/Typography updates).
2. Status of Secret Provisioning (Path A confirmed; B and C forbidden).
3. Current versioning policy.
4. Confirmation that Vazirmatn is applied (or not applicable).
5. **Detected repository visibility (Public) and signing policy applied.**
6. Any warnings about existing users, signing, or versionCode continuity.
7. Confirmation that commit history is clean (no leaked material).

---

## 15. Hardened CI Rules

### 15.1 Gradle Wrapper Rule
- This repository may or may not contain the Gradle wrapper (`gradlew`,
  `gradle/wrapper/*`).
- Workflows MUST NOT assume `./gradlew` exists. Always use the health-check
  launcher:
  `if [ -f ./gradlew ]; then chmod +x ./gradlew; if ./gradlew --version >/dev/null 2>&1; then GRADLE_CMD="./gradlew"; else GRADLE_CMD="gradle"; fi; else GRADLE_CMD="gradle"; fi`
- Keep an existing valid wrapper if present. Only commit wrapper files from a
  trusted environment where the jar integrity can be verified; never from a
  web IDE.

### 15.2 No Throwaway Keys Rule
- CI must NEVER generate a new keystore at build time. A per-run random key
  breaks update compatibility forever.
- Signing priority: (1) GitHub Secrets `KEYSTORE_BASE64` etc., (2) otherwise
  **FAIL**. No committed fallback is permitted in this public repository.
- Once a signing identity is established in a repository, it is FROZEN: never
  rotate, regenerate, or delete it, **except when a leak is confirmed (see
  15.4).**
- If a previous release was signed with a lost throwaway key, warn the
  maintainer that installed users must reinstall once; all future releases
  must use one stable key.

### 15.3 Binary Files Rule (web-IDE limitation)
- NEVER commit binary build tooling files (e.g.,
  `gradle/wrapper/gradle-wrapper.jar`) from a web environment; they get
  corrupted and fail GitHub's wrapper validation.
- CI must build with the runner's system Gradle when the wrapper is absent or
  broken.
- Keep `validate-wrappers: false` in `gradle/actions/setup-gradle`.

### 15.4 Public Repository Security Rule
- In a **public repository**, committing keystore material to Git is a
  CRITICAL security vulnerability equivalent to publishing the signing key
  to the Internet. Even after `git rm`, the key remains in commit history
  and can be extracted by anyone.
- Required remediation sequence when a leak is detected in a public repo:
  1. Generate a NEW keystore with fresh credentials.
  2. Upload the new keystore to GitHub Secrets via `gh secret set`.
  3. Delete the old keystore files from the working tree.
  4. Rewrite commit history to purge the leaked files (e.g.,
     `git filter-repo --invert-paths --path <file>` or BFG Repo-Cleaner).
  5. Force-push the rewritten history.
  6. Warn all users that they must reinstall once; subsequent updates will
     work normally with the new key.
  7. Record the rotation in section 16 with the rotation date and reason.
- **Rule 15.4b**: If this project is ever published to Google Play or becomes
  commercial, FIRST migrate the signing identity to GitHub Secrets or Play
  App Signing and rotate the key before any other change.

### 15.5 Binary Assets Rule (web-IDE binary corruption)
- Binary assets (e.g., .ttf fonts) committed through AI Studio are silently
  corrupted: the web commit pipeline re-encodes binary bytes as text (GitHub
  then renders them as multi-line text; sizes inflate; OS font validators
  reject them; Android crashes at first font render).
- NEVER commit binary asset files from AI Studio. Only all-text strategies
  are allowed for fonts and other binaries:
  (a) commit base64 TEXT files + a Gradle decode step that materializes the
      real binary at build time (decoded outputs are gitignored), or
  (b) downloadable fonts (font-provider XML), or
  (c) CI-side fetch from a pinned official URL with checksum verification.
- A release that crashes on launch right after adding a binary asset is
  presumed to be this corruption until proven otherwise.
- PROVEN DEFAULT (2026-08-07, Cartino v0.1.9): option (a) base64+decode is the
  only asset pipeline verified end-to-end in AI Studio (device-verified
  Vazirmatn, zero binaries in git). Direct `.ttf` commits caused a launch
  crash and are classified as a security-adjacent defect.

---

## 16. Verified State Record (living, per-repository)
This section is a living record, NOT hardcoded project memory. It works in
ANY repository with zero edits:

1. BEFORE first verification: this section is empty and imposes no
   repository-specific constraints. Treat sections 1-15 as the target state.
2. AFTER the first successful CI run AND a verified on-device install/update
   test, the agent MUST fill the template below with this repository's real
   values, and keep it updated whenever the maintainer approves a change.
3. FROZEN once recorded: no agent may change the recorded applicationId,
   signing identity, versionCode base, or release channel policy without
   explicit maintainer approval. An established signing identity must NEVER
   be rotated, regenerated, or deleted, **except under section 15.4 in
   response to a confirmed leak.**

**Verified State Record (populated after first verified release & on-device install/update):**
```
- Repository: KhtaAi/ketabkhan
- Visibility: Public
- applicationId (frozen): com.ketabkhan.app
- Signing identity: GitHub Secrets KEYSTORE_* (created 2026-11-18); certificate SHA-256 fingerprint: 63:17:D6:79:A7:88:2E:A8:D2:5C:78:EA:CD:18:9A:15:96:ED:81:21:CC:0C:89:25:18:2A:B9:B3:75:13:D1:8B
- versionCode formula: BASE_VERSION_CODE=100000 + commit count
- Release channel: stable per push (prerelease: false)
- Gradle execution: system gradle fallback (pinned 9.3.1)
- Wrapper policy: forbidden due to web-IDE binary corruption (properties only, no jar)
- Font pipeline: Vazirmatn via base64 TEXT + build-time decode
- Last verified OTA update test: 0.1.11 -> 0.1.13, 2026-12-08, device: Samsung SM-G973F, Android 12, arm64-v8a
- Key rotation history: (empty — no leak, identity frozen)
```

---

## 17. Single-Writer Rule (AI Studio as source of truth)
- This project is developed exclusively in Google AI Studio. AI Studio is the
  ONLY place that creates commits and pushes to GitHub. Every push to `main`
  automatically publishes a release; no manual release steps are needed.
- Local clones are READ-ONLY: only `gh` commands (secrets, runs, releases) and
  inspection are allowed. `git commit`, `git push`, and history rewrites from
  any local machine are FORBIDDEN; any commit created outside AI Studio
  permanently diverges the workspace (GitHub → AI Studio sync is impossible).
- Version tags must be created server-side (GitHub Web UI tag creation, or
  `gh release create --target main`), never via local `git push --tags`.
- Do NOT re-import this GitHub repository into a new AI Studio project (AI
  Studio demands a fresh repository and creates a vicious cycle); always
  continue in the original connected AI Studio project.
- If the remote ever diverges from AI Studio's history, a one-time
  reconciliation (force-resetting `main` to AI Studio's last known commit)
  requires explicit maintainer approval and must not be repeated.

---

## 18. Asset Integrity & Hygiene Rules (Anti-Fake & Validation Standards)
Per section 0.5, the following rules are strictly enforced across all build,
test, and release stages:

### 18.1. Zero Fake/Synthetic Assets Rule
- The agent MUST NEVER create or substitute synthetic, placeholder, or fake
  binary assets (fonts, keystores, TTS models, images, or audio files) in order
  to make a build or test pass.
- If a required binary asset is missing from the repository, the agent MUST
  stop, report the exact missing asset to the maintainer, and wait for the
  official asset via the approved text/Base64 or user-selection protocol.

### 18.2. Decoded Binary Asset Validation Rule
- Every build-time `base64 -> binary` pipeline (including
  `decodeVazirmatnFonts`) MUST validate both the Base64 payload and the decoded
  output's magic bytes/signature, minimum size, and internal container/table
  structure before wiring it into build outputs.
- Any invalid, empty, truncated, or corrupted decoded asset MUST fail the build
  immediately with a clear, actionable message naming the broken file, error
  type, and required maintainer action; silent bypass or fallback (e.g., to
  `FontFamily.Default`) is strictly forbidden.

### 18.3. Temporary Test Artifact Cleanup Rule
- Any temporary file created exclusively for automated verification or testing
  MUST be deleted before finishing the same phase or turn.
- Before reporting completion, the agent MUST inspect the repository tree and
  explicitly prove that zero temporary, fake, or untracked binary artifacts
  remain.

---

## 19. Hardened CI Alignment & SDK License Rules
Per section 0.5, the following CI environment rules apply to all workflows:

### 19.1. CI Toolchain Alignment Rule
- The workflow's `JAVA_VERSION` and pinned Gradle version (`setup-gradle`) MUST
  be aligned with the verified build environment where compilation and unit
  tests passed, and MUST satisfy the active AGP's minimum Gradle requirement.
- Pinning the Gradle version in `setup-gradle` supplements—and NEVER replaces—the
  wrapper health-check launcher (`./gradlew --version` check with fallback to
  system `gradle` and `validate-wrappers: false` per section 15.1 / 15.3).

### 19.2. Android SDK License Acceptance Rule
- When `compileSdk` targets an API level with a minor revision or newer platform
  components, CI workflows MUST include a pre-build SDK license acceptance step
  (`sdkmanager --licenses`) without hardcoding exact SDK component revisions,
  allowing AGP to install the required platform and build-tools automatically.

---

## 20. Persian PDF Extraction Quality, ZWNJ Restoration & Cache Versioning Rules
Per section 0.5, real-device validation of Persian PDF extraction established the
following permanent standards:

### 20.1. Real-Book Validation & Multi-Candidate Scoring Rule
- Persian PDF extraction MUST NOT rely solely on synthetic text or a single
  `PDFTextStripper` pass.
- Primary extraction (`sortByPosition = true` with kerning tolerances tuned to
  preserve ZWNJ) MUST be evaluated by a deterministic readability scorer; when
  weak or corrupted signals appear (e.g., broken prefixes, guillemet mismatch,
  digit-letter adhesion, or replacement chars), a stream-order fallback pass
  (`sortByPosition = false`) MUST be evaluated and only the higher-scoring
  candidate kept.

### 20.2. High-Confidence Reading-Order Repair Rule
- RTL visual/word-order repair and guillemet mirroring (`»...«` -> `«...»`) MUST
  enforce a strict high-confidence gate: never invert or scramble valid or
  ambiguous prose lines when structural reversal signals are absent or the score
  margin is insufficient.

### 20.3. Morphological ZWNJ & Spacing Restoration Rule
- Morphological restoration of ZWNJ (`می‌`/`نمی‌`, shifted `آ` compounds,
  `ها`/`های`/`هایی`/`ترین`/`تر`, `هٔ`, enclitics) and digit-to-letter spacing
  MUST operate as pure, deterministic Kotlin with explicit exception-word
  protection (`میز`, `میدان`, `میل`, `میهن`, `نمک`, etc.) and zero binary models.

### 20.4. Raw/Cleaned Diagnostic Storage & Cache Schema Versioning Rule
- Per-page caches MUST store both the selected `rawText` and `cleanedText` alongside
  an explicit extraction schema version (`cacheSchemaVersion`).
- Whenever extraction logic upgrades cleanly in a breaking or diagnostic way,
  increment the schema version, flag legacy caches (`version < current`) as
  needing re-extraction (`needsReextraction`), and provide an in-place
  re-extraction action against the locally stored PDF without forcing the user to
  re-pick the document via SAF.

---

## 21. Glyph/Ligature Integrity, Layout Metadata & Structure-Aware Reading Plan Rules
Per section 0.5, Phase 5 structural and typographic validation established the
following permanent standards:

### 21.1. Atomic Ligature & Trailing-Glyph Integrity Rule (`لا` Ligature)
- Primary PDF text extraction MUST process each PDF `TextPosition` as an atomic
  glyph unit and sort line units strictly by physical horizontal coordinates for
  RTL lines (while keeping embedded LTR/digit spans ordered ascendingly), rather
  than delegating multi-character ligature glyphs (`لا`, `\uFEFB`, `\uFEFC`) to
  Bidi-reversed string buffers that invert `لا` into `ال` (`میلانی` → `میالنی`).
- Post-extraction restoration MUST NEVER perform blind global `"ال" -> "لا"`
  replacements; legitimate Arabic/Persian `ال` tokens (`الله`, `الف`, `الان`,
  `الم`, `سالم`, `تالیف`) MUST remain protected unless explicit glyph-inversion
  metadata or an unambiguous dictionary match applies.
- Detached single trailing Persian letters (`پسر`, `دین`, `تحرک`) caused by
  kerning splits MUST be resolved via horizontal gap measurement against normal
  word-space thresholds while preserving valid standalone single-letter words
  (such as `و`).

### 21.2. Line Layout & Typography Metadata Extraction Rule
- Page extraction MUST capture physical line metadata alongside text, including
  baseline `Y` coordinate, `minX`/`maxX` bounds, median/max font size (`sp`),
  bold font descriptor/name detection, line character count, and page zone
  (`TOP`, `MIDDLE`, `BOTTOM`), enabling downstream structure analysis without
  re-parsing rendered pages.

### 21.3. Labeled Structural Block Preservation Rule (No Silent Stripping)
- Extracted pages MUST preserve structural roles as typed `DocumentBlock`s
  (`PAGE_TITLE`, `SUBTITLE`, `TOC_ENTRY`, `CENTERED_SHORT_LINE`,
  `BODY_PARAGRAPH`, `FOOTNOTE`, `HEADER`, `FOOTER`, `PAGE_NUMBER`,
  `REFERENCE_MARK`, `EMPTY`).
- Repeating headers, footers, page numbers, footnotes, and centered standalone
  lines (e.g., dedications/poetry) MUST be explicitly tagged and stored in the
  versioned cache—NEVER silently deleted or flattened into an undifferentiated
  body stream.

### 21.4. Structure-Aware Reading Plan Contract Rule
- Before TTS synthesis, a user-selected page range and persistent `ReadingSettings`
  MUST be compiled deterministically into an ordered `ReadingPlan` of
  role-tagged `ReadingItem`s (with per-role pause durations such as
  `SHORT`/`MEDIUM`/`LONG` after titles, TOC announcements such as `فهرست کتاب`
  with `عنوان، صفحهٔ …`, and explicit `SkippedReadingBlock` records explaining
  skipped metadata) so the downstream TTS runtime receives structured cues.

---

## 22. Word Boundary Calibration & Asymmetric Spacing Rule (Phase 6)
To prevent real spaces between Persian words from collapsing into ZWNJ or disappearing entirely (e.g. «درآنروزگار», «برایاجرایقانونی», «رااجباریمیکرد», «وبسیاری», «بهرغم», «هنوزشناسنامه», «بیستونهرروزه»), the extraction and text cleaning pipeline MUST adhere to the following standards:

### 22.1. Multi-Tier Reference Space Width Calibration
- Inter-glyph horizontal gap analysis MUST calibrate the reference space width (`spaceWidthPt`) in the following priority order:
  1. Font space character advance inspection from `TextPosition.widthOfSpace` when sufficient valid glyphs exist.
  2. Dominant positive gap clustering fallback across the line segments.
  3. Standard typographic fraction of the median font size (`avgFont * 0.28f`).

### 22.2. Asymmetric Gap Classification (3-Bucket Rule)
- Inter-segment visual gaps MUST be classified into 3 distinct buckets:
  1. **Bucket 1 (Tight Kerning):** `gap <= tightKerningLimit` → Strict JOIN (`""`).
  2. **Bucket 2 (Intermediate Zone):** `tightKerningLimit < gap < fullSpaceThreshold` → ZWNJ (`\u200C`) permitted **ONLY** when an unmistakable Persian morphological affix pattern matches (e.g., prefix `می`/`نمی`, suffixes `ها`/`های`/`تر`/`ترین`, high-frequency compound prefixes like `نوش`/`خوش`/`هم`).
  3. **Bucket 3 (Full Space):** `gap >= fullSpaceThreshold` → Full Word Space (`" "`).
- **Conservative Asymmetry Mandate:** In ANY ambiguous or unconfirmed condition within intermediate gaps, the decision MUST strictly default to FULL SPACE (`" "`) — never ZWNJ and never glued.

### 22.3. Lexical Safety Net & Protected Exception List
- A robust lexical post-processor (`PersianWordBoundaryRestorer`) MUST restore known glued multi-word expressions («درآنروزگار» → «در آن روزگار», «برایاجرایقانونی» → «برای اجرای قانونی», «رااجباریمیکرد» → «را اجباری می‌کرد», «وبسیاری» → «و بسیاری», «بهرغم» → «به رغم», «هنوزشناسنامه» → «هنوز شناسنامه», «بیستونهرروزه» → «بیستون هر روزه»).
- A comprehensive protected exception list («میدان», «میان», «میوه», «میز», «میزبان», «میل», «میلاد», «میهن», «میخ», «مینا», «نمک», «نماز», «نمونه», «نمودار», «نمایش», «تنها», «انتها», «اشتها», «بها», «رها», «گواه», «شاه», «آشیانه», «شناسنامه», «بهار» etc.) MUST NEVER be split by prefix rules.

### 22.4. Scorer Penalty & Cache Version 4 Upgrade
- Extraction candidate evaluation (`PersianExtractionScorer`) MUST heavily penalize abnormally long tokens (>16 characters without space), glued function words, and excessive ZWNJ:space ratios, while favoring natural word spacing distributions.
- Cache schema version MUST be upgraded to `4`, serializing `PageSpacingMetrics` (`referenceSpaceWidthPt`, `referenceSource`, `medianGapPt`, `fullSpaceCount`, `zwnjCount`, `gluedJoinCount`) per page. Outdated v1..v3 caches trigger transparent re-extraction without deleting stored user books.

---

## 23. Intra-Word ZWNJ Integrity, Compound/Number-Word Restoration & Block Script Direction Rules (Phase 7)
Per section 0.5, Phase 7 intra-word ZWNJ and Bidi display hardening established the following permanent standards:

### 23.1. Uniform Plural & Affix ZWNJ Symmetry Rule
- Morphological restoration in `PersianZwnjRestorer` MUST apply `ها`/`های`/`هایی` plural ZWNJ uniformly across all valid Persian nouns (never restricting `های`/`ها` to a small hardcoded stem whitelist while only exempting verified protected non-split words such as `بها`, `رها`, `تنها`, `انتها`, `اشتها`, `گواه`, `شاه`, `بهار`, `صدا`, `جدا`, `خدا`, `شما`, `آنها`, `اینها`).
- Supported intra-word ZWNJ forms MUST cover:
  - Noun + plural suffixes (`سیستمهای` → `سیستم\u200Cهای`, `نادانستههای` → `نادانسته\u200Cهای`).
  - Prefix `بین` + noun/adjective (`بینالمللی` → `بین\u200Cالمللی`).
  - Prefix `به` + known compound second parts (`بهاستثنای` → `به\u200Cاستثنای`, `بهویژه` → `به\u200Cویژه`) while keeping standalone preposition `به` separated by a full space (`به تهران`, `به رغم`).
  - Indefinite suffix `ای` on `ی`-ending or silent-`ه` stems (`ایرانیای` → `ایرانی\u200Cای`, `خانهای` → `خانه\u200Cای`) while protecting authentic stems (`دریای`, `دنیای`, `رویای`, `جغرافیای`).
  - Compound connector `و` between known compound parts (`گفتوگو` → `گفت\u200Cوگو`, `رفتوآمد` → `رفت\u200Cوآمد`).
- Pipeline ordering: `PersianWordBoundaryRestorer` MUST execute before `PersianZwnjRestorer` and MUST preserve ZWNJ in recognized `به\u200C...` compounds so boundary normalization never strips valid intra-word ZWNJs.

### 23.2. Pure Compound Dictionary & Number-Word Splitter Rule
- `PersianCompoundDictionary` MUST perform exact-token dictionary mapping (never blind substring replacement inside longer stems) for controlled glued Persian compounds (`نقلقول`, `روبهرو`, `گفتوگو`, `رفتوآمد`, `بینالمللی`, `بهاستثنای`, `بهویژه`, `همچنین`, `هیچگاه`, `هیچوقت`, `کتابخانه`, `دانشگاه`, `پژوهشگاه`, `روششناسی`).
- `PersianNumberWordSplitter` MUST parse glued Persian number-word sequences (`بیستونهروزه` → `بیست\u200Cونه روزه`), joining numeric components with `\u200Cو` and separating a trailing non-number adjective/noun by a full space, while leaving non-number lookalikes (`سیستمهای`, `بیستونهرروزه`, `دولت`) completely untouched.

### 23.3. Block Script Classification, UI-Only Bidi Isolation & Reading Exclusion Rule
- `DocumentStructureAnalyzer` MUST tag every `DocumentBlock` with `BlockLanguage` (`PERSIAN`, `LATIN`, `MIXED`) by Persian-Arabic vs. Latin letter ratio, persisted in cache schema version `5` (triggering transparent re-extraction for `v1`..`v4` caches without deleting stored books).
- UI components (`BookBlockComponents`, `BookScreenSections`) MUST render `LATIN` blocks with explicit `LayoutDirection.Ltr` and `TextDirection.Ltr` so trailing English punctuation remains at the right end (`"...from the author."` never `".permission..."`), and apply Unicode Bidi directional isolates (`\u2066` LRI / `\u2069` PDI) ONLY at display time for embedded Latin spans in `PERSIAN`/`MIXED` blocks—NEVER mutating stored logical `block.text`.
- `ReadingPlanBuilder` MUST skip `BlockLanguage.LATIN` blocks by default with a clear Persian skip reason (without skipping `BlockLanguage.MIXED`), controlled by a persistent `"خواندن متن لاتین"` (`readLatinBlocks`, default `false`) toggle in `ReadingSettings`, `ReadingSettingsRepository`, and `ReadingSettingsSheet`.

---

## 24. Inline Reference Formatting, Bidi Display Isolation, Numbered Headers & Compound Dictionary Expansion (Phase 8)
Per section 0.5, Phase 8 established the following permanent standards:

### 24.1. Inline Reference Marks & Display Isolation
- Inline reference marks (`[n]`, `(n)`, raw superscript `n`) in `PersianTextCleaner` MUST bind tightly to the preceding word without space, and have a full space before the following word (`رسمی[2] او`).
- In UI display (`BidiDirectionIsolator`), reference marks MUST be wrapped in Unicode Bidi directional isolates (`\u2066` LRI / `\u2069` PDI) so square brackets do not flip in RTL contexts (`[1]` instead of `]1[`), without mutating cached logical text.
- `ReadingPlanBuilder` MUST strip reference marks from spoken TTS text by default (`"[2]"`) while keeping them visible in text views.
- Standalone single-reference/short-number blocks MUST be categorized by vertical zone: bottom zone → `REFERENCE_MARK` or `FOOTNOTE`, top/bottom single-digit → `PAGE_NUMBER`. `REFERENCE_MARK` label in Persian is `"علامت ارجاع"` and is skipped by default in `ReadingPlanBuilder` (listed in `skippedBlocks` with reason `"علامت ارجاع پیش‌فرض خوانده نمی‌شود"`).

### 24.2. Numbered Header Detection
- `DocumentStructureAnalyzer` MUST normalize all digits (Persian & Latin) to a uniform marker (`#`) *before* repeating header/footer frequency counting (so `"در جستجوی رضاشاه ۲"` and `"در جستجوی رضاشاه ۳"` match as a repeating `HEADER` rather than `SUBTITLE`).

### 24.3. Compound Dictionary & Spaced Normalisation Expansion
- `PersianCompoundDictionary` and `PersianZwnjRestorer` MUST support expanded compounds (`راهحل`, `عقبمانده`, `عقبماندگی`, `عقبافتادگی`, `دستکم`, `کمکم`, `یکباره`, `همهجا`, `همهکس`, `آبوهوا`, `دستاندرکاران`) and normalize spaced variations (`"عقب مانده"` → `"عقب‌مانده"`, `"دست کم"` → `"دست‌کم"`, etc.), while preserving `سرانجام` as a single fused word.
- Dropping diacritics / tashkeel (`معمولاً` → `معمولا`) is an intended and correct normalization; never report as an error.
- Cache schema version MUST be upgraded to `6`. Outdated `v1`..`v5` caches trigger transparent re-extraction from local PDF without deleting library books.

---

## 25. Top Control Bar Segmented Layout & Narrow-Width Verification Rule
Per section 0.5, the following UI layout rule is permanently enforced across all
segmented controls and action bars:

- لیبل سگمنت‌ها همیشه تک‌خطی با Ellipsis و لیبل کوتاه؛ هر ردیف سگمنت تمام‌عرض با وزن مساوی؛ حداقل ارتفاع ۴۸dp؛ دکمه‌های اقدام هرگز داخل ردیف سگمنت چپانده نشوند؛ هر تغییر چیدمان باید تست رندر در عرض کم داشته باشد.

---

## 26. Audio Model Asset Protocol (پروتکل دارایی مدل صوتی)
Per section 0.5, Phase 9 voice-model import and management established the following
permanent rules:

1. **Zero Repository Model Commits (No Bundled Models):** TTS model weights,
   tokenizers, voice reference `.wav` files, or `.so` runtimes MUST NEVER be
   committed to the repository or bundled inside APK/AAB assets (both SAF imports
   and Hugging Face downloads store packages solely in app-private storage at
   runtime).
2. **Offline-First Operation With SAF & Explicit Hugging Face Import Only:** The
   application operates strictly **offline-first («آفلاین‌محور»)** without broad
   storage permissions (`READ_EXTERNAL_STORAGE`, `MANAGE_EXTERNAL_STORAGE`,
   `READ_MEDIA_*`), `FOREGROUND_SERVICE`, or `POST_NOTIFICATIONS`. Voice models
   are acquired exclusively either from user-selected device storage via system SAF
   pickers (`ACTION_OPEN_DOCUMENT_TREE` for folders and `ACTION_OPEN_DOCUMENT` for
   `.zip` archives, with Zip-Slip path traversal checks and entry/size caps) OR via
   explicit user-initiated download strictly from the Hugging Face domain
   (`huggingface.co`) under the `INTERNET` permission—with zero background telemetry,
   auto-checkers, or unrelated network requests—preceded by available free-space
   verification, background cancellation, and full cleanup on abort or failure.
3. **Mandatory Pre-Acceptance Structural & Header Validation:** Every imported model
   package (including `phonon/` directory layouts) MUST pass deterministic
   validation before acceptance, rejecting incomplete or malformed packages with
   an actionable Persian error naming the failing file:
   - Weights `.safetensors` (root or `model/`) >= 50 MB with a valid 8-byte
     little-endian JSON header length consistent with file size and valid JSON
     header payload.
   - Tokenizer (`tokenizer.model` or valid `tokenizer.json`).
   - Configuration (`config.yaml` or valid `config.json`).
   - At least one reference voice `.wav` whose first 4 bytes match `RIFF`.
4. **Mandatory Non-Commercial License Confirmation:** Before the first model
   import or download, a persistent confirmation sheet MUST inform the user that
   the `cilla` / `Pocket-TTS` family models carry a non-commercial (`CC BY-NC 4.0`)
   gated license, that obtaining Hugging Face access and respecting non-commercial
   terms is the user's responsibility, and that models are never committed to the
   public repository. Import and download MUST remain blocked until accepted.
5. **Zero Synthetic Model or Audio Substitution:** Neither production code nor tests
   may generate placeholder `.safetensors` weights or `.wav` voices inside the
   repository or runtime model store as silent fallbacks when an asset is missing
   or invalid; unit/Robolectric tests MUST construct any ephemeral byte fixtures
   strictly in memory or JUnit `TemporaryFolder` and leave zero binary artifacts in
   the repository tree.

---

## 27. Model Download Protocol (پروتکل دانلود مدل)
Per section 0.5, Phase 10 in-app Hugging Face model download integration established
the following mandatory security, reliability, and hygiene rules:

1. **User Access Token Confidentiality & Ephemeral Default:**
   - The user's Hugging Face personal access token is a **sensitive secret**. It
     MUST NEVER be logged (`Log.*`), included in exception messages, displayed in
     model manifests/titles, or appended to URLs or query parameters.
   - HTTP authentication MUST send the token exclusively via the `Authorization:
     Bearer <token>` header ONLY to Hugging Face hosts (`huggingface.co` / `hf.co`)
     and MUST strip the `Authorization` header on any cross-host CDN/S3 redirect.
   - Persistence («به‌خاطر سپردن توکن») MUST default to **OFF** (memory-only for
     the active ViewModel session and wiped in `onCleared()`). If explicitly
     enabled by the user, the token MUST be stored only in app-private storage
     (encrypted with Android Keystore AES-GCM when available) alongside an explicit
     one-tap «پاک کردن توکن ذخیره‌شده» action.
2. **Domain Isolation & Zero Unrequested Network Traffic:** The `INTERNET`
   permission MUST be used solely for explicit user-triggered repository tree
   discovery and model file download from Hugging Face domains. No analytics,
   update pings, Crashlytics, or background network sync may be initiated.
3. **Revision Pinning & Filtered Plan Preview Before Download:**
   - The download client MUST support pinning a branch/tag or explicit commit SHA
     (`revision`, defaulting to `main`) and safely extract `owner/repo` from full
     `huggingface.co` URLs while rejecting arbitrary external hosts and unsafe
     relative paths (`..`, leading `/`, `\`, NUL bytes).
   - Default component filtering MUST select only `phonon/` assets and `prompts/*.wav`
     reference voices while excluding `samples/`, Python scripts (`*.py`), and
     README/documentation files, unless overridden by the user.
   - Before any file bytes are downloaded, the UI MUST present the filtered file
     list, per-file/total sizes, Wi-Fi recommendation, and free-space check, blocking
     execution if device storage is insufficient and awaiting explicit user
     confirmation.
4. **Sequential Resumable Transfer & Full Abort Cleanup:** Files MUST be downloaded
   sequentially on `Dispatchers.IO` with per-file and overall progress, HTTP `Range`
   resume where supported, up to 3 backoff retries for transient failures, `keepScreenOn`
   protection during active transfer, and instant coroutine cancellation. Any abort,
   error, or cancellation MUST immediately delete all `.staging_*` and `.part`
   temporary artifacts (while allowing immediate salvage of verified files and valid
   `.part` prefixes into the managed single-active `.resume_cache` per Section 37).
5. **Mandatory Size, SHA-256 & Structural Verification:** Every downloaded LFS/linked
   file MUST match its expected size and SHA-256 digest (when provided by Hugging
   Face metadata or `X-Linked-ETag`), and the complete staged directory MUST pass
   `ModelPackageValidator` (Section 26.3) before registration in `TtsModelRepository`
   with `HUGGING_FACE` source, `sourceRepoId`, `sourceRevision`, and `importedAtMillis`.
   Offline unit/Robolectric tests MUST use a local loopback `HttpServer` and never
   hit the live internet.

---

## 28. Package Completeness, Multi-Issue Validation, Token Hardening & Build Health (Phase 11)
Per section 0.5, Phase 11 diagnostics and download-completeness fixes established the
following permanent rules:

1. **Download Plan Package Completeness (Root Metadata & Weight Fallback):** The
   default Hugging Face download filter MUST include root repository tokenizer and
   configuration files (`tokenizer.model`, `tokenizer.json`, `config.yaml`,
   `config.json`, and matching tokenizer/config metadata in repository root or
   `model/`) alongside `phonon/` assets and `prompts/*.wav` voices, while continuing
   to exclude `samples/`, Python scripts, README/docs, and VCS metadata. If `phonon/`
   contains no `.safetensors` weights file, root/model `.safetensors` weights MUST
   be promoted automatically into the download plan.
2. **Comprehensive All-Defects Validation & Real Resolved Path Recording:**
   `ModelPackageValidator` MUST evaluate all required categories (weights, tokenizer,
   config, and every `.wav` reference voice) in a single pass and report every
   missing or malformed file together in Persian with actionable remediation—never
   stopping at the first missing component. Valid packages MUST resolve tokenizer and
   config across root, `model/`, `tokenizer/`, `phonon/`, and `phonon/model/`, and
   record exact discovered relative paths in `ModelManifest`.
3. **Strict Prohibition on Plaintext Token Fallback (`HfTokenStore`):** Persistent
   saving of a Hugging Face personal access token is permitted **strictly** when
   authenticated encryption via Android Keystore (`AES/GCM/NoPadding`) is
   available. Plaintext, unencrypted Base64, or `MODE_PRIVATE` fallback storage is
   strictly forbidden: if Android Keystore encryption is unavailable, persistence
   MUST be refused with a clear Persian notice keeping the token solely in active
   session memory, and any legacy non-Keystore entry MUST be wiped immediately.
4. **Sanitized Diagnostics Screen & Clipboard Safety:** The «درباره و تشخیص» screen
   MUST report real runtime metadata (version name/code, `applicationId`, device
   manufacturer/model, Android version & API level, supported ABIs highlighting the
   primary ABI, first install vs last update timestamps with fresh/OTA badge, all
   three Vazirmatn font weights, model count/active name, and extraction cache
   schema version) formatted with Persian digits, and MUST strip or omit any
   sensitive secrets (tokens, private filesystem paths) from both UI and clipboard
   output.
5. **Post-Restore/Resolve Build-File Integrity Verification (`buildSrc`) & No `build`-Named Source Packages:** After any
   snapshot restore, conflict resolution, or merge, critical build helpers—especially
   `buildSrc/src/main/java/com/ketabkhan/fontvalidation/VazirmatnFontValidator.java`—MUST be
   verified present, non-empty, and passing compilation/tests before release, with
   file path and line count confirmed in the final report. Source code packages and
   directories MUST NEVER be named `build` (e.g., avoid `com/.../build/`), because
   snapshot/ignore filters matching `build/` silently drop files inside any `/build/`
   subdirectory across session restores.

---

## 29. Native TTS Runtime Protocol (پروتکل ران‌تایم نیتیو — Phase 12)
Per section 0.5, Phase 12 integration of the Phonon native runtime established the
following permanent build, FFI, runtime, and hygiene rules:

1. **Upstream Source Pinning:** The native Phonon C FFI library (`ptts-ffi`) MUST be
   pinned cleanly in CI to `gradium-ai/xn-ptts`, release tag `v0.8.1`, commit SHA
   `c59d579471b6fb5d90bff307ed109b55b6e2c294`. Any upstream bump MUST update the pinned
   tag and SHA together in `.github/workflows/android-release.yml` and re-verify the
   C ABI struct/callback layout in `PhononNativeBinding.kt`.
2. **CI-Only Native Compilation & Zero Committed Binaries:** Prebuilt `.so` libraries
   (such as `libptts_ffi.so`), Rust `target/` outputs, downloaded model weights, or
   synthesized audio clips MUST NEVER be committed to Git. `app/src/main/jniLibs/` and
   `*.so` remain ignored in `.gitignore` and `app/.gitignore`, while
   `.github/workflows/android-release.yml` builds `libptts_ffi.so` cleanly via
   `cargo-ndk` (gated by `BUILD_PHONON_NATIVE`) using NDK 27+/28+ with cached Rust
   toolchains and Cargo registries before `assembleRelease` / `bundleRelease`.
3. **16KB Page Alignment & ABI Feature Flags:** CI native builds targeting
   `arm64-v8a` and `x86_64` MUST pass `-C strip=symbols -C link-arg=-Wl,-z,max-page-size=16384`,
   with `+dotprod,+fp16` enabled on `aarch64-linux-android` so Android 15+ 16KB page-size
   devices load `libptts_ffi.so` without alignment errors.
4. **Safe Probing & Graceful Degradation (`PhononLibraryLocator`):** Loading `ptts_ffi`
   via JNA MUST catch `UnsatisfiedLinkError` and any probe failure cleanly without crashing
   the application (essential for local debug/preview builds lacking CI-built `.so` binaries).
   When absent, `TtsEngine` MUST report `TtsAvailability.Unavailable` with a clear
   Persian diagnostic message and keep audio playback controls disabled rather than falling
   back to network TTS or dummy audio.
5. **JNA ABI Safety & Minification Guard:** `PhononNativeBinding.kt` MUST preserve C ABI
   alignment (`Byte` for C `bool`, `Long` for 64-bit `size_t`, `@Structure.FieldOrder` on
   `PttsResultStruct`), keep JNA and callback classes protected in `app/proguard-rules.pro`,
   and leave release minification/shrinking disabled (`isMinifyEnabled = false`).
6. **Offline Execution, Thread Control & Language Negotiation:**
   - Native synthesis runs strictly **offline** against the validated active model package
     directory resolved from `ModelManifest` with ZERO additional Android permissions.
   - `RAYON_NUM_THREADS` is configurable across `1`, `2`, or `4` (default `2`) prior to
     model initialization.
   - Engine initialization MUST attempt `"fa"` first in `ptts_new`; if rejected by upstream
     phonemizer rules, it MUST fall back to `"none"` and record both `acceptedLanguageCode`
     and `languageResolutionReason` in `NativeEngineDiagnostics` for the Diagnostics screen.
7. **Sequential Role-Aware Playback & Resource Hygiene:** `ReadingPlaybackController` MUST
   stream synthesized 24 kHz mono 16-bit PCM frames sentence-by-sentence via `AudioTrack`,
   apply role-aware inter-item pauses (`TITLE`, `LIST_ITEM`, `BODY`), keep unimplemented
   features (MP3 export, background service) disabled, and release native handles via
   `ptts_free` on ViewModel clearance or engine teardown. Unit and Robolectric tests run
   offline using `PhononNativeInterface` doubles.
8. **Canonical Upstream Pinning, Shared Kill-Switch & Single-Source Build Helpers:**
   پین بالادستی باید از ref معتبر استخراج شود، نه حدس دستی (در گام `v0.8.1` مقدار commit هدف پس از dereference تگ annotated برابر `c59d579471b6fb5d90bff307ed109b55b6e2c294` است)؛ هر گام بیلد نیتیو باید تابع کلید خاموش‌سازی مشترک (`BUILD_PHONON_NATIVE == 'true'`) باشد؛ و هر فایل حیاتی بیلد باید تنها یک نسخهٔ canonical با package سازگار داشته باشد (`buildSrc/src/main/java/com/ketabkhan/fontvalidation/VazirmatnFontValidator.java`).

---

## 30. Checkpoint Resolution, Zero-Re-Download Migration & Authentic Benchmarks (Phase 13)
Per section 0.5, Phase 13 establishes the following permanent runtime, diagnostics,
and testing invariants:

1. **Structural Checkpoint Resolution (Never Pass Package Root):** The Phonon
   native runtime MUST NEVER be passed the model package root directory blindly.
   Checkpoint discovery MUST run structurally via `ModelCheckpointResolver`
   checking for a directory containing all four required artifacts simultaneously
   (JSON config, `.safetensors` weights, JSON tokenizer, and a voices subfolder
   with at least one reference audio file or `.safetensors` voice embedding —
   «دست‌کم یک فایل صوتی مرجع یا امبدینگ safetensors صدا») in the canonical
   order: `.` -> `phonon/model` -> `phonon` -> `model` -> breadth-first search up
   to depth 3. In the official `cilla-mini` layout, checkpoint voices reside as
   `voices/*.safetensors` inside `phonon/model`, whereas the `.wav` presence
   requirement applies strictly at full-package validation level (`prompts/`)
   and NOT inside the checkpoint directory itself.
2. **Import-Time & Load-Time Path Resolution (No Re-Download Required):** The
   resolved relative checkpoint path MUST be persisted in `ModelManifest`
   (`checkpointRelativePath`) and re-resolved/migrated automatically at engine load
   time whenever missing from older manifests so already-downloaded models work
   without re-downloading.
3. **Clean Language Negotiation & Exact Voice IDs:** `ptts_new` MUST attempt `"fa"`
   first and clear/consume any first-attempt native error before falling back to
   `"none"`; first-attempt `"fa"` errors MUST never be surfaced to users. Voices
   MUST use the exact string IDs reported by `ptts_voices` (`parisa`, `voice1`,
   `voice2`, etc.) without generating synthetic IDs such as `voice_1`.
4. **Zero Fabricated/Default Benchmark Numbers:** Mock, default, placeholder, or
   simulated metrics for model load time, TTFA, RTF, or speed multiplier are
   strictly forbidden. The «نتایج آزمایش صوتی» card MUST display
   «هنوز اندازه‌گیری نشده است» unless an actual synthesis round completed with
   real audio samples measured via wall-clock timers (`System.nanoTime()`), and
   Diagnostics MUST surface only live resolved relative checkpoint path, voice
   count, declared engine languages, and genuine post-synthesis measurements
   without leaking private paths or tokens.

---

## 31. نرمال‌سازی گفتاری فارسی فقط در مرز سنتز (فاز ۱۴)
Per section 0.5, Phase 14 establishes the following permanent runtime speech-text
boundary rules:

1. **Synthesis-Boundary Spoken Form (`PersianSpeechNormalizer`):** Because the
   Phonon runtime loads Persian checkpoints with language code `"none"` and has
   no upstream Persian G2P/phonemizer, every text sent to `ptts_speak` MUST pass
   through the pure, deterministic `PersianSpeechNormalizer` in Kotlin so that:
   - digits (Persian/Arabic/Latin), decimals (`٫`/`.`), percentages (`٪`/`%`),
     negatives (`-`), ordinals (`م`/`مین`), and slash-separated dates/fractions
     (`/`) are expanded to spoken Persian words;
   - punctuation, enclosures (`«»`, `()`, `[]`, `{}`, commas, semicolons, dots,
     dashes, etc.), tatweel, diacritics, ZWNJ (`U+200C`), zero-width chars, and
     bidi isolates are converted to spaces or removed so only spoken Persian
     letters (plus untouched Latin words) and single full spaces reach native
     inference;
   - hamza forms (`أ/إ/ٱ → ا`, `ؤ → و`, `ئ → ی`, standalone `ء` removed) and
     `هٔ`/`ۀ → هی` are normalized deterministically and idempotently;
   - sentences normalizing to an empty string MUST take the existing empty-sentence
     fast path (`TtsSynthesisEvent.Completed` with zero native calls);
   - per Phase 18 (section 35), `toSpokenSegments` partitions spoken output into
     pause-annotated segments (`300` ms clause / `450` ms parenthetical-ellipsis)
     only at the synthesis boundary while keeping `normalize()` space-joined and
     idempotent.
2. **Strict Separation From Display Text & Extraction Cache:** `PersianSpeechNormalizer`
   MUST run ONLY at the TTS synthesis boundary inside `PhononTtsEngine.synthesizeSentence`.
   Visible reader text, PDF extraction/cleaning pipelines, `BookRepository`,
   `ReadingPlanBuilder`/`ReadingItem.spokenText`, and UI sample text MUST NEVER
   be altered, and `CURRENT_EXTRACTION_SCHEMA_VERSION` MUST NOT be bumped.
3. **Mandatory Unit & Boundary Tests:** Pure JVM unit tests for all spoken-form
   conversions (including idempotence and punctuation-only empty output) and
   Robolectric boundary tests verifying `ptts_speak` receives normalized spoken
   text are mandatory before release.

---

## 32. شیت نمایش و بازهٔ سطح کتاب (فاز ۱۵)
Per section 0.5, Phase 15 establishes the following permanent book reader layout
and modal sheet interaction rules:

1. **Maximum Reading Canvas on Main Book Screen:** The primary book reader screen
   (`BookLoadedContent`) MUST dedicate maximum vertical space to reading content
   directly below the `TopAppBar`, with ZERO inline segmented control bars (`BookTopControlsBar`
   MUST NOT render directly in `BookLoadedContent`).
2. **Book-Level Display & Range Sheet:** Controls for `viewMode` (`FULL_PAGES` /
   `SELECTED_RANGE`), `displayFormat` (`STRUCTURED` / `PLAIN`), `textSource`
   (`CLEANED` / `RAW`), and opening the page range picker MUST live inside
   `BookDisplaySettingsSheet` behind a dedicated `TopAppBar` action icon
   (`book_display_settings_button`, positioned before `reading_settings_button`),
   applying changes immediately without draft buffering or extra persistence.
3. **Segmented Layout Invariants Inside Sheet:** `BookTopControlsBar` inside
   `BookDisplaySettingsSheet` MUST continue obeying all Section 25 rules (equal-weight
   rows, single-line ellipsized labels, `>= 48dp` touch targets, unchanged `testTag`s,
   and `BookControlBarLayoutRobolectricTest` green without modification).
4. **Non-Nested Modal Sheet Handoff:** Clicking `open_range_picker_button` inside
   `BookDisplaySettingsSheet` MUST dismiss `BookDisplaySettingsSheet` before
   opening `RangePickerSheet` (`showDisplaySettings = false` then
   `showRangePicker = true`); two `ModalBottomSheet` dialogs MUST NEVER stack on
   top of one another.

---

## 33. انتخاب نقطهٔ شروع پخش (فاز ۱۶)
Per section 0.5, Phase 16 establishes the following permanent playback start-point
architecture and UI invariants:

1. **Controller `startIndex` Support:** `ReadingPlaybackController.startPlayback(plan, startIndex)`
   MUST support non-zero starting indices and synthesize items strictly from
   `startIndex` onward without synthesizing earlier items.
2. **Reading Plan & Block-Level Entry Points:** Every `ReadingPlanItemCard` (`start_from_item_${item.order}`)
   and every readable block in structured cleaned mode (`PAGE_TITLE`, `SUBTITLE`,
   `BODY_PARAGRAPH`, `CENTERED_SHORT_LINE`, `TOC_ENTRY`, `FOOTNOTE` via
   `start_from_block_${block.id}` when `TtsAvailability.Ready`) exposes a play
   entry point that invokes `BookViewModel` and opens `ReadingPlaybackSheet`;
   non-readable/metadata blocks (`HEADER`, `FOOTER`, `PAGE_NUMBER`,
   `REFERENCE_MARK`, `EMPTY`) NEVER receive start buttons.
3. **Continuation Plan Without Range/View Mutation:** `startPlaybackFromBlock(blockId, pageNumber)`
   MUST build a continuation `ReadingPlan` on `Dispatchers.Default` from `pageNumber`
   through the last page of the book using current `readingSettings`, matching
   `sourceBlockId == blockId` or `sourceBlockId.startsWith("${blockId}_")`, and
   MUST NEVER mutate `rangeStart`, `rangeEnd`, `viewMode`, `displayFormat`, or
   `textSource`.
4. **Skipped-Block Fallback:** If the chosen block is skipped by current reading
   settings, playback falls back to the first readable `ReadingItem` on that same
   page (or index `0` if none exists on that page).
5. **Single Source of Truth for Progress Counter (`activePlaybackPlan`):**
   `BookViewModel.activePlaybackPlan` tracks the plan currently playing and serves
   as the primary source for `ReadingPlaybackSheet`'s counter and controls; stopping
   playback via `stopReadingPlayback()` clears `activePlaybackPlan` back to `null`.
6. **Mandatory Unit & Robolectric Verification:** Controller `startIndex` unit tests
   and Robolectric start-from-item / start-from-block / fallback / stop cleanup
   tests are mandatory.

---

## 34. هم‌نمایشی خوانش و نوار پخش جمع‌وجور (فاز ۱۷)
Per section 0.5, Phase 17 establishes the following permanent follow-along reading,
compact mini-player, and viewport synchronization rules:

1. **Compact Mini-Player Surface (`PlaybackMiniBar`):** Whenever `playbackState` is not
   `Idle`, `PlaybackMiniBar` replaces `TtsActionFooter` in the reader's `bottomBar`
   with compact height (~74–80dp + `navigationBarsPadding()`), determinate progress bar
   (`mini_progress_bar`), state-aware play/pause (`mini_play_pause_button`), stop/close
   (`mini_stop_button`, switching to `Close` icon in `Completed`), expand action
   (`mini_expand_button` to open `ReadingPlaybackSheet`), and two-line Persian status/detail
   (`mini_progress_text`). When `Idle`, `TtsActionFooter` is restored with zero tag regressions.
2. **Deterministic Active Block Extraction (`resolveActiveBlockId`):** The active block ID
   MUST be derived from `currentItem.sourceBlockId` by stripping `_toc_announce` or trailing
   `_s\d+` / `_fn\d+` suffixes. Follow-along highlight and auto-scroll are strictly disabled
   when `activePlaybackPlan == null`, `currentItem.sourceBlockId == "sample_test"`, or the
   state is `Idle`, `LoadingModel`, `Completed`, or `Error`.
3. **Full-Pages Follow-Along & Non-Disruptive Highlight:** In `FULL_PAGES` structured mode,
   the matching active block is wrapped in a highlight `Surface` (`testTag = "active_reading_block"`)
   with `primaryContainer` @ 0.30f alpha, `primary` @ 0.50f border, and `FontWeight.Bold`
   body/subtitle/footnote text while preserving existing child tags (`block_*`, `start_from_block_*`).
   `BringIntoViewRequester` provides fine block alignment and `LaunchedEffect(activePageNumber)`
   ensures coarse page scrolling even in `PLAIN` or `RAW` display formats.
4. **Selected-Range Follow-Along & Active Item Badge:** In `SELECTED_RANGE` mode, the active
   `ReadingPlanItemCard` is highlighted (`primaryContainer` @ 0.55f alpha, border, `FontWeight.Bold`),
   displays a dedicated `active_reading_item_badge` ("در حال خواندن"), brings the item into
   view via `BringIntoViewRequester`, and auto-scrolls `range_preview_list` via
   `animateScrollToItem(headerItemCount + idx)` without breaking `reading_item_*` or
   `start_from_item_*` semantics.
5. **Sheet Auto-Dismiss & Centralized `KeepScreenOn`:** Starting playback via "شروع خواندن بازه"
   in `ReadingPlaybackSheet` or via `start_from_block_*` / `start_from_item_*` buttons MUST NOT
   leave the full playback sheet open on top of the reader. `KeepScreenOn` is centralized in
   `BookScreen` tied to active audio states (`Playing`, `Synthesizing`) without requesting any
   dangerous system permissions.
6. **Mandatory Interactive Robolectric Tests:** Comprehensive tests in
   `BookFollowAlongRobolectricTest` verifying `PlaybackMiniBar` presentation, pause/resume,
   stop cleanup, sample-test exclusion, range item badge, and full-page multi-page auto-scroll
   are mandatory before release.

---

## 35. مکث‌های واجی جمله‌ای، سکوت معترضه و حذف/ترمیم ارجاع آینه‌ای (فاز ۱۸)
Per section 0.5, Phase 18 establishes the following permanent prosodic pause,
mirrored-reference hardening, and schema v7 invariants:

1. **Segmented Spoken Output & Prosodic Pauses (`PersianSpeechNormalizer.toSpokenSegments`):**
   - Clause punctuation (`،`, `؛`, `:`) emits `CLAUSE_PAUSE_MS = 300L` ms; parenthetical
     or edge dashes (`-`, `–`, `—` with at least one adjacent space or at text edge)
     and ellipsis (`…`, `...`) emit `PARENTHETICAL_PAUSE_MS = 450L` ms; trailing
     sentence terminators (`.`, `؟`, `?`, `!`) strip without intra-sentence pause;
     spaceless digit-to-digit and letter-to-letter dashes collapse to a single space
     with zero pause.
   - Edge pauses (leading or trailing) MUST be stripped so final spoken segments emit
     `pauseAfterMs = 0L`, and consecutive pauses MUST merge via `max(...)`.
   - `PersianSpeechNormalizer.normalize()` MUST join segments with single spaces and
     remain strictly idempotent.
2. **Synthesis-Boundary Silence Buffers (`PhononTtsEngine.synthesizeSentence`):**
   - Non-empty segments from `toSpokenSegments` MUST be synthesized sequentially via
     `pttsSpeak` using the same native handle and selected voice, emitting mono
     `24kHz` zero-sample `TtsAudioChunk` silence buffers (`pauseAfterMs * 24000 / 1000`)
     strictly between consecutive spoken segments, checking coroutine cancellation
     between segments, failing cleanly on any segment failure, and aggregating genuine
     benchmark results (`frames` sum, `samples` sum, first `ttfaMs`, `totalMs` sum).
   - Empty or punctuation/reference-only inputs emit `TtsSynthesisEvent.Completed`
     with zero native calls; `ReadingPlaybackController` and other engines stay untouched.
3. **Healthy & Mirrored Reference Stripping Before Number-to-Words:**
   - Both `ReadingPlanBuilder.stripReferenceMarksForTts` and `PersianSpeechNormalizer`
     MUST strip healthy (`[n]`, `(n)`) and mirrored (`[n[`, `]n]`, `(n(`, `)n)`) numeric
     reference marks BEFORE any digit-to-word expansion so footnote numbers are never
     vocalized, even on older cached books.
4. **Cleaner Repair, Display Hardening, and Cache Schema v7:**
   - `PersianTextCleaner` repairs `[N[` → `[N]`, `]N]` → `[N]`, `(N(` → `(N)`, `)N)` → `(N)`
     in both `cleanInlineWithMetrics` and `finalizeParagraphSpacing` immediately after
     character normalization and guillemet repair without touching non-reference brackets.
   - `BidiDirectionIsolator` normalizes mirrored reference shapes in display-only strings
     before idempotent `LRI`/`PDI` isolation in `isolateReferenceMarks`, `formatForDisplay`,
     and `formatMultilineForDisplay` without mutating cached logical block text.
   - `CURRENT_EXTRACTION_SCHEMA_VERSION` MUST be `7` so pre-v7 books show the
     re-extraction banner (`needsReextraction`) and upgrade cleanly via `reextractBook`.
5. **Mandatory Unit & Robolectric Verification:** Unit tests covering segmented pauses,
   user sample sentence, cleaner repair, display isolation idempotence, reading-plan
   reference stripping, and Robolectric tests verifying multi-segment `pttsSpeak`,
   silence chunks, aggregated benchmarks, and schema v6→v7 upgrade are mandatory.

---

## 36. اعتبارسنجی Content-Range و کش فایل‌های تأییدشده (فاز ۱۹)
Per section 0.5, Phase 19 establishes the following permanent download integrity,
HTTP Range safety, and verified-file caching rules:

1. **Strict HTTP Range & `Content-Range` Start Validation (`HuggingFaceClient`):**
   - Whenever `resumeFromByte > 0`, the request MUST send `Range: bytes=<resumeFromByte>-`,
     reject HTTP `200` responses (when `206` is expected), and validate the `206` `Content-Range`
     header against `bytes <start>-<end>/<total>` verifying `start == resumeFromByte`.
   - On any `200` override, missing/malformed `Content-Range`, or `start != resumeFromByte`
     mismatch (such as CDN offset drift), `openWithManualRedirects` MUST throw
     `HuggingFaceClientException(kind = Kind.SERVER, httpCode = 206, message = CONTENT_RANGE_MISMATCH_MESSAGE)`
     and extract `totalExpectedBytes` from the `total` component of `Content-Range`.
2. **Immediate From-Zero Fallback on `Content-Range` Mismatch (`ModelDownloadManager`):**
   - In `downloadSingleFileWithRetry`, catching `Content-Range` mismatch MUST delete
     `partFile`, reset `resumeOffset = 0`, increment `progress.attempt`, and immediately retry
     from byte `0` without `Range` — executed BEFORE `retryDelayMillisProvider` and
     independent of `MAX_RETRY_ATTEMPTS`.
3. **Per-Model Verified Files Cache (`stagingDir` & Restart Reuse):**
   - Completed files passing exact `sizeBytes` + `SHA-256` validation are recorded in the
     current `stagingDir` and preserved in a model-scoped verified cache
     (`.hf_verified_cache/<sha256(repoId@revision)>`) strictly isolated per `(repoId, revision)`
     (never cross-model).
   - Before downloading any file, if a matching verified file exists for that model whose exact
     `sizeBytes` and `SHA-256` match the plan, its HTTP download is skipped and `onProgress`
     reports `"فایل تأییدشدهٔ قبلی"`.
   - On cancellation or failure at file `N`, `.staging_*` directories are still deleted
     immediately, while already-verified files `1..N-1` remain reusable on retry/restart for
     that same model, and the cache is cleaned up once the package commits or fails full
     structural validation.
4. **Mandatory Loopback Tests:** Loopback `HttpServer` Robolectric tests verifying `Content-Range`
   start mismatch, HTTP `200`-on-`Range` rejection, mid-stream close + `503` + valid `Range`
   (`attempt == 3`), cancel/restart reuse without re-downloading verified files, and cross-model
   isolation are mandatory before release.

---

## 37. کش ازسرگیری دانلود بین نشست‌ها (فاز ۲۰)
Per section 0.5, Phase 20 establishes the following permanent cross-session download resume
cache, salvage, pruning, and Phase 19 `Content-Range` continuity rules:

1. **Managed Single-Active Resume Cache Directory & Manifest (`modelsRootDir/.resume_cache`):**
   - `ModelDownloadManager` MUST store resumable download artifacts strictly inside app-private
     storage under `.resume_cache/<sanitizedRepoId>__<revision>`, preserving relative file paths
     and writing `resume_manifest.json` (`repoId`, `revision`, and entries `{ relativePath, sizeBytes, sha256, verified, savedAtMillis }`).
   - `TtsModelRepository.deleteModel` MUST NOT touch `.resume_cache` when deleting installed models.
2. **Cancel vs Failure Salvage & Staging Cleanup:**
   - On `CancellationException`, before deleting `.staging_*`, verified files matching planned
     `sizeBytes` and `SHA-256` MUST be moved (`renameTo` with fallback) into `.resume_cache` as
     `verified = true`, and any in-progress `.part` with `0 < len < planned.sizeBytes` MUST be
     moved into `.resume_cache` as `verified = false` with exact `sizeBytes = len`.
   - On non-cancel failures (e.g., SHA-256 mismatch or HTTP error), ONLY previously verified files
     before the failing file may be salvaged as `verified = true`; the failing file's `.part` and
     `.staging_*` / `targetModelDir` MUST be deleted cleanly.
   - `ModelsViewModel` MUST surface cancellation as `"دانلود مدل لغو شد؛ پیشرفت دانلود برای ادامهٔ بعدی نگه داشته شد."`
     without leaking tokens.
3. **Cross-Session Preload, Cleanup, Repo-Switch Pruning & Phase 19 Validity:**
   - At the start of `downloadAndValidate`, resume cache directories belonging to OTHER
     `repoId`/`revision` pairs MUST be pruned immediately so at most one active resume cache exists.
   - When the active cache matches `plan.repoId` and `plan.revision`, matching `verified = true`
     files are moved back into `stagingDir`, skip HTTP download, and report `"فایل تأییدشدهٔ قبلی"`;
     matching `verified = false` `.part` files are moved into `stagingDir` so HTTP `Range` resumes
     from their byte offset under Phase 19 `Content-Range` start-validation and from-zero fallback.
   - Mismatched cache entries are deleted immediately; once a download commits (`Success`) or fails
     full package validation (`Failure`), that repo/revision's `.resume_cache` is removed.
4. **Mandatory Cross-Session Resume Verification:** Loopback Robolectric tests verifying
   cancel salvage (`verified = true` small files + `verified = false` `.part`), cross-session
   zero-request verified skip + `Range` `.part` continuation, SHA-256 failure salvage boundary,
   and cross-repo pruning are mandatory.

---

## 38. تشخیص سازگاری Phonon و پیام‌رسانی شفاف (فاز ۲۱)
Per section 0.5, Phase 21 establishes the following permanent pre-download compatibility
detection, user-acknowledgement gating, manifest migration, and card disclosure rules:

1. **Pure Tree-Based Pre-Download Compatibility Detection (`ModelDownloadPlan` / `ModelDownloadPlanner`):**
   - `ModelDownloadPlan.hasPhononCompatibleCheckpoint` MUST be computed purely from
     `HuggingFaceTreeEntry` paths without touching the filesystem, reproducing
     `ModelCheckpointResolver` rules across candidate folders (root, `phonon/model`, `phonon`,
     `model`, and any path up to depth 3): direct `.safetensors` weights + config JSON +
     tokenizer JSON in the same directory plus a voices subfolder (`voices`/`voice`/`prompts`/`prompt`/`audio`/`wav`/`wavs`, depth <= 2) containing at least one reference audio file or `.safetensors` voice embedding.
2. **Pre-Download Warning Banner & Explicit Acknowledgement Gate (`ModelDownloadSheet` / `ModelsViewModel`):**
   - When `plan.selectedFiles.isNotEmpty() && !plan.hasPhononCompatibleCheckpoint`,
     `ModelDownloadSheet` MUST display the warning banner (`hf_phonon_incompat_warning`) and
     an explicit acknowledgement checkbox (`hf_phonon_incompat_ack_checkbox`, default OFF);
     downloading an incompatible repository is allowed ONLY after the user checks this gate
     (`hf_confirm_download_button` stays disabled until checked, and `ModelsViewModel` resets the
     gate on repo/revision/selection changes or new tree fetches).
   - Compatible repositories (e.g., `mehdi-hf/cilla-mini`) MUST NOT display the warning banner or
     acknowledgement checkbox.
3. **Validator vs Resolver Separation, Manifest Warning & Incremental Load Migration:**
   - `ModelPackageValidator` (§26) remains the sole authority for archive/package validity
     (`ModelValidationStatus.VALID`), and `ModelCheckpointResolver` (§30) remains the sole
     authority for native Phonon loadability (`checkpointRelativePath`).
   - In `ModelImporter.finalizeValidatedPackage`, when package validation succeeds but
     `ModelCheckpointResolver` returns `NotFound`, `validationStatus` MUST remain `VALID`,
     `checkpointRelativePath` MUST remain `null`, and `validationMessage` MUST record the
     actionable Persian incompatibility explanation (`PHONON_CHECKPOINT_INCOMPATIBLE_MESSAGE`).
   - In `TtsModelRepository.migrateManifestOnLoad`, legacy manifests with blank
     `checkpointRelativePath` and `NotFound` resolution and blank `validationMessage` MUST receive
     and persist `PHONON_CHECKPOINT_INCOMPATIBLE_MESSAGE` on load without re-downloading.
4. **Model Card Disclosure & Mandatory Tests:**
   - When `checkpointRelativePath` is null/blank and `validationMessage` is non-blank,
     `ModelsScreen.ModelManifestCard` MUST display the amber chip `model_phonon_incompat_chip_<id>`
     («ناسازگار با موتور Phonon») and render `validationMessage` beneath reference voices.
   - Unit and Robolectric tests covering `cilla-mini` / `cilla-lite` / flat-root tree detection,
     incompatible download gate vs compatible no-warning UI, incompatible ZIP import + card chip,
     and legacy manifest migration on `loadModels` are mandatory.



---

## 39. تنظیمات خوانش و نمایش بهینه (فاز ۲۲)
Per section 0.5, Phase 22 establishes the following permanent prosodic pause, Bidi reference
isolation, and Persian page typography rules:

1. **Shorter Natural Synthesis-Boundary Pauses (`PersianSpeechNormalizer`):**
   - `CLAUSE_PAUSE_MS` (`،`, `؛`, `:`) MUST be `150L` ms and `PARENTHETICAL_PAUSE_MS`
     (spaced/edge `-`, `–`, `—` and `…` / `...`) MUST be `250L` ms so clause and parenthetical
     breaks sound natural rather than overly long.
   - Edge pause stripping, consecutive max-pause merging, and spaceless dash removal without pause
     remain strictly preserved.
2. **Line-Break-Safe Reference Isolation (`BidiDirectionIsolator.isolateReferenceMarks`):**
   - Reference marks (`[n]`, `(n)`) MUST ONLY be wrapped with `LRI` (`\u2066`) and `PDI` (`\u2069`)
     when NOT at text/line start and immediately preceded by a non-whitespace character (e.g.,
     `رسمی[2] او`). References at line/text start or after whitespace (e.g., `[11] تجربه` or
     `از [11] تجربه`) MUST NOT receive `LRI`/`PDI`, preventing spurious line breaks while still
     repairing mirrored forms in display output and remaining strictly idempotent.
   - End-of-line references followed by `\n` MUST NOT introduce extra trailing whitespace after `PDI`.
3. **Justified Body & Prose Alignment (`BookBlockComponents` & `BookScreenSections`):**
   - `DirectionalBlockText` for `BODY_PARAGRAPH`, `FOOTNOTE`, and `CENTERED_SHORT_LINE`, as well as
     the plain/raw page `Text` in `PageTextCard`, MUST use `textAlign = TextAlign.Justify`.
   - Structural headings and metadata (`PAGE_TITLE`, `SUBTITLE`, `TOC_ENTRY`, `HEADER`, `FOOTER`,
     `PAGE_NUMBER`, `REFERENCE_MARK`) keep their default alignment unchanged.
4. **Mandatory Verification:** Unit and Robolectric tests verifying `150L`/`250L` pause outputs,
   non-whitespace-only `LRI`/`PDI` reference wrapping with zero trailing newline space, and
   `TextAlign.Justify` on structured body blocks and plain view are mandatory.
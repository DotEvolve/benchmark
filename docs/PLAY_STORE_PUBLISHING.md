# Google Play Store Publishing Guide

## Overview

The [`.github/workflows/publish.yml`](../.github/workflows/publish.yml) workflow automatically builds, signs, and publishes a release Android App Bundle (`app-release.aab`) along with the R8/ProGuard `mapping.txt` file and localized release notes to Google Play Console.

Native debug symbols are automatically embedded in `app-release.aab` via `ndk.debugSymbolLevel = "FULL"` in [`app/build.gradle.kts`](../app/build.gradle.kts) (see [`docs/NATIVE_SYMBOLS_UPLOAD.md`](./NATIVE_SYMBOLS_UPLOAD.md)).

---

## Branch-to-Track Mapping

| Branch | Google Play Track | Release Status | GitHub Release |
| :--- | :--- | :--- | :--- |
| `master` | `production` | `completed` | Created (`v<versionCode>-RELEASE`) |
| `release/beta` | `beta` | `completed` | Not created |
| `release/alpha` | `alpha` | `completed` | Not created |
| `release/internal` | `internal` | `completed` | Not created |

Manual runs are also supported via **Actions → Publish to Google Play Store → Run workflow** (`workflow_dispatch`), allowing track selection and an optional `version_code` override.

---

## Incremental Versioning

In [`app/build.gradle.kts`](../app/build.gradle.kts), `versionCode` and `versionName` accept `-PversionCode` / `-PversionName` Gradle properties (or `VERSION_CODE` / `VERSION_NAME` environment variables), falling back to the base `28` locally.

In CI, `publish.yml` computes the version code incrementally as:

```text
versionCode = <baseVersionCode in app/build.gradle.kts> + github.run_number
```

Because `release` sets `versionNameSuffix = "-RELEASE"`, the resulting `versionName` is `<versionCode>-RELEASE` (for example, `29-RELEASE`).

---

## Release Signing

[`app/build.gradle.kts`](../app/build.gradle.kts) configures a `release` `signingConfig` using:

| Environment Variable | `local.properties` Key | Description |
| :--- | :--- | :--- |
| `ANDROID_KEYSTORE_PATH` | `signing.keystorePath` | Path to `.jks` / `.keystore` file |
| `ANDROID_KEYSTORE_PASSWORD` | `signing.keystorePassword` | Keystore password |
| `ANDROID_KEY_ALIAS` | `signing.keyAlias` | Signing key alias |
| `ANDROID_KEY_PASSWORD` | `signing.keyPassword` | Signing key password |

When these values are not configured (e.g., local debug/CI CodeQL builds), `release` falls back to `debug` signing so non-publishing builds continue to succeed. The `publish.yml` workflow explicitly validates all signing secrets before building and will fail fast if any secret is missing.

---

## Required GitHub Secrets

Configure the following secrets in **GitHub Repository Settings → Secrets and variables → Actions**:

1. `PLAY_STORE_SERVICE_ACCOUNT_JSON` — Full JSON contents of the Google Play Developer API service account key (with **Release Manager** / release permissions in Play Console).
2. `ANDROID_KEYSTORE_BASE64` — Base64-encoded upload/release keystore (`base64 -i release.keystore | pbcopy` on macOS, or `base64 -w 0 release.keystore` on Linux).
3. `ANDROID_KEYSTORE_PASSWORD` — Keystore password.
4. `ANDROID_KEY_ALIAS` — Upload/release key alias.
5. `ANDROID_KEY_PASSWORD` — Key password.
6. `GOOGLE_SERVICES_JSON` *(optional if `app/google-services.json` is already valid in the repo)* — Base64-encoded `google-services.json`.

---

## Release Notes

Release notes are stored under [`distribution/whatsnew/`](../distribution/whatsnew/whatsnew-en-US) using BCP 47 locale filenames without file extensions (e.g., `whatsnew-en-US`, `whatsnew-de-DE`).

- Keep each `whatsnew-<LOCALE>` file under Google Play's **500-character** limit.
- Update `distribution/whatsnew/whatsnew-en-US` in your release PR before merging to `master` or a `release/*` branch.
- On `production` releases, the same `whatsnew-en-US` file is used as the introduction for the GitHub Release alongside auto-generated commit/PR notes.

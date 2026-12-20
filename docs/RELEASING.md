# Releasing

mpvEx releases are built and signed in this repository.

## Branches

| Branch | What happens |
|---|---|
| `master` | Pull requests run the **CI/CD Build** check (`build` job) before merging. |
| tags `vX.Y.Z` | Push triggers the **Make release** workflow. |
| tags `vX.Y.Z-preview.N` | Push triggers the **Make Pre release** workflow. |

The `build` check is required on `master`; PR branches must be up to date with `master` before merging.
There is no unit-test suite yet. The gate builds the standard release variant.

## Versioning

1. Update `versionCode` and `versionName` in `app/build.gradle.kts` in a PR to `master`.
2. Merge it after the `build` check passes.
3. Create and push a tag matching `v<versionName>` (for example `v1.3.3`).

You can also start **Make release** from the Actions tab on `master` after bumping the version; it derives the `v<versionName>` tag for you. The release workflow fails if a pushed tag does not match `versionName`.

## Signing setup

The following repository secrets must be set (Settings → Secrets and variables → Actions):

| Secret | Value |
|---|---|
| `SIGNING_KEYSTORE` | Base64-encoded `.jks` release keystore |
| `SIGNING_KEY_ALIAS` | Key alias in the keystore |
| `SIGNING_STORE_PASSWORD` | Keystore password |
| `KEY_PASSWORD` | Key password |

The public certificate fingerprint is pinned in the repository variable `EXPECTED_CERT_SHA256`.
The workflow refuses APKs signed with a different key, and also checks the v1 JAR signature for older vendor installers.

Keep the keystore and passwords backed up outside the repository. Every update must use the same key.

## What the release workflow does

1. Builds the standard, Play Store and F-Droid release variants.
2. Signs all 7 APKs with the release key (v1 + v2/v3 signatures).
3. Verifies the signing certificate against `EXPECTED_CERT_SHA256` and requires a valid v1 signature.
4. Copies the APKs to `mpvEx-<variant>-vX.Y.Z.apk`, writes matching `.sha256` files, and creates a draft release with checksum notes.
5. Publishes the release as **Latest** once all assets are uploaded.

## Preview releases

- Push a `vX.Y.Z-preview.N` tag to build 5 preview APKs and publish a pre-release.
- Run **Preview Build & Deploy** from the Actions tab to build/sign preview APKs and update the GitHub Pages preview download page.

Preview tags do not trigger the production release workflow.

## Tag protection

A repository ruleset blocks deletion and moving of existing tags. Never delete or move a published release tag.

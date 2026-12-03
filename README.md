# iNWEB Editorᴾᴿᴼ

Native Android editor for creating, opening, editing, saving, and previewing **only `.txt` and `.md`** documents.

## App identity

- Application ID: `com.inweb.editor.pro`
- GitHub repository: [iNWEB-Official/iNWEB-Editor](https://github.com/iNWEB-Official/iNWEB-Editor)
- Developer: `ᥫᩣ🆈🅾🆄🆁◇🆂🅰🅼🅸◇🅱🅳ᴾᴿᴼシ`
- Versioning: custom SamVer channels `Alpha → Beta → Latest → Stable`
- Minimum Android: 8.0 (API 26)
- Compile/target SDK: 35

## Version 1 features

- Create `.txt` and `.md` files, open existing documents, edit, and save.
- Plain-text preview for `.txt`; offline rendered preview for `.md` (headings, emphasis, lists, quotes, code fences, links as non-networked text, and horizontal rules).
- Live split editor/preview; portrait uses a vertical split and wide/landscape screens use a horizontal split.
- Two storage choices: private app storage and Android's Storage Access Framework picker. No broad storage permission is requested.
- English and বাংলা interface, with system light/dark theme.
- App-private files can be opened from the home screen; long-press a row to delete it.
- 2 MB maximum for opened documents in this initial build.
- No source-code execution, cloud sync, or support for other extensions.

## Build locally

Install JDK 17 and Android SDK Platform 35 / Build Tools 35.0.0, then run:

```bash
./gradlew testDebugUnitTest lint assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## SamVer metadata and promotion

`versioning.properties` is the single source of truth. Android `versionName` is generated from it; Android `versionCode` increments with each promotion. The release helper refuses to advance unless the caller passes `--tests-passed`:

```bash
python3 scripts/promote_version.py --tests-passed                 # Alpha → Beta, or Beta → Latest
python3 scripts/promote_version.py --tests-passed --approve-stable # Latest → Stable
python3 scripts/promote_version.py --tests-passed --bump-patch     # Stable → next patch Alpha
```

`Android CI` runs unit tests, lint, and a debug build on pushes/PRs. A successful CI run on `main` triggers the SamVer gate, which re-runs tests and advances one stage. The `Latest → Stable` step waits at the protected GitHub Environment named `stable-approval`; configure required reviewers for that environment before using the pipeline. A Stable version starts the next patch cycle only via the explicit `bump_patch` workflow input.

After a successful SamVer promotion, `Signed Android release` builds and publishes the signed APK for the new stage as a GitHub Release. Alpha/Beta/Latest releases are marked prerelease; Stable is a regular release. A manual dispatch is available for a release retry. The workflow requires the signing secrets listed below and is separate from the CI debug artifact.

## Releases and in-app update checks

The app checks the GitHub Releases API for this repository and never embeds a GitHub token. A new release is shown as a prompt; the user opens the release page and Android asks for confirmation before installation. Android does not permit silent APK installation by an ordinary app.

**Important:** the app calls the Releases API without a GitHub token. The repository and its release assets must remain publicly readable for public app installs; if visibility is private, the updater receives an unavailable response. A local build does not change repository visibility or publish releases by itself.

Signed release builds require a stable signing key. Do not commit the keystore or passwords. Configure repository secrets before the automatic release workflow can publish:

- `SIGNING_KEYSTORE_BASE64`
- `SIGNING_KEYSTORE_PASSWORD`
- `SIGNING_KEY_ALIAS`
- `SIGNING_KEY_PASSWORD`

For production, protect the signing secrets and configure the Stable environment's required reviewer. The local debug APK is for testing and is not the public update signing key.

## Security and storage

- Document content is stored locally in app-private files or in a URI selected through Android's file picker.
- Preview HTML escapes raw HTML and the WebView has JavaScript and network loading disabled.
- The app has no storage-wide permission and does not upload document contents.

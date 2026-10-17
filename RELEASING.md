# Releasing reins

A release is a version bump on `master`, pushed with its tag to both remotes, built locally and published as a GitHub release. CI does not build releases. The release workflow is manual only, and GitHub Actions billing is blocked, so it cannot run at all for now.

Never commit a keystore, a keystore properties file, a token or a `+code`. They live under `~/.config/reins/`, outside the repo.

## Remotes

The repo has two remotes, and every release goes to both.

| Remote | What it is |
| --- | --- |
| `origin` | The ssh repo on the foundation machine. Harness self-updates fetch `origin master`, so a release reaches the fleet's harnesses only once it is here. |
| `github` | `nisfeb/reins` on GitHub, which is private. Releases and their assets are published here. |

## 1. Bump the version

Change all three in one commit:

- `client/gradle.properties`: `reins.versionCode` goes up by one and `reins.versionName` becomes `X.Y.Z`.
- `client/composeApp/src/commonMain/kotlin/io/nisfeb/reins/reins/Version.kt`: `CLIENT_VERSION` becomes `"X.Y.Z"`. A client test checks that it equals `reins.versionName`.

A change to the ship and harness protocol also bumps the protocol number in three places. They are `++protocol` in `desk/lib/reins.hoon`, `PROTOCOL` in `harness/src/version.ts` and `CLIENT_PROTOCOL` in `Version.kt`. `scripts/check-desk-guard.py` fails when they disagree. That bump belongs with the change itself, not the release commit.

Run the test suites first, as [`TESTING.md`](TESTING.md) describes, since CI does not.

```sh
git commit -am "release: vX.Y.Z"
```

## 2. Push and tag

```sh
git push origin master
git push github master
git tag vX.Y.Z
git push origin vX.Y.Z
git push github vX.Y.Z
```

`origin` must get `master` before any harness is updated, because the update fetches from there. `gh release create` would also make the tag on GitHub if it were missing, but push it yourself so both remotes carry it.

## 3. Build

Build from a clean checkout at the release commit, in `client/`, with JDK 25 and the Android SDK:

```sh
cd client
export JAVA_HOME=~/jdk-install/jdk-25
export ANDROID_HOME=~/Android/Sdk
```

**Android APKs.**

```sh
RELEASE_KEYSTORE_PROPS=~/.config/reins/keystore.properties ./gradlew :androidApp:assembleRelease
```

`RELEASE_KEYSTORE_PROPS` names a properties file holding `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. When it is unset, or the file does not exist, the build still succeeds but the APKs are unsigned. There is no error, and Android will not install an unsigned APK, so check the variable is set. ABI splits produce `androidApp-arm64-v8a-release.apk`, `androidApp-armeabi-v7a-release.apk`, `androidApp-x86_64-release.apk` and `androidApp-universal-release.apk` in `androidApp/build/outputs/apk/release/`.

**Linux AppImage.**

```sh
scripts/build-appimage.sh
```

It runs `:composeApp:createReleaseDistributable` and wraps the app image, with its bundled JRE, into `client/dist/reins-x86_64.AppImage`. Pass `--skip-build` to reuse an existing distributable. The first run downloads `appimagetool` into `client/build/tools/`.

Copy the outputs to their release names:

| Built file | Release asset |
| --- | --- |
| `androidApp-arm64-v8a-release.apk` | `reins-X.Y.Z-arm64-v8a.apk` |
| `androidApp-universal-release.apk` | `reins-X.Y.Z-universal.apk` |
| `dist/reins-x86_64.AppImage` | `reins-X.Y.Z-x86_64.AppImage` |

## 4. Publish

```sh
gh release create vX.Y.Z -R nisfeb/reins --title vX.Y.Z --notes-file notes.md \
  reins-X.Y.Z-arm64-v8a.apk reins-X.Y.Z-universal.apk reins-X.Y.Z-x86_64.AppImage
```

The notes say the protocol number, whether the desk state changed and must be deployed on every ship, and how the harnesses update (Update all). Then they list the user-facing changes. Recent releases end with "Built locally."

## The in-app update check

The client checks for a newer release at most once a day. It reads GitHub's `releases/latest` API for `nisfeb/reins` and uses only `tag_name` and `html_url`. When the tag is newer than `CLIENT_VERSION`, the Machines screen links to the release page, and the user downloads the asset from there. A pre-release tag is never offered. The repo is private, so without GitHub credentials the request usually fails, quietly, and nothing is offered.

The client does not read `latest.json` and does not discover assets itself. Asset names therefore only matter to people downloading by hand. `latest.json` is a manifest of asset URLs and sha256 sums that only the CI release workflow writes. It exists for an updater that downloads and verifies the asset for its platform, which the client does not have. A local release does not need one.

## The CI release workflow

`.github/workflows/release.yml` runs only through `workflow_dispatch`, from a `v*` tag. Its tag trigger is commented out because every tag push failed in seconds while Actions billing is blocked. When it can run, it checks the tag against `reins.versionName`, builds a signed APK from repo secrets, builds deb, dmg, msi and AppImage installers on three runners, writes `latest.json`, and publishes the release. Its asset names differ from the local ones. For example, its universal APK is `reins-X.Y.Z.apk`. `.github/workflows/test.yml` is set to run on pushes and pull requests but does not run for the same reason.

## Deploying the desk

A release whose desk changed must be deployed on every ship by hand. Harnesses update themselves, but no ship's desk does. Rehearse on the `reins` fleet set first with `scripts/fleet-deploy.sh`, `hoon-test.sh` and `scripts/fleet-e2e.sh` (see [`TESTING.md`](TESTING.md)). Deploy the host comets before the controller.

For each ship:

1. **Back up** the mounted desk on the machine that runs the pier. Copy it to `~/reins-bak-<yyyymmdd>-<hhmm>-<tag>`, such as `~/reins-bak-20261017-2130-pre-v0-2-53`. The tag holds only lowercase letters, digits and dashes. The app's Backups view lists names of that form, and only those. A state migration that goes wrong is recovered from this copy.
2. **Sync** `desk/` into the ship's mounted `%reins` desk, such as `rsync -a --exclude='.urb' desk/ <pier>/reins/`. The desk is self-contained. Add `--delete` only when files were removed from `desk/` and you have checked the mount holds nothing else.
3. **Commit** in the dojo with `|commit %reins`. Build errors show here, and a clean commit means it compiled. Run `|install our %reins` only on a ship that does not run the agent yet.
4. **Verify** that the agent is running and reports the new protocol. Scry `.^(json %gx /=reins=/devices/json)` and check its `protocol`, or open the client and check that no update-needed banner shows for the ship.

The protocol numbers must match across the desk's `++protocol`, the harness's `PROTOCOL` and the client's `CLIENT_PROTOCOL`. After a protocol bump, deploy the desk, update the harnesses with Update all, and install the new client. Until all three agree, the client shows an update-needed banner naming each mismatch.

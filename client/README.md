# reins client

A Kotlin Compose Multiplatform app (Android + desktop JVM) for commanding the
AI agents running across a reins cluster. Log into your ship, browse the
devices it watches and their agents, then run conversational sessions —
complete with permission dialogs — against any agent on any machine in the
cluster.

It is the human-facing piece of [reins](../docs/superpowers/specs/2026-06-10-reins-design.md):
client → Eyre → controller ship → ames → host ship → Lick → harness → agent.

Single `composeApp` KMP module: shared Kotlin (`commonMain`) holds the Urbit
plumbing, wire shapes, API client, store, and all UI; `desktopMain` and
`androidMain` only supply entry points and a platform session store.

## Dev commands

All Gradle commands run from `client/` with these env vars:

```sh
cd client
export ANDROID_HOME=/home/sneagan/Android/Sdk
```

> **JDK note:** the unit/UI tests are configured to run on a full JDK. The
> `:composeApp:run` desktop task needs a **non-headless** JDK plus a display to
> render the window. `java-17-openjdk` works here, but if it is headless on
> your box, point `JAVA_HOME` at the full JDK
> `/home/sneagan/jdk-install/jdk-17.0.12+7` for `run`.

| Task | Command |
| --- | --- |
| Run the desktop app | `JAVA_HOME=/home/sneagan/jdk-install/jdk-17.0.12+7 ./gradlew :composeApp:run` |
| Build a desktop distributable | `JAVA_HOME=/home/sneagan/jdk-install/jdk-17.0.12+7 ./gradlew :composeApp:createDistributable` |
| Unit + parser tests | `./gradlew :composeApp:desktopTest` |
| Coverage gate (80% on client logic) | `./gradlew :composeApp:koverVerify` |
| Build the Android debug APK | `./gradlew :composeApp:assembleDebug` |

The UI smoke tests use Compose's desktop UI test runtime, so they need a
display. On a headless box run them under a virtual framebuffer, e.g.
`xvfb-run ./gradlew :composeApp:desktopTest`.

### Live cluster e2e

`LiveE2eTest` drives the whole stack against real ships and is gated off by
default. It needs the harness running against the host ship (~tyr) first:

```sh
# 1. start the harness against ~tyr
cd ../harness
REINS_PIER=/home/sneagan/software/tyr REINS_DRIVERS=echo npm start &

# 2. run the gated e2e (logs into ~zod, drives an echo session on ~tyr)
cd ../client
REINS_E2E=1 REINS_ZOD_URL=http://localhost:8080 \
  ./gradlew :composeApp:desktopTest --tests '*LiveE2eTest*'
```

`REINS_ZOD_URL` overrides the controller ship's HTTP endpoint (default points
at the dev fakezod). On this machine ~zod is `http://localhost:8080`.

## Android install

```sh
# build, then sideload
./gradlew :composeApp:assembleDebug
adb install composeApp/build/outputs/apk/debug/composeApp-debug.apk
# or, with a device/emulator attached:
./gradlew :composeApp:installDebug
```

## Login

On the login screen enter your **ship URL** and your **+code**. For the dev
fakezod (~zod) on this machine:

- URL: `http://localhost:8080`
- +code: `lidlut-tabwed-pillex-ridrup`

(Get a real ship's code from its dojo with `+code`.)

## How to use

Log in → **Devices** → add `~tyr` if it isn't already listed → tap it → pick the
`echo` agent → start a new session (cwd defaults to `/tmp`) → chat, and answer
the permission prompt when it appears.

## More

Full design and protocol: [`../docs/superpowers/specs/2026-06-10-reins-design.md`](../docs/superpowers/specs/2026-06-10-reins-design.md).

#!/usr/bin/env bash
# install-desktop.sh: build the desktop app and install it at ~/.local/share/reins-client
set -euo pipefail
export JAVA_HOME="${JAVA_HOME:-$HOME/jdk-install/jdk-17.0.12+7}"
cd "$(dirname "$0")/../client"
./gradlew -q :composeApp:createDistributable
want=$(sed -n 's/^reins.versionName=//p' gradle.properties)
dest="$HOME/.local/share/reins-client"
rm -rf "$dest.new" && cp -a composeApp/build/compose/binaries/main/app/reins "$dest.new"
rm -rf "$dest" && mv "$dest.new" "$dest"
for j in "$dest"/lib/app/composeApp*.jar; do
  unzip -p "$j" io/nisfeb/reins/reins/VersionKt.class 2>/dev/null | grep -aq "$want" && { echo "installed reins $want"; exit 0; }
done
echo "installed app does not report $want" >&2; exit 1

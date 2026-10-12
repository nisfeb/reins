#!/usr/bin/env bash
#
# Build a portable Linux AppImage of the reins desktop client from the
# jpackage app image (:composeApp:createReleaseDistributable). The JRE
# is bundled, so no Java is needed to run it. Adapted from talon's.
#
# Output: dist/reins-x86_64.AppImage
# Usage:  scripts/build-appimage.sh [--skip-build]   (run from client/)
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if [[ "${1:-}" != "--skip-build" ]]; then
    ./gradlew :composeApp:createReleaseDistributable
fi

DIST_SRC="composeApp/build/compose/binaries/main-release/app/reins"
[[ -d "$DIST_SRC" ]] || { echo "distributable not found at $DIST_SRC" >&2; exit 1; }

TOOL="$ROOT/build/tools/appimagetool-x86_64.AppImage"
if [[ ! -x "$TOOL" ]]; then
    mkdir -p "$(dirname "$TOOL")"
    curl -fL --output "$TOOL" \
        "https://github.com/AppImage/AppImageKit/releases/download/continuous/appimagetool-x86_64.AppImage"
    chmod +x "$TOOL"
fi

APPDIR="$ROOT/build/appimage/reins.AppDir"
rm -rf "$APPDIR"; mkdir -p "$APPDIR"
cp -r "$DIST_SRC/." "$APPDIR/"
cp "$APPDIR/lib/reins.png" "$APPDIR/reins.png"
cat > "$APPDIR/reins.desktop" <<DESKTOP
[Desktop Entry]
Type=Application
Name=reins
Comment=Command AI agents across your Urbit fleet
Exec=reins
Icon=reins
Categories=Development;
Terminal=false
StartupWMClass=reins
DESKTOP
cat > "$APPDIR/AppRun" <<'APPRUN'
#!/usr/bin/env bash
HERE="$(dirname "$(readlink -f "${0}")")"
exec "${HERE}/bin/reins" "$@"
APPRUN
chmod +x "$APPDIR/AppRun"

mkdir -p "$ROOT/dist"
OUT="$ROOT/dist/reins-x86_64.AppImage"
# --appimage-extract-and-run: works without FUSE on the build host.
# Write beside the target, then rename, so a running copy keeps its file.
ARCH=x86_64 "$TOOL" --appimage-extract-and-run "$APPDIR" "$OUT.new"
mv -f "$OUT.new" "$OUT"
ls -lh "$OUT"

#!/usr/bin/env bash
#
# Render every reins icon from branding/icon-src.svg: Android launcher
# PNGs, the desktop window and Linux icon (icon.png) and the Windows
# icon (icon.ico). The macOS icon.icns is made in CI by
# scripts/build-macos-icns.sh, as talon does. Needs rsvg-convert and
# ImageMagick. Run from client/ after changing the SVG; commit the output.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/branding/icon-src.svg"
RES="$ROOT/composeApp/src/androidMain/res"
DESK="$ROOT/composeApp/src/desktopMain/resources"
mkdir -p "$DESK"
for pair in mdpi:48 hdpi:72 xhdpi:96 xxhdpi:144 xxxhdpi:192; do
  d="${pair%%:*}"; px="${pair#*:}"
  mkdir -p "$RES/mipmap-$d"
  rsvg-convert -w "$px" -h "$px" "$SRC" -o "$RES/mipmap-$d/ic_launcher.png"
  cp "$RES/mipmap-$d/ic_launcher.png" "$RES/mipmap-$d/ic_launcher_round.png"
done
rsvg-convert -w 512 -h 512 "$SRC" -o "$DESK/icon.png"
rsvg-convert -w 512 -h 512 "$SRC" -o "$ROOT/branding/play_store_icon_512.png"
tmp=$(mktemp -d)
for s in 16 24 32 48 64 128 256; do rsvg-convert -w $s -h $s "$SRC" -o "$tmp/$s.png"; done
magick "$tmp"/{16,24,32,48,64,128,256}.png "$DESK/icon.ico"
rm -rf "$tmp"
echo "icons rendered from $SRC"

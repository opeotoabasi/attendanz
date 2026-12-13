#!/bin/sh
# Draws the logo at the top of the sign-in email: the app's mark and name on ink.
# The mark is LogoMark (AppShell.kt) at 8x its 60 units; change them together.
set -eu
root=$(dirname "$0")/../..
font="$root/android/app/src/main/res/font/bricolage_bold.ttf"
out="$root/backend/src/attendanz/email_logo.png"

convert \
  \( -size 480x480 xc:'#15151A' \
     -fill none -stroke '#F0EFEA' -strokewidth 48 -draw 'stroke-linecap round ellipse 240,240 180,180 0,270' \
     -stroke none -fill '#F05A22' -draw 'rectangle 160,160 319,319' -draw 'circle 400,80 452,80' \
     -resize 80x80 \) \
  \( -background '#15151A' -fill '#F0EFEA' -font "$font" -pointsize 62 label:attendanz -trim +repage \) \
  -background '#15151A' -gravity center +smush 22 \
  -bordercolor '#15151A' -border 4x4 -strip -depth 8 -define png:compression-level=9 "$out"
identify "$out"

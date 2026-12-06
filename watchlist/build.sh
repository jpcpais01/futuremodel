#!/usr/bin/env bash
# Builds Watchlist.apk: only the home-screen widget and its list editor, as its own app (io.hlwatch.app).
# It shares the widget's code and look with ../android; this folder only adds its manifest, name and icon.
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:?set ANDROID_HOME}
BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
PLAT=$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)/android.jar
KS=${OC_KEYSTORE:-$HOME/.oazy-council.keystore}
PASS=${OC_KEYPASS:-oazycouncil}
A=../android
OUT=build; rm -rf $OUT; mkdir -p $OUT/assets/www $OUT/classes $OUT/res ../dist
# The editor page, its market icons, and the fonts and logos it uses. Nothing else from the app.
cp -r $A/watch $OUT/assets/www/watch && cp -r ../app/fonts ../app/logos $OUT/assets/www/
# The widget's resources, minus the app's icon; then this app's name and icon on top.
"$BT/aapt2" compile --dir $A/res -o $OUT/base.zip
"$BT/aapt2" compile --dir res -o $OUT/own.zip
"$BT/aapt2" link -o $OUT/base.apk -I "$PLAT" --manifest AndroidManifest.xml --rename-manifest-package io.hlwatch.app --custom-package com.oazy.council \
  -A $OUT/assets $OUT/base.zip -R $OUT/own.zip --auto-add-overlay --java $OUT/gen
javac -source 11 -target 11 -nowarn -classpath "$PLAT" -d $OUT/classes $A/src/com/oazy/council/Watch*.java $(find $OUT/gen -name '*.java')
"$BT/d8" --min-api 24 --lib "$PLAT" --output $OUT $(find $OUT/classes -name '*.class')
(cd $OUT && zip -q base.apk classes.dex)
"$BT/zipalign" -f -p 4 $OUT/base.apk $OUT/aligned.apk
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:"$PASS" --ks-key-alias council --out ../dist/Watchlist.apk $OUT/aligned.apk
"$BT/apksigner" verify ../dist/Watchlist.apk && echo "Built dist/Watchlist.apk ($(du -h ../dist/Watchlist.apk | cut -f1))"

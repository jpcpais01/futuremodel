#!/usr/bin/env bash
# Builds Watchlist.apk: only the home-screen widget and its list editor, as its own app (io.hlwatch.app),
# carrying no names, links or keys from the Oazy app.
# It shares the widget's code and look with ../android; this folder only adds its manifest, name and icon.
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:?set ANDROID_HOME}
BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
PLAT=$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)/android.jar
# Its own signing key, unrelated to any other app. Keep it: updates must be signed with the same key.
KS=${WL_KEYSTORE:?set WL_KEYSTORE}
PASS=${WL_KEYPASS:-watchlist}
if [ ! -f "$KS" ]; then keytool -genkeypair -keystore "$KS" -storepass "$PASS" -keypass "$PASS" -alias watchlist -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Watchlist" >/dev/null; fi
A=../android
ID=io.hlwatch.app
OUT=build; rm -rf $OUT; mkdir -p $OUT/assets/www $OUT/classes $OUT/src $OUT/res ../dist
# A clean copy that names nothing but this app: the code's package, the page's host and the theme are renamed.
clean() { sed -e "s/com\.oazy\.council/$ID/g" -e 's/app\.oazy\.local/app.watch.local/g' -e 's/"Oazy"/"Base"/g' -e '/style\/Oazy/s//style\/Base/' -e 's/Oazy Research|Oazy Watchlist/Watchlist|Watchlist/' "$@"; }
for f in $A/src/com/oazy/council/Watch*.java; do clean "$f" > $OUT/src/$(basename "$f"); done
cp -r $A/res/. $OUT/res/ && rm -rf $OUT/res/mipmap-*
for f in $(grep -rlE 'oazy|Oazy' $OUT/res); do clean "$f" > "$f.x" && mv "$f.x" "$f"; done
# The editor page, its market icons, and the fonts and logos it uses. Nothing else from the app.
mkdir -p $OUT/assets/www/watch && cp -r $A/watch/coins $A/watch/icons $A/watch/markets.json $OUT/assets/www/watch/
clean $A/watch/index.html > $OUT/assets/www/watch/index.html
cp -r ../app/fonts ../app/logos $OUT/assets/www/
# The widget's resources, then this app's name and icon on top.
"$BT/aapt2" compile --dir $OUT/res -o $OUT/base.zip
"$BT/aapt2" compile --dir res -o $OUT/own.zip
"$BT/aapt2" link -o $OUT/base.apk -I "$PLAT" --manifest AndroidManifest.xml -A $OUT/assets $OUT/base.zip -R $OUT/own.zip --auto-add-overlay --java $OUT/gen
javac -source 11 -target 11 -nowarn -classpath "$PLAT" -d $OUT/classes $OUT/src/*.java $(find $OUT/gen -name '*.java')
"$BT/d8" --min-api 24 --lib "$PLAT" --output $OUT $(find $OUT/classes -name '*.class')
(cd $OUT && zip -q base.apk classes.dex)
"$BT/zipalign" -f -p 4 $OUT/base.apk $OUT/aligned.apk
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:"$PASS" --ks-key-alias watchlist --out ../dist/Watchlist.apk $OUT/aligned.apk
"$BT/apksigner" verify ../dist/Watchlist.apk && echo "Built dist/Watchlist.apk ($(du -h ../dist/Watchlist.apk | cut -f1))"

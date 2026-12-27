#!/data/data/com.termux/files/usr/bin/bash
# Сборка в Termux: bash build.sh
set -e
cd "$(dirname "$0")"

command -v pkg >/dev/null && pkg install -y openjdk-17 aapt2 d8 apksigner clang zip unzip wget

SDK="${HOME:?}/km-sdk"
JAR="$SDK/android.jar"
if [ ! -f "$JAR" ]; then
    mkdir -p "$SDK"
    wget -O "$SDK/platform.zip" https://dl.google.com/android/repository/platform-34-ext7_r03.zip
    unzip -p "$SDK/platform.zip" '*/android.jar' > "$JAR.tmp"
    mv "$JAR.tmp" "$JAR"
    rm "${SDK:?}/platform.zip"
fi

# библиотека Shizuku (MIT), скачивается один раз
V=13.1.5
LIBS=""
for m in api provider aidl shared; do
    lib="$SDK/shizuku-$m-$V.jar"
    if [ ! -f "$lib" ]; then
        wget -O "$SDK/$m.aar" "https://repo1.maven.org/maven2/dev/rikka/shizuku/$m/$V/$m-$V.aar"
        unzip -p "$SDK/$m.aar" classes.jar > "$lib.tmp"
        mv "$lib.tmp" "$lib"
        rm "${SDK:?}/${m:?}.aar"
    fi
    LIBS="$LIBS $lib"
done

ABI="${ABI:-$(getprop ro.product.cpu.abi)}"
CHANNEL="${CHANNEL:-stable}"
KS="${KEYSTORE:-$SDK/debug.keystore}"
rm -rf ./build && mkdir -p build/classes build/dex "build/lib/$ABI"
cp AndroidManifest.xml build/AndroidManifest.xml
[ "$CHANNEL" != beta ] || sed -i 's/android:name="\./android:name="com.km.mapper./g; s/package="com.km.mapper"/package="com.km.mapper.beta"/; s/com\.km\.mapper\.shizuku/com.km.mapper.beta.shizuku/; s/android:label="TypeGod"/android:label="TypeGod Beta"/' build/AndroidManifest.xml
aapt2 compile --dir res -o build/res.zip
aapt2 link -I "$JAR" --manifest build/AndroidManifest.xml -o build/unsigned.apk build/res.zip
javac -encoding utf-8 -source 8 -target 8 -classpath "$JAR:$(echo $LIBS | tr ' ' ':')" \
    -d build/classes $(find src -name '*.java')
d8 --min-api 30 --lib "$JAR" --output build/dex $(find build/classes -name '*.class') $LIBS
${CC:-clang} -O2 -Wall -o "build/lib/$ABI/libkminput.so" jni/input.c
(cd build/dex && zip -q ../unsigned.apk classes.dex)
(cd build && zip -qr unsigned.apk lib)

[ -f "$KS" ] || keytool -genkeypair -keystore "$KS" \
    -storepass android -keypass android -alias km -keyalg RSA -keysize 2048 -validity 10000 -dname CN=km
apksigner sign --ks "$KS" --ks-pass pass:android --out build/km.apk build/unsigned.apk

OUT="${OUT:-/sdcard/Download/TypeGod}"
mkdir -p "$OUT"
cp build/km.apk "$OUT/TypeGod-$CHANNEL.apk"
echo "Готово: установите $OUT/TypeGod-$CHANNEL.apk"

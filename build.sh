#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
APP_DIR="$PROJECT_DIR/app/src/main"
BUILD_DIR="$PROJECT_DIR/build"
DIST_DIR="$PROJECT_DIR/dist"

ANDROID_JAR="/opt/android-sdk/platforms/android-34/android.jar"
BUILD_TOOLS="/opt/android-sdk/build-tools/35.0.0"
AAPT2="$BUILD_TOOLS/aapt2"
D8="$BUILD_TOOLS/d8"
ZIPALIGN="$BUILD_TOOLS/zipalign"
APKSIGNER="$BUILD_TOOLS/apksigner"

GRADLE_LIB="/usr/share/gradle/lib"
KOTLIN_STDLIB="$GRADLE_LIB/kotlin-stdlib-1.9.22.jar"
ANNOTATIONS_JAR="$GRADLE_LIB/annotations-24.0.1.jar"
KOTLIN_CP="$GRADLE_LIB/kotlin-compiler-embeddable-1.9.22.jar:$GRADLE_LIB/kotlin-stdlib-1.9.22.jar:$GRADLE_LIB/kotlin-reflect-1.9.22.jar:$GRADLE_LIB/kotlin-script-runtime-1.9.22.jar:$GRADLE_LIB/trove4j-1.0.20200330.jar:$ANNOTATIONS_JAR"

# Auto-locate trove4j or fallback to all gradle jars for kotlinc if exact name differs
if [ ! -f "$GRADLE_LIB/trove4j-1.0.20200330.jar" ]; then
    TROVE=$(ls "$GRADLE_LIB"/trove*.jar 2>/dev/null | head -n1 || true)
    KOTLIN_CP="$GRADLE_LIB/kotlin-compiler-embeddable-1.9.22.jar:$GRADLE_LIB/kotlin-stdlib-1.9.22.jar:$GRADLE_LIB/kotlin-reflect-1.9.22.jar:$GRADLE_LIB/kotlin-script-runtime-1.9.22.jar:$ANNOTATIONS_JAR"
    if [ -n "$TROVE" ]; then
        KOTLIN_CP="$KOTLIN_CP:$TROVE"
    fi
fi

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/res_compiled" "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex" "$DIST_DIR"

echo "==> [0/6] Simulating TV controls & running navigation test suite..."
node "$PROJECT_DIR/portal/test_runner.js"

echo "==> [1/6] Compiling resources with aapt2..."
"$AAPT2" compile --dir "$APP_DIR/res" -o "$BUILD_DIR/res_compiled/"

echo "==> [2/6] Linking resources & generating R.java..."
"$AAPT2" link \
    -I "$ANDROID_JAR" \
    --manifest "$APP_DIR/AndroidManifest.xml" \
    -A "$APP_DIR/assets" \
    --java "$BUILD_DIR/gen" \
    -o "$BUILD_DIR/base.apk" \
    --auto-add-overlay \
    "$BUILD_DIR/res_compiled/"*.flat

echo "==> [3/6] Compiling R.java with javac (Java 11)..."
javac --release 11 \
    -classpath "$ANDROID_JAR" \
    -d "$BUILD_DIR/classes" \
    $(find "$BUILD_DIR/gen" -name "*.java")

echo "==> [4/6] Compiling Kotlin sources (Kotlin 1.9.22, JVM 11)..."
java -Xmx1024m -cp "$KOTLIN_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib \
    -jvm-target 11 \
    -classpath "$ANDROID_JAR:$BUILD_DIR/classes:$KOTLIN_STDLIB:$ANNOTATIONS_JAR" \
    -d "$BUILD_DIR/classes" \
    $(find "$APP_DIR/java" -name "*.kt" | sort)

echo "==> [5/6] Converting bytecode to DEX with d8..."
"$D8" --min-api 29 \
    --lib "$ANDROID_JAR" \
    --output "$BUILD_DIR/dex" \
    $(find "$BUILD_DIR/classes" -name "*.class") \
    "$KOTLIN_STDLIB" \
    "$ANNOTATIONS_JAR"

cp "$BUILD_DIR/base.apk" "$BUILD_DIR/unsigned.apk"
(cd "$BUILD_DIR/dex" && zip -q -r "$BUILD_DIR/unsigned.apk" classes*.dex)

echo "==> [6/6] Aligning & signing APK..."
"$ZIPALIGN" -f -p 4 "$BUILD_DIR/unsigned.apk" "$BUILD_DIR/aligned.apk"

KEYSTORE="$PROJECT_DIR/camtv-release.jks"
if [ ! -f "$KEYSTORE" ]; then
    keytool -genkeypair -v \
        -keystore "$KEYSTORE" \
        -alias camtv \
        -keyalg RSA \
        -keysize 2048 \
        -validity 10000 \
        -storepass camtv2026 \
        -keypass camtv2026 \
        -dname "CN=CamTV, OU=VestelGlass, O=CamTV, L=Atakum, ST=Samsun, C=TR" >/dev/null 2>&1
fi

OUT_APK="$DIST_DIR/CamTV-Vestel-Glass-v3.4.5.apk"
"$APKSIGNER" sign \
    --ks "$KEYSTORE" \
    --ks-key-alias camtv \
    --ks-pass pass:camtv2026 \
    --key-pass pass:camtv2026 \
    --v1-signing-enabled true \
    --v2-signing-enabled true \
    --v3-signing-enabled true \
    --out "$OUT_APK" \
    "$BUILD_DIR/aligned.apk"

echo ""
echo "SUCCESS! APK built at: $OUT_APK"
ls -lh "$OUT_APK"

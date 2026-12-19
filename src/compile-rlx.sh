#!/bin/bash
set -eu
cd "$(dirname "$0")"
: "${TOOLS:?path to rlx.jar, desktop.jar and kotlinc}" "${D8:?path to d8}" "${ANDROID_JAR:?path to android.jar}"
rm -rf work/java work/ext work/kdex work/combo
mkdir -p work/{java,ext,kdex,combo}
"$TOOLS/kotlinc/bin/kotlinc" -jvm-target 11 -Xskip-metadata-version-check -Xfriend-paths="$TOOLS/rlx.jar" -module-name cxstx_rlx -classpath "$TOOLS/desktop.jar:$TOOLS/rlx.jar" $(find app -name ByeDpiBypassPatch.kt) -d work/patch.jar
javac -source 11 -target 11 -encoding UTF-8 -cp "$ANDROID_JAR" -d work/java $(find extensions -name '*.java')
"$D8" --release --min-api 24 --lib "$ANDROID_JAR" --output work/ext $(find work/java -name '*.class')
"$D8" --release --min-api 26 --lib "$ANDROID_JAR" --classpath "$TOOLS/desktop.jar" --classpath "$TOOLS/rlx.jar" --output work/kdex work/patch.jar
unzip -p "$TOOLS/rlx.jar" classes.dex >work/base.dex
"$D8" --release --min-api 26 --output work/combo work/base.dex work/kdex/classes.dex
python3 pack-rlx.py

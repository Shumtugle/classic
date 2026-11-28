#!/bin/sh
# Compiles the engine (for Java 8, as on the phone) and the computer-side tools into build/.
set -e
cd "$(dirname "$0")"
rm -rf build && mkdir -p build
javac -nowarn -encoding UTF-8 -source 8 -target 8 -d build src/io/github/shumtugle/classic/*.java 2>&1 \
  | grep -v -e 'bootstrap' -e 'source value 8' -e 'target value 8' -e 'suppress' -e '^Picked' -e '^warning: \[options\]' || true
javac -nowarn -encoding UTF-8 -cp build -d build stand/io/github/shumtugle/classic/stand/*.java 2>&1 | grep -v '^Picked' || true
test -f build/io/github/shumtugle/classic/Performance.class
# the phone-side player compiles only against the platform; checked when ANDROID_JAR points to it
if [ -n "$ANDROID_JAR" ] && [ -f "$ANDROID_JAR" ]; then
  mkdir -p build/android
  javac -nowarn -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath "$ANDROID_JAR" -d build/android \
    src/io/github/shumtugle/classic/*.java android/io/github/shumtugle/classic/android/*.java 2>&1 | grep -v '^Picked' || true
  test -f build/android/io/github/shumtugle/classic/android/ClassicPlayer.class && echo "android player: compiles"
fi

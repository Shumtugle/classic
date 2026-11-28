#!/bin/sh
# Compiles the engine (for Java 8, as on the phone) and the computer-side tools into build/.
set -e
cd "$(dirname "$0")"
rm -rf build && mkdir -p build
javac -nowarn -encoding UTF-8 -source 8 -target 8 -d build src/io/github/shumtugle/classic/*.java 2>&1 \
  | grep -v -e 'bootstrap' -e 'source value 8' -e 'target value 8' -e 'suppress' -e '^Picked' -e '^warning: \[options\]' || true
javac -nowarn -encoding UTF-8 -cp build -d build stand/io/github/shumtugle/classic/stand/*.java 2>&1 | grep -v '^Picked' || true
test -f build/io/github/shumtugle/classic/Performance.class

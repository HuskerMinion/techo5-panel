#!/bin/sh
# Runs the app's unit tests: the classes that are plain Java (nothing of Android's), compiled and run
# with the JDK alone. No Android SDK or device is used.
#
#   tools/test.sh
set -eu
here=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT HUP INT TERM
javac=${JAVA_HOME:+$JAVA_HOME/bin/}javac
java=${JAVA_HOME:+$JAVA_HOME/bin/}java
"$javac" --release 8 -Xlint:-options -d "$tmp" \
    "$here/app/src/app/techo5/panel/Standing.java" \
    "$here/app/test/app/techo5/panel/StandingTest.java" \
    "$here/app/src/app/techo5/panel/ScanStartBudget.java" \
    "$here/app/test/app/techo5/panel/ScanStartBudgetTest.java" \
    "$here/app/src/app/techo5/panel/Beacon.java" \
    "$here/app/test/app/techo5/panel/BeaconTest.java"
"$java" -cp "$tmp" app.techo5.panel.StandingTest
"$java" -cp "$tmp" app.techo5.panel.ScanStartBudgetTest
"$java" -cp "$tmp" app.techo5.panel.BeaconTest

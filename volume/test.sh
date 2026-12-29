#!/bin/sh
# Tests the volume maths on this computer. Plays nothing.
set -e
cd "$(dirname "$0")"
mkdir -p build/test
javac --release 11 -d build/test src/com/q25/volume/Steps.java test/StepsTest.java
java -cp build/test com.q25.volume.StepsTest

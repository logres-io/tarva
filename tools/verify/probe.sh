#!/bin/bash
# Prints bytes allocated per request (AllocProbe) and per query (DbProbe).
# Run verify.sh first with its output kept:  KEEP=1 W=/tmp/lj-keep ./verify.sh
HERE=$(cd "$(dirname "$0")" && pwd)
JARS=${JARS:-/home/claude/m2flat}; K=${K:-/tmp/lj-keep}; OUT=$(mktemp -d /tmp/lj-probe.XXXXXX)
CP=$(ls $JARS/*.jar | tr '\n' ':')
cd $HERE/probe
javac --release 21 --enable-preview -Xlint:-preview -nowarn -processorpath $K/proc -d $OUT \
  -cp "$K/out:$K/proc:$CP" AllocProbe.java DbProbe.java PostRow.java ProbePost.java 2>&1 | grep -v "^Picked up\|^Note"
for p in AllocProbe DbProbe; do
  echo "== $p"
  java --enable-preview -XX:+UseSerialGC -Xmx256m -cp "$OUT:$K/out:$K/proc:$CP" $p 2>&1 | grep -v "^Picked up\|DEBUG\|^WARNING"
done
rm -rf $OUT

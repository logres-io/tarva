#!/bin/bash
# Compiles and tests a copy of tarva on JDK 21 (preview on, for ScopedValue).
# SRC is the project (default /home/claude/tarva); JARS is a flat folder of the jars in jars.txt
# (default /home/claude/m2flat).
# Stage 1 compiles the annotation processor, if there is one; stage 2 compiles everything else
# with it on the processor path; then every test runs.
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
SRC=${SRC:-/home/claude/tarva}; JARS=${JARS:-/home/claude/m2flat}; W=${W:-$(mktemp -d /tmp/lj-verify.XXXXXX)}
rm -rf $W && mkdir -p $W/src $W/out $W/proc $W/gen
# MODULES="tarva-core ..." limits which modules are compiled and tested.
# NOPROC=1 skips the annotation processor (use with SKIP=model while it is being written).
# SKIP=query,schema leaves out those sub-packages of dev.tarva.database (main and test),
# so two people can work on different sub-packages at once.
CP=$(ls $JARS/*.jar | tr '\n' ':')
PROC_ARGS="-proc:none"
if [ -z "$NOPROC" ] && [ -d $SRC/tarva-processor/src/main/java ]; then
  javac --release 21 -Xlint:all,-serial,-processing -proc:none -d $W/proc -cp "$CP" \
    $(find $SRC/tarva-processor/src/main/java -name '*.java') 2>&1 | grep -v "^Picked up\|^Note:" || true
  [ -d $SRC/tarva-processor/src/main/resources ] && cp -r $SRC/tarva-processor/src/main/resources/. $W/proc/
  PROC_ARGS="-processorpath $W/proc -s $W/gen"
fi
for m in ${MODULES:-tarva-core tarva-testing tarva-http-vertx tarva-console tarva-database examples/hello}; do
  for k in main test; do [ -d $SRC/$m/src/$k/java ] && cp -r $SRC/$m/src/$k/java/. $W/src/; done
  for k in main test; do [ -d $SRC/$m/src/$k/resources ] && cp -r $SRC/$m/src/$k/resources/. $W/out/; done
done
if [ -z "$NOPROC" ] && [ -d $SRC/tarva-processor/src/test/java ]; then cp -r $SRC/tarva-processor/src/test/java/. $W/src/; fi
for p in ${SKIP//,/ }; do rm -rf $W/src/dev/tarva/database/$p; done
find $W/src -name '*.java' -exec sed -i -E 's/^(public )?value record /\1record /' {} \;
javac --release 21 --enable-preview -Xlint:all,-serial,-preview,-processing,-classfile,-try $PROC_ARGS -d $W/out -cp "$CP:$W/proc" \
  $(find $W/src -name '*.java') $HERE/RunTests.java 2>&1 | grep -v "^Picked up\|^Note:" || true
cd $W && java --enable-preview -XX:+UseSerialGC -cp "$W/out:$W/proc:$CP" RunTests 2>&1 | grep -v "^Picked up"; cd /tmp; [ -z "$KEEP" ] && rm -rf $W

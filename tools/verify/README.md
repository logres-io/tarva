# tools/verify

Scripts Claude uses to compile and test larajava in a workspace that has JDK 21 and no access to
Maven Central. They are not part of the Gradle build; the real build is `./gradlew test` on
Java 27. `HANDOVER.md` at the project root says how to set this up from scratch.

| File | What it is |
|---|---|
| `verify.sh` | Compiles the annotation processor, then every module's main and test sources with it, and runs every test. Settings are listed at the top of the script. |
| `RunTests.java` | The JUnit launcher `verify.sh` runs. |
| `jars.txt` | The 41 jars the check needs, as paths inside `~/.m2/repository`. Copy them into one flat folder (default `/home/claude/m2flat`). |
| `offline.init.gradle.kts` | A Gradle init script for an offline build on JDK 21 from that flat folder. |
| `probe.sh`, `probe/` | Allocation probes: bytes per HTTP request and per database query. Run `KEEP=1 W=/tmp/lj-keep ./verify.sh` first. |

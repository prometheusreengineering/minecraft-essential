# CLAUDE.md

Prometheus patch for Essential Mod: a set of Mixins that unlock every Essential cosmetic client-side, dump cosmetic data, and keep legacy (removed/expired) cosmetics working. Read [CONTRIBUTING.md](CONTRIBUTING.md) for entrypoint design, commit style (Conventional Commits) and the project's AI policy.

## Layout

- `mixin/gg/essential/...` mirrors the package of the Essential class each mixin targets. Every mixin must be listed in `src/main/resources/prometheus.essential.mixins.json`.
- **An Essential change must never crash the game, but CI must still catch it.** The config is `"required": false` with `defaultRequire: 0` (an injection that finds nothing is an `InjectionError`, fatal even in a config that isn't required), so whatever no longer fits is skipped. Its plugin, `MixinAudit`, checks after each mixin applies that every injector handler really is called from the target, and records the mixin as applied. Every handler body catches `RuntimeException | LinkageError` and passes it to `Problems.report`, which logs once. `Problems` keeps all this in system properties, because the plugin and the game's classes can be loaded by different class loaders. Verity fails on any of it: `VerityChecks` requires each mixin to be recorded as applied to each target, and `GameChecks` requires no reported problems. A new handler needs the same try/catch.
- `serial/` holds our own state, persisted under `OS.getConfigFolder()/essential/`. This folder is global, not per instance: `%APPDATA%/.minecraft/prometheus` on Windows, the per-OS data folder elsewhere, overridable with `PROMETHEUS_FOLDER`. Never resolve it against the working directory. An instance's old local `prometheus/essential` is merged in once (without overwriting) and renamed to `essential.migrated`:
  - `EssentialCosmeticsFileData`: the legacy cosmetic ID list (`cosmetics.json`). It's seeded from the copy bundled into the jar and merged from minecraft-essential-data's copy in the background at startup.
  - `EssentialCosmeticsManager`: folder setup, plus cosmetic dumps written on a single background IO thread.
  - `EssentialOutfitOverrides`: outfit slot/settings changes made on this client (`outfits.json`). These are laid over server outfits, because the server drops legacy cosmetics from saved outfits. An override is dropped once the server agrees with it, or once the server's slot/settings change from what it first sent after the override (another device changed it). Overrides of outfits not sent for 30 days before the newest one are pruned on load: Essential merges `ServerCosmeticOutfitPopulatePacket`s by ID, so one packet isn't the full list. A damaged file loses only its bad entries and is copied to `outfits.json.corrupt`.
  - Entries of `cosmetics.json` (local, bundled or downloaded) that fail `isValidCosmeticId` are dropped.
- Loader entrypoints (`fabric/`, `forge/`) only register the mixin config. Real init happens in `MixinEssential` (`Essential#init`).

## How unlocking works (non-obvious)

- Essential's outfit, emote and cape code is reactive. Worn cosmetics are `outfit.equipped ∩ unlockedCosmetics`, so a cosmetic only needs to be in the unlocked set at some point. Nothing client-side strips it.
- Essential adds cosmetics **asynchronously**, after their settings asset loads. Never "unlock everything that's loaded now" (a snapshot misses late arrivals). `MixinCosmeticsManager` wraps the `onNewCosmetic` consumer and unlocks each cosmetic as it arrives.
- Request legacy IDs via `InfraCosmeticsData.requestCosmeticsIfMissing(...)`, never by sending `ClientCosmeticRequestPacket` yourself. That way they count as active requests, so `cosmeticsLoaded` waits for them. Responses still reach `ServerCosmeticsPopulatePacketHandler`.
- Packet handlers' `onHandle` runs on the **main thread**. Do no disk I/O there; use the IO executor in `EssentialCosmeticsManager`.

## Mixin rules (learned the hard way)

- `lib/essential.mock.jar` is the **Forge 1.8.9** build. Runtime builds (other MC versions, Fabric) differ in javac lambda numbering, so **never target `lambda$...` methods**; that crashed Fabric. Target named methods or `INVOKE` sites, or wrap a lambda by `@ModifyArg` on the call that receives it.
- Avoid `LocalCapture`. `CAPTURE_FAILSOFT` silently skips if locals differ. Prefer `@ModifyArg` to read call arguments.
- The mock jar's own libraries (Kotlin, elementa, ...) are nested in `META-INF/jars`, so they aren't on the compile classpath. `kotlin-stdlib` is, as a `provided` dependency, but only because javac 22+ needs it to read Essential's signatures. Mixin/handler signatures may still only use Java types plus Essential classes. Kotlin/elementa types can appear only inside target descriptor strings.
- Before adding or changing a target, verify it exists in every Essential build you can find, e.g. the user's Prism instances at `~/AppData/Roaming/PrismLauncher/instances/*/minecraft/essential/Essential (*).jar`:
  `unzip` the class, then `javap -p -c -cp <dir> <class> | grep <target>`.

## Reading Essential's code

The jar has class files only. Decompile with IntelliJ's bundled Vineflower, which needs Java 25 (IntelliJ's JBR or the system JDK):
```
"C:/Program Files/JetBrains/IntelliJ IDEA 2025.3/jbr/bin/java.exe" -cp "C:/Program Files/JetBrains/IntelliJ IDEA 2025.3/plugins/java-decompiler/lib/java-decompiler.jar" org.jetbrains.java.decompiler.main.decompiler.ConsoleDecompiler -dgs=1 <classes-dir>/ <out-dir>/
```
Extract only the packages you need into a scratch dir first; the jar holds ~6300 classes. Upstream source: https://github.com/SparkUniverse/Essential-Mod.

## Building / checking

- Maven isn't on PATH on this machine (the Nix flake provides it elsewhere). To type-check without it, run `javac` against the mock jar plus `~/.m2` deps. Use `-proc:none`, because the Mixin annotation processor needs Guava; use `--release 8`; and pass Windows paths (`cygpath -w`) in the classpath:
  ```
  javac -proc:none --release 8 -cp "lib/essential.mock.jar;<annotations>;<kotlin-stdlib>;<mixin>;<gson>;<fabric-loader>;<universalfml>" -d <out> $(find src/main/java -name "*.java")
  ```
- Unit tests: `mvn package` runs them (JUnit 5, `src/test/java`; CI's build job too). Any JDK from 21 works (CI's build job uses 25, as the Nix shell does). On this machine use IntelliJ's Maven: `"/c/Program Files/JetBrains/IntelliJ IDEA 2025.3/plugins/maven-plugin/lib/maven3/bin/mvn.cmd" -B package`. They run real Essential classes from `lib/essential.mock.jar`; the antrun step unpacks the libraries nested in it (Kotlin, elementa, ...) into `target/test-libs`, and surefire sets `PROMETHEUS_FOLDER` to `target/test-prometheus` so nothing reaches the real config. The `serial/` classes take their paths through package-private constructors/overloads for this; `current()` is the game's instance, created on first use. `MixinTargetsTest` checks every injector, `@Shadow` and `@Overwrite` against the mock jar's bytecode (method exists, the `INVOKE` target is really called there), so an Essential update that renames something fails the build. `util/` isn't tested (minecraft-lib replaces it). JaCoCo writes coverage to `target/site/jacoco` on every `mvn package`. CI runs the unit tests on Linux (the build job) and Windows (`windows-tests`, against the build job's mock jar), and the `coverage` job merges both into one report: numbers in the job summary (`.github/scripts/coverage_summary.py`), HTML as the `coverage-report` artifact. Mixins and `verity/` only run in game, so they show as uncovered there. Tests that use the game's instances (`current()`, the IO thread) must skip unless `PROMETHEUS_FOLDER` is surefire's, as `EssentialCosmeticsManagerGameTest` does.
- In-game checks run through [Verity](https://github.com/prometheusreengineering/verity) (`verity.json`, `.github/workflows/verity.yml`) against the latest Essential release, per Minecraft version and loader it ships for on Modrinth, headless on Linux and Windows. No client signs in: every target replays a recorded session, so the workflow has no account, token or environment, and pull requests (forks too, through plain `pull_request`) need no approval:
  - **The recording** comes from [minecraft-essential-data](https://github.com/prometheusreengineering/minecraft-essential-data). An hourly job there, on main only, signs plain Essential in with the test account. It records the cosmetics side of the session, with the account's own unlocked cosmetics, outfits and emote wheels replaced. It publishes `recording.jsonl`, `cm-replay.jar` and `manifest.json` on that repo's `snapshot` branch. The recorder, cm-replay and their tests live there, so change them there. Never put the token back in this repo.
  - **The shards** download the snapshot and start cm-replay on loopback. A snapshot over 3 h old only warns. cm-replay serves:
    - `ws://127.0.0.1:47801`: the recorded pushes on connect, cosmetic requests answered by id from every recorded cosmetic, and other requests answered by name plus canonical JSON;
    - `http://127.0.0.1:47802`: Mojang's `join`, through jsonproxy.

    Requests it can't answer are listed in the job summary.
  - **The redirect:** `VerityChecks.redirect` points Essential at cm-replay by setting `Connection.CM_HOST_URI`, a non-final static, because `essential.cm.host` only accepts `wss://*.essential.gg`. `minecraft.api.session.host` sends Essential's own `MinecraftSessionService` join there.
  - **The Essential version:** the build job resolves the latest release on Modrinth, fetches its Forge 1.8.9 jar as `lib/essential.mock.jar` (so `MixinTargetsTest` checks against it), and every job writes that version into `verity.json` with jq. An Essential release can therefore turn CI red with no change here; that's intended. The version is exact on purpose: targets without that build are skipped, and Prometheus crashes on older builds like 1.4.1.1. The minimum, newer than 1.5.0, is declared in `fabric.mod.json`, `mods.toml` and `neoforge.mods.toml` (the mod Essential's loader adds declares id `essential` with its real version); 1.8.9–1.12.2 can't declare it. The committed `verity.json` leaves the version out; CI adds it.
  - **`cosmetics.json`:** installed patches download it from the data repo (`EssentialCosmeticsFileData.DOWNLOAD_URL`), whose hourly job adds every id the store shows. The build bundles the data repo's current copy as the offline fallback (`fetch-cosmetics` in `pom.xml`, URL in the `cosmetics.url` property), keeping the last good download at `~/.m2/repository/.cache/prometheus/cosmetics.json` for offline builds. There's no copy in this repo: new IDs go to the data repo.
  - `verity/VerityChecks.java` runs at `Essential#init` RETURN (a no-op outside Verity): it loads each mixin target and asserts our `@MixinMerged` methods are there and `MixinAudit` saw the mixin finish applying, so new mixins in the config are covered automatically, then starts `GameChecks`.
  - `verity/GameChecks.java` runs on the main thread from `MixinCosmeticsManager`'s tick hook (only while `GameChecks.active`): waits for the connection and for Essential's cosmetics to load and settle, then checks that the bundled legacy cosmetics arrive, every cosmetic is available and unlocked, the wardrobe shows paid and expired ones as owned (it lists a cosmetic as owned exactly when its ID is in `CosmeticsManager.getUnlockedCosmetics()`), `cosmetics.json` and the dumps record what Essential sent, and an outfit override survives `ConversionsKt.outfitsToMod`. It never sends outfit changes to the server, so parallel clients don't edit the shared account. Essential's `State` types (elementa) are read reflectively. Before connecting it accepts Essential's Terms of Service (the connect loop waits for that; the instance is Verity's sandbox). Tunables: `prometheus.verity.connectTimeout` (120 s), `.timeout` (other phases, 240 s), `.settle` (15 s), `.survive` (10 s), `.legacyRatio` (0.9), `.online` (`false` skips the checks that need Essential's servers, for local runs without an account).
  - The checks use `verity-api` (`ing.prometheusreengineer.verity:verity-api` from `maven.prometheusreengineer.ing`), which the shade plugin puts in the jar relocated to `studio.dreamys.prometheus.essential.shadow.verity`, since Forge 1.17+ and NeoForge refuse two jars with the same package; it's the only dependency that goes into the jar.
  - Locally, as CI does:
    1. Download `recording.jsonl` and `cm-replay.jar` from `https://raw.githubusercontent.com/prometheusreengineering/minecraft-essential-data/snapshot/`.
    2. Run `java -jar cm-replay.jar recording.jsonl`.
    3. Run `java -jar verity-cli-*-all.jar run verity.json -o 1.8.9-forge,1.20.1-fabric -p 3`.

    CI fetches `lib/essential.mock.jar` from Essential's API; locally, put the latest Forge 1.8.9 build there yourself, and add the Essential version to `verity.json`'s mods (as CI does), or Verity takes each target's newest build, older ones included.
- Code targets Java 8: no `var`, `List.of`, records, etc.
- In-game testing is done by the user (Prism instances); report what was and wasn't verified.

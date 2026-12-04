# Contributing

Want help contributing? Join the [Discord](https://discord.gg/BFDWmPfmXg)!

## Code Contributions

To maintain cross-loader compatibility, we use [`Essential#init`](src/main/java/studio/dreamys/prometheus/essential/mixin/gg/essential/MixinEssential.java) as our entrypoint in place of loader entrypoints. If Essential's container (the auto-updater) is being loaded on Fabric, it will load the gg.essential classes into classpath during Fabric's preLaunch entrypoint, so we load the Mixin json file there instead. The Fabric entrypoint should not touch the rest of the codebase.

Please use [Conventional Commits](https://www.conventionalcommits.org/en/v1.0.0/) in your pull request titles.

Essential's codebase can be found [here](https://github.com/SparkUniverse/Essential-Mod).

### Building and testing

You need JDK 21 or newer and Maven (`nix develop` provides both). The code itself targets Java 8. Prometheus compiles
against Essential's Forge 1.8.9 build, which you put at `lib/essential.mock.jar`; CI uses the latest release:

```bash
version=$(curl -fsSL 'https://api.modrinth.com/v2/project/essential/version' \
  | jq -r '[.[] | select(.version_type == "release")] | sort_by(.date_published) | last | .version_number')
curl -fsSL "$(curl -fsSL "https://api.essential.gg/mods/v1/essential:essential/versions/$version/platforms/forge_1-8-9/download" | jq -r .url)" \
  -o lib/essential.mock.jar
mvn -B package
```

`mvn package` builds `target/prometheus-*-essential.jar`, runs the unit tests, and writes a coverage report to
`target/site/jacoco`. Among the tests, `MixinTargetsTest` checks every mixin target against Essential's bytecode.

On every pull request, CI also starts the patch in game, with the latest Essential, on every Minecraft version and
loader Essential ships for, on Linux and Windows ([Verity](https://github.com/prometheusreengineering/verity)). Nothing
signs in: it replays a recorded session, so pull requests from forks run it too.

### Mixins

[CLAUDE.md](CLAUDE.md) has the details; the rules that matter most:

- List every mixin in `src/main/resources/prometheus.essential.mixins.json`.
- Never target `lambda$...` methods: their names differ between Essential builds. Target named methods or `INVOKE`
  sites instead.
- An Essential update must never crash the game. Wrap every handler body in
  `try { ... } catch (RuntimeException | LinkageError e) { Problems.report("what it does", e); }`. Mixins and
  injections that no longer fit are skipped, and CI fails on any of it.

### AI

The use of AI-generated code is allowed so long as
 - It is used alongside human-generated code (fully vibe-coded PRs are not allowed)
 - You are the one creating and discussing the PR. We do not want to talk to your agent.
 - You are able to explain the code your agent has written as if you wrote it.

## Cosmetic Contributions

Prometheus can only bring back a legacy cosmetic if its ID is in
[cosmetics.json](https://github.com/prometheusreengineering/minecraft-essential-data/blob/main/cosmetics.json), in
minecraft-essential-data. Every cosmetic Essential's store shows is added automatically, several times a day, so what
we need are IDs of cosmetics that left the store before they got there. Each build bundles that list as a fallback,
so this repo has no copy to edit.

### Finding IDs

An ID is upper-case letters, digits and underscores, like `TOP_HAT`. Look in the Prometheus folder:

- Windows: `%APPDATA%\.minecraft\prometheus\essential`
- macOS: `~/Library/Application Support/prometheus/essential`
- Linux: `$XDG_DATA_HOME/prometheus/essential` (usually `~/.local/share/...`)

Places to look:

- `cosmetics.json` there keeps every ID your game has seen.
- The file names in `dumps/<TYPE>/` are IDs too.
- Older versions of Prometheus kept these in each instance's own `prometheus` folder. After an update they were moved
  over, and the old folder was renamed to `essential.migrated`, so check old instances too.

To list the IDs you have that the shared list doesn't, run this in that folder:

```bash
python3 -c "import json, urllib.request as u; shared = set(json.load(u.urlopen('https://raw.githubusercontent.com/prometheusreengineering/minecraft-essential-data/main/cosmetics.json'))); print('\n'.join(sorted(set(json.load(open('cosmetics.json'))) - shared)))"
```

### Sharing them

- Open a pull request adding them to
  [cosmetics.json](https://github.com/prometheusreengineering/minecraft-essential-data/blob/main/cosmetics.json), with a
  title starting with `cosmetics:`; or
- [open an issue](https://github.com/prometheusreengineering/minecraft-essential-data/issues/new?template=cosmetic_ids.yml)
  there with the IDs.

Once an ID is on the list, every player gets it at their next startup, without an update. Essential has to still have
the cosmetic, though: IDs of cosmetics it deleted for good don't come back.

<!-- Title: Conventional Commits, e.g. `fix: keep legacy capes in outfits` or `cosmetics: add 3 legacy hats`. -->

## What and why

<!-- What this changes, and the problem it solves. Link the issue: "Fixes #123". -->

## How it was tested

<!-- `mvn package` runs the unit tests. Say what you checked in game, on which Minecraft version, loader and Essential
version. CI runs every version and loader through Verity. -->

## Checklist

- [ ] `mvn package` passes.
- [ ] New code targets Java 8 (no `var`, `List.of`, records, ...).
- [ ] New mixins are listed in `prometheus.essential.mixins.json`, target named methods or `INVOKE` sites (never
      `lambda$...`), and their targets exist in current Essential builds.
- [ ] New mixin handlers catch `RuntimeException | LinkageError` and pass it to `Problems.report`, so an Essential
      change can't crash the game.
- [ ] I followed the [AI policy](https://github.com/prometheusreengineering/minecraft-essential/blob/main/CONTRIBUTING.md#ai): I wrote or understand every line, and I'm the one discussing
      this PR.

# minecraft-essential

The Prometheus' patch for Essential Mod.

[![Download Count](https://img.shields.io/github/downloads/prometheusreengineering/minecraft-essential/total?style=for-the-badge)](https://github.com/prometheusreengineering/minecraft-essential/releases/)
[![Discord](https://img.shields.io/discord/1197794960985043034?style=for-the-badge&label=Discord&color=rgb(88%2C%20101%2C%20242)%20)](https://discord.gg/BFDWmPfmXg)
[![Verity](https://img.shields.io/github/actions/workflow/status/prometheusreengineering/minecraft-essential/verity.yml?branch=main&style=for-the-badge&label=Verity)](https://github.com/prometheusreengineering/minecraft-essential/actions/workflows/verity.yml)
[![Coverage](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fprometheusreengineering%2Fminecraft-essential%2Fbadges%2Fcoverage.json&style=for-the-badge)](https://github.com/prometheusreengineering/minecraft-essential/actions/workflows/verity.yml)

## Compatibility

| Loader   | Versions |
|:---------|----------|
| Forge    | 1.8+     |
| Fabric   | 1.16+    |
| NeoForge | 1.20+    |

Prometheus needs Essential newer than 1.5.0, and is checked in-game against every new Essential release. If Essential
changes in a way Prometheus doesn't know yet, or with an older Essential, the game doesn't crash: the parts that no
longer fit are skipped and logged, until Prometheus is updated.

Install the [Prometheus loader](https://github.com/prometheusreengineering/prometheus-minecraft/releases/latest) in
your `mods` folder. It downloads this patch (and keeps it up to date) when Essential is installed. The patch jar on this
repo's releases is what the loader downloads; it doesn't load by itself.

## Features

- Unlocks ALL cosmetics and emotes, including ones Essential no longer sells (see below).
- Keeps legacy cosmetics in your outfits, even though Essential's servers don't save them. Changes you make on another
  device still win.
- Dumps ALL cosmetics and emotes data into `prometheus/essential/dumps`, one file per cosmetic.
- Lightweight and non-invasive. If an Essential update changes something Prometheus hooks into, that part is skipped
  instead of crashing your game.

Unlocking happens in your game only. Essential's servers still save only the cosmetics you own, so other players most
likely see only those.

### Where Prometheus keeps its files

One folder, shared by every instance and launcher:

| OS      | Folder                                                                   |
|:--------|--------------------------------------------------------------------------|
| Windows | `%APPDATA%\.minecraft\prometheus\essential` (also when you use Prism, etc.) |
| macOS   | `~/Library/Application Support/prometheus/essential`                     |
| Linux   | `~/.local/share/prometheus/essential` (or under `$XDG_DATA_HOME`)         |

Set the `PROMETHEUS_FOLDER` environment variable to use another folder. Inside it:

- `cosmetics.json`: the legacy cosmetic IDs Prometheus asks Essential for (below).
- `outfits.json`: the outfit changes Prometheus remembers for you on this computer.
- `dumps/<TYPE>/<ID>.json`: every cosmetic Essential has sent you.

## Legacy cosmetics

Essential removes cosmetics from its store now and then, and some were only sold for a limited time. Its servers still
have most of them, but Essential only loads a cosmetic it's asked for by ID, and it never asks for ones that aren't in
the store. So Prometheus asks for them:

1. At startup it downloads the shared list of IDs,
   [cosmetics.json](https://github.com/prometheusreengineering/minecraft-essential-data/blob/main/cosmetics.json).
   A job adds every cosmetic Essential's store shows to it, several times a day, and never removes one.
2. It asks Essential for every ID on the list, and unlocks each cosmetic as it arrives. Expired limited-time cosmetics
   show as available again.
3. Your own copy of the list keeps every ID your game has ever seen, so nothing you've had is lost.

Some limits:

- Prometheus needs a cosmetic's ID. A cosmetic that left the store before the list started tracking it stays hidden
  until someone [adds its ID](CONTRIBUTING.md#cosmetic-contributions). New IDs reach everyone at their next startup,
  without an update.
- If Essential deleted a cosmetic for good, its servers no longer answer for that ID, and nothing can bring it back.
- Essential's servers don't save legacy cosmetics in outfits. Prometheus remembers them in `outfits.json`, so they stay
  equipped on this computer, but they don't follow you to other devices.

Have IDs that aren't on the list? Please [share them](CONTRIBUTING.md#cosmetic-contributions)!

## Disclaimer

This project is intended for educational purposes only. We are not responsible for any damage caused by this project.

## License

AGPL-3.0-or-later © Prometheus Reengineering

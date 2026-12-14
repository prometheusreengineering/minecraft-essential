# minecraft-essential

A [Prometheus](https://github.com/prometheusreengineering/prometheus-minecraft) patch for Essential Mod that unlocks every
cosmetic and emote in your game, including legacy ones Essential no longer sells.

[![Download Count](https://img.shields.io/github/downloads/prometheusreengineering/minecraft-essential/total?style=for-the-badge)](https://github.com/prometheusreengineering/minecraft-essential/releases/)
[![Discord](https://img.shields.io/discord/1197794960985043034?style=for-the-badge&label=Discord&color=rgb(88%2C%20101%2C%20242)%20)](https://discord.gg/BFDWmPfmXg)
[![Unit tests](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fprometheusreengineering%2Fminecraft-essential%2Fbadges%2Funit-tests.json&style=for-the-badge)](https://github.com/prometheusreengineering/minecraft-essential/actions/workflows/verity.yml)
[![Verity](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fprometheusreengineering%2Fminecraft-essential%2Fbadges%2Fgames.json&style=for-the-badge)](https://github.com/prometheusreengineering/minecraft-essential/actions/workflows/verity.yml)
[![Coverage](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fprometheusreengineering%2Fminecraft-essential%2Fbadges%2Fcoverage.json&style=for-the-badge)](https://github.com/prometheusreengineering/minecraft-essential/actions/workflows/verity.yml)

## Compatibility

| Loader   | Versions |
|:---------|----------|
| Forge    | 1.8+     |
| Fabric   | 1.16+    |
| NeoForge | 1.20+    |

That's every version Essential ships.

> [!IMPORTANT]
> This repo's releases aren't for you to download: they're for the
> [Prometheus loader](https://github.com/prometheusreengineering/prometheus-minecraft/releases/latest), which installs
> them for you.

## Features

- **Every cosmetic and emote unlocked**, so you can equip anything in Essential's wardrobe.
- **Legacy cosmetics come back**: ones Essential removed from its store or sold for a limited time
  ([how](#legacy-cosmetics)).
- **Your outfits keep them**: Prometheus remembers legacy cosmetics you equip, which Essential's servers drop. A change
  you make on another device still wins.
- **Every cosmetic's data saved** to `essential/dumps/`, one file per cosmetic, if you want to look inside.
- **Safe across Essential updates**: if an update changes something Prometheus hooks into, that part is skipped
  instead of crashing your game.

> [!NOTE]
> Everything is unlocked in your game only. Essential's servers still save only the cosmetics you own, so other players
> see only those.

## Files

Prometheus keeps its files in one folder, shared by every instance and launcher:

| OS      | Folder                                                       |
|:--------|--------------------------------------------------------------|
| Windows | `%APPDATA%\.minecraft\prometheus`, also with Prism and others |
| macOS   | `~/Library/Application Support/prometheus`                   |
| Linux   | `~/.local/share/prometheus`, or under `$XDG_DATA_HOME`        |

To use another folder, set the `PROMETHEUS_FOLDER` environment variable. Inside it:

| File                                 | What it holds                                                    |
|:-------------------------------------|------------------------------------------------------------------|
| `essential/cosmetics.json`           | The legacy cosmetic IDs Prometheus asks Essential for ([below](#legacy-cosmetics)). |
| `essential/outfits.json`             | The outfit changes Prometheus remembers for you on this computer. |
| `essential/dumps/<TYPE>/<ID>.json`   | Every cosmetic Essential has sent you.                            |
| `logs/essential.log`                 | What Prometheus did, and anything it had to skip. Attach it to bug reports. |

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

Prometheus is not affiliated with or endorsed by Essential or its developers. Essential and its cosmetics belong to
their owners. Using Prometheus may go against Essential's terms of service: you use it at your own risk, including to
your Essential account.

## License

AGPL-3.0-or-later © Prometheus Reengineering

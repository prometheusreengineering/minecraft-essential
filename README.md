# minecraft-essential

The Prometheus' patch for Essential Mod.

[![Download Count](https://img.shields.io/github/downloads/prometheusreengineering/minecraft-essential/total?style=for-the-badge)](https://github.com/prometheusreengineering/minecraft-essential/releases/)
[![Discord](https://img.shields.io/discord/1197794960985043034?style=for-the-badge&label=Discord&color=rgb(88%2C%20101%2C%20242)%20)](https://discord.gg/BFDWmPfmXg)

## Compatibility

| Loader   | Versions |
|:---------|----------|
| Forge    | 1.8+     |
| Fabric   | 1.16+    |
| NeoForge | 1.20+    |

Prometheus needs Essential newer than 1.5.0, and is checked in-game against every new Essential release. Forge 1.13+,
NeoForge and Fabric refuse to load it with an older Essential. If Essential changes in a way Prometheus doesn't know yet,
or on Forge 1.8.9–1.12.2 with an older Essential, the game doesn't crash: the parts that no longer fit are skipped and
logged, until Prometheus is updated.

Download the mod [here](https://github.com/prometheusreengineering/minecraft-essential/releases/latest), or use
our [loader](https://github.com/prometheusreengineering/prometheus-minecraft/releases/latest) for auto-updates.

## Features

- Unlocks ALL cosmetics and emotes.
- Dumps ALL cosmetics and emotes data into `prometheus/essential/dumps`, in one folder shared by every instance:
  - Windows: `%APPDATA%\.minecraft\prometheus\essential\dumps` (also for launchers like Prism)
  - macOS: `~/Library/Application Support/prometheus/essential/dumps`
  - Linux: `~/.local/share/prometheus/essential/dumps` (or under `$XDG_DATA_HOME`)

  Set the `PROMETHEUS_FOLDER` environment variable to use another folder.
- Keeps legacy cosmetics in your outfits. Changes you make on another device still win.
- Lightweight and non-invasive.

### Legacy (Removed) Cosmetics

Some cosmetics previously offered by Essential are no longer available. We have no way of unlocking those cosmetics
unless we have the [cosmetic ID](https://github.com/prometheusreengineering/minecraft-essential-data/blob/main/cosmetics.json).
The list picks up every cosmetic Essential's store shows within an hour, and Prometheus downloads it at startup. If you
have cosmetic IDs that left the store before that, please consider [contributing](CONTRIBUTING.md)!

## Disclaimer

This project is intended for educational purposes only. We are not responsible for any damage caused by this project.

## License

GPLv3 © Prometheus Reengineering

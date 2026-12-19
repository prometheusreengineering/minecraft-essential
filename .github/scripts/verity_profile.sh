#!/usr/bin/env bash
# Writes the Verity profile a CI job runs: verity.json with Essential pinned to $1, and the Prometheus loader pointed at
# this checkout's jars. Run from the repository root, with target/ (the patch) and loader/ (stage 0, the core and
# patches.json, from the build job) already downloaded.
#
# The game only gets stage 0 (verity.json's mods); the core and the patch come from the paths below, as
# -Dprometheus.core.path and -Dprometheus.patch.minecraft-essential.path, and the core reads patches.json from the
# prometheus folder's cache, offline, so a run never asks GitHub for anything.
#
# Each game gets its own prometheus folder: ./prometheus is copied to .prometheus in its game directory (the profile's
# files), and -Dprometheus.folder names it relative to the game's working directory. Verity runs several games at once
# on a runner, and with one shared folder a game's saves overwrite another's between its save and check.
#
# With jacoco/jacocoagent.jar present (the verity job downloads it), every game also runs with the JaCoCo agent,
# measuring the patch's classes into coverage/game.exec; verity/Coverage writes it before Verity stops the game. The
# game's class loaders change the patch's bytecode, so the agent keeps the classes as each game ran them in
# coverage/classes: the data only matches those ("$PROMETHEUS_CI/game_coverage.py").
set -euo pipefail

essential="$1"
# a path Java on Windows reads too (D:/a/..., not /d/a/...)
root="$(cygpath -m "$PWD" 2>/dev/null || pwd)"
patch="$(ls target/prometheus-*-essential.jar)"
# not ./prometheus, a relative folder the patches move their files out of
folder=".prometheus"

mkdir -p prometheus/cache
cp loader/patches.json prometheus/cache/patches.json

agent=""
if [ -f jacoco/jacocoagent.jar ]; then
  mkdir -p coverage
  # inclnolocationclasses: the game's class loaders define the patch's classes without a code source
  agent="-javaagent:$root/jacoco/jacocoagent.jar=destfile=$root/coverage/game.exec,append=true,classdumpdir=$root/coverage/classes,inclnolocationclasses=true,includes=ing.prometheusreengineer.minecraft.essential.*,excludes=ing.prometheusreengineer.minecraft.essential.shadow.*"
fi

jq --arg v "$essential" \
   --arg folder "$folder" \
   --arg prepared "$root/prometheus" \
   --arg core "$root/loader/prometheus-core.jar" \
   --arg patch "$root/$patch" \
   --arg agent "$agent" \
   '(.mods[] | select(.modrinth == "essential")).version = $v
    | .jvm.args += [
        "-Dprometheus.folder=" + $folder,
        "-Dprometheus.offline=true",
        "-Dprometheus.core.path=" + $core,
        "-Dprometheus.patch.minecraft-essential.path=" + $patch
      ] + (if $agent == "" then [] else [$agent] end)
    | .files = [{from: $prepared, to: $folder}] + (.files // [])' verity.json > profile.json
mv profile.json verity.json

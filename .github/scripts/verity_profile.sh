#!/usr/bin/env bash
# Writes the Verity profile a CI job runs: verity.json with Essential pinned to $1, and the Prometheus loader pointed at
# this checkout's jars. Run from the repository root, with target/ (the patch) and loader/ (stage 0, the core and
# patches.json, from the build job) already downloaded.
#
# The game only gets stage 0 (verity.json's mods); the core and the patch come from the paths below, as
# -Dprometheus.core.path and -Dprometheus.patch.minecraft-essential.path, and the core reads patches.json from the
# prometheus folder's cache, offline, so a run never asks GitHub for anything.
#
# With jacoco/jacocoagent.jar present (the verity job downloads it), every game also runs with the JaCoCo agent,
# measuring the patch's classes into coverage/game.exec; verity/Coverage writes it before Verity stops the game. The
# game's class loaders change the patch's bytecode, so the agent keeps the classes as each game ran them in
# coverage/classes: the data only matches those (.github/scripts/game_coverage.py).
set -euo pipefail

essential="$1"
# a path Java on Windows reads too (D:/a/..., not /d/a/...)
root="$(cygpath -m "$PWD" 2>/dev/null || pwd)"
patch="$(ls target/prometheus-*-essential.jar)"
folder="$root/prometheus"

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
   --arg core "$root/loader/prometheus-core.jar" \
   --arg patch "$root/$patch" \
   --arg agent "$agent" \
   '(.mods[] | select(.modrinth == "essential")).version = $v
    | .jvm.args += [
        "-Dprometheus.folder=" + $folder,
        "-Dprometheus.offline=true",
        "-Dprometheus.core.path=" + $core,
        "-Dprometheus.patch.minecraft-essential.path=" + $patch
      ] + (if $agent == "" then [] else [$agent] end)' verity.json > profile.json
mv profile.json verity.json

#!/usr/bin/env bash
# HalloweenPotions のビルド（javac 直叩き）。出力: dist/HalloweenPotions-<version>.jar
set -e
cd "$(dirname "$0")"
V=$(grep -E '^version:' src/main/resources/plugin.yml | awk '{print $2}' | tr -d "'\"")
rm -rf out && mkdir -p out dist
CP=$(ls libs/*.jar | tr '\n' ':')
javac -encoding UTF-8 --release 21 -cp "$CP" -d out $(find src/main/java -name '*.java')
cp src/main/resources/*.yml out/
(cd out && jar cf ../dist/HalloweenPotions-$V.jar .)
echo "built dist/HalloweenPotions-$V.jar"

#!/usr/bin/env bash
UA='Mozilla/5.0 (X11; Linux x86_64) Chrome/120.0'
{
for u in https://ci.enginehub.org/ https://ci.enginehub.org/job/WorldEdit/ https://ci.enginehub.org/job/WorldEdit/lastSuccessfulBuild/ https://ci.enginehub.org/job/WorldEdit/lastSuccessfulBuild/artifact/ https://ci.enginehub.org/job/worldedit/ https://ci.enginehub.org/job/Worldedit/ https://maven.enginehub.org/repo/com/sk89q/worldedit/worldedit-bukkit/7.3.19/ https://maven.enginehub.org/repo/com/sk89q/worldedit/worldedit-bukkit/ ; do
  code=$(curl -g -sS -o /tmp/p.html -w '%{http_code}' -A "$UA" -m 40 "$u" 2>/dev/null)
  echo "== $u -> $code"
  grep -o 'href="[^"]*"' /tmp/p.html 2>/dev/null | grep -i "jar\|worldedit\|artifact" | head -12 | tr '\n' ' '; echo
done
} > diag.txt 2>&1

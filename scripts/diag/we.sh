#!/usr/bin/env bash
UA='TotemOfNull-CI/0.1 (diagnostic)'
{
curl -sS -m 60 -A "$UA" 'https://api.modrinth.com/v2/project/worldedit' | python3 -c "
import sys,json; d=json.load(sys.stdin); print('project', d.get('slug'), d.get('loaders'), (d.get('game_versions') or [])[-4:])"
curl -sS -m 60 -A "$UA" 'https://api.modrinth.com/v2/project/worldedit/version?loaders=%5B%22paper%22%5D' | python3 -c "
import sys,json
for v in json.load(sys.stdin)[:6]:
    print(v['version_number'], v['game_versions'][-3:], v['loaders'], [f['filename'] for f in v['files']][:2], v['files'][0]['url'])"
} > diag.txt 2>&1

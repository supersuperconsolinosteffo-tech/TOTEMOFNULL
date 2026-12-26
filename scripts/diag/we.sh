#!/usr/bin/env bash
UA='TotemOfNull-CI/0.1 (diagnostic)'
{
curl -sS -m 60 -A "$UA" 'https://api.modrinth.com/v2/project/worldedit/version?loaders=%5B%22paper%22%5D&game_versions=%5B%221.21.11%22%5D' | python3 -c "
import sys,json
vs = json.load(sys.stdin)
print('count', len(vs))
for v in vs[:8]:
    print(v['version_number'], v['game_versions'][-3:], [f['filename'] for f in v['files']][:2], v['files'][0]['url'], v['files'][0]['hashes'].get('sha512','')[:16])"
curl -sS -m 60 -A "$UA" 'https://api.modrinth.com/v2/project/fastasyncworldedit/version?loaders=%5B%22paper%22%5D&game_versions=%5B%221.21.11%22%5D' | python3 -c "
import sys,json
vs = json.load(sys.stdin)
print('fawe count', len(vs))
for v in vs[:4]:
    print(v['version_number'], v['game_versions'][-3:], [f['filename'] for f in v['files']][:2], v['files'][0]['url'])"
} > diag.txt 2>&1

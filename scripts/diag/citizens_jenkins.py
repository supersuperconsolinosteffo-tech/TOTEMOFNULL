import datetime, json, traceback, urllib.request

import subprocess
def get(url):
    return subprocess.run(['curl', '-g', '-sSfL', '-A', 'Mozilla/5.0 (X11; Linux x86_64) Chrome/120.0', url],
                          check=True, capture_output=True, text=True, timeout=120).stdout

try:
    out = []
    data = json.loads(get('https://ci.citizensnpcs.co/job/Citizens2/api/json?tree=builds[number,result,timestamp]'))
    out.append('== builds (number result date)')
    for b in data['builds']:
        out.append('%s %s %s' % (b['number'], b['result'], datetime.datetime.fromtimestamp(b['timestamp'] / 1000, datetime.timezone.utc).date()))
    last = json.loads(get('https://ci.citizensnpcs.co/job/Citizens2/lastSuccessfulBuild/api/json?tree=number,artifacts[relativePath]'))
    out.append('== lastSuccessfulBuild %s' % last.get('number'))
    for a in last.get('artifacts', []):
        out.append(a['relativePath'])
except Exception:
    out = ['ERROR', traceback.format_exc()]
open('diag.txt', 'w').write('\n'.join(out) + '\n')

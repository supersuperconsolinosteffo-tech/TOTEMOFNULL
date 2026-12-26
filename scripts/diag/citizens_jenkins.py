import datetime, json, urllib.request

def get(url):
    with urllib.request.urlopen(url, timeout=60) as r:
        return r.read().decode('utf-8', 'replace')

import traceback
out = []
try:
    pass
except Exception:
    pass
try:
  data = json.loads(get('https://ci.citizensnpcs.co/job/Citizens2/api/json?tree=builds[number,result,timestamp]{0,60}'))
except Exception:
  open('diag.txt','w').write(traceback.format_exc()); raise SystemExit(0)
out.append('== builds (number result date)')
for b in data['builds']:
    out.append('%s %s %s' % (b['number'], b['result'], datetime.datetime.utcfromtimestamp(b['timestamp'] / 1000).date()))
last = json.loads(get('https://ci.citizensnpcs.co/job/Citizens2/lastSuccessfulBuild/api/json?tree=number,artifacts[relativePath]'))
out.append('== lastSuccessfulBuild %s' % last.get('number'))
for a in last.get('artifacts', []):
    out.append(a['relativePath'])
open('diag.txt', 'w').write('\n'.join(out) + '\n')

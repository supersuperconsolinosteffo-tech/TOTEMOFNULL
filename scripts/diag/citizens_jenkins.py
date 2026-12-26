import datetime, json, traceback, urllib.request

def get(url):
    req = urllib.request.Request(url, headers={'User-Agent': 'Mozilla/5.0 (X11; Linux x86_64) Chrome/120.0'})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read().decode('utf-8', 'replace')

try:
    out = []
    data = json.loads(get('https://ci.citizensnpcs.co/job/Citizens2/api/json?tree=builds[number,result,timestamp]{0,60}'))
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

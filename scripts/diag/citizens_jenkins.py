import re, subprocess

def get(url):
    r = subprocess.run(['curl', '-g', '-sSL', '-A', 'Mozilla/5.0 (X11; Linux x86_64) Chrome/120.0', '-w', '\n__HTTP__%{http_code}', url],
                       capture_output=True, text=True, timeout=120)
    return r.stdout

out = []
for u in ['https://ci.citizensnpcs.co/job/Citizens2/',
          'https://ci.citizensnpcs.co/job/Citizens2/api/json',
          'https://ci.citizensnpcs.co/job/Citizens2/lastSuccessfulBuild/',
          'https://ci.citizensnpcs.co/job/Citizens2/lastSuccessfulBuild/artifact/',
          'https://ci.citizensnpcs.co/job/Citizens2/lastSuccessfulBuild/api/json']:
    body = get(u)
    code = body.rsplit('__HTTP__', 1)[-1]
    text = body.rsplit('__HTTP__', 1)[0]
    out.append('== %s -> %s (%d bytes)' % (u, code, len(text)))
    builds = sorted(set(re.findall(r'/job/Citizens2/(\d+)/', text)), key=int)
    if builds:
        out.append('builds seen: ' + ' '.join(builds[-40:]))
    arts = sorted(set(re.findall(r'href="([^"]*\.jar)"', text)))
    if arts:
        out.append('jars: ' + ' '.join(arts[:30]))
    if '__' not in text:
        out.append(text[:300])
open('diag.txt', 'w').write('\n'.join(out) + '\n')

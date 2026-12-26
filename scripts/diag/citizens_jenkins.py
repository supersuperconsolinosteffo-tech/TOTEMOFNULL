import re, subprocess

def get(url):
    r = subprocess.run(['curl', '-g', '-sSL', '-A', 'Mozilla/5.0 (X11; Linux x86_64) Chrome/120.0', '-w', '\n__HTTP__%{http_code}', url],
                       capture_output=True, text=True, timeout=120)
    body = r.stdout
    return body.rsplit('__HTTP__', 1)[0], body.rsplit('__HTTP__', 1)[-1]

out = []
for b in ['3763', '3949', '3821', '4000', '4100', '4200']:
    for path in ['', 'artifact/dist/target/']:
        u = 'https://ci.citizensnpcs.co/job/Citizens2/%s/%s' % (b, path)
        text, code = get(u)
        jars = sorted(set(re.findall(r'href="([^"]*\.jar)"', text)))
        out.append('== build %s %s -> %s; jars: %s' % (b, path or '(root)', code, ' '.join(jars[:6])))
open('diag.txt', 'w').write('\n'.join(out) + '\n')

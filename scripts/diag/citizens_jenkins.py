import re, subprocess

def get(url, extra=()):
    r = subprocess.run(['curl', '-g', '-sSL', '-A', 'Mozilla/5.0 (X11; Linux x86_64) Chrome/120.0', *extra,
                        '-w', '\n__HTTP__%{http_code}', url], capture_output=True, text=True, timeout=120)
    return r.stdout.rsplit('__HTTP__', 1)[0], r.stdout.rsplit('__HTTP__', 1)[-1]

out = []
t, c = get('https://ci.citizensnpcs.co/job/Sentinel/')
out.append('Sentinel job root -> %s' % c)
builds = sorted(set(re.findall(r'/job/Sentinel/(\d+)/', t)), key=int)
out.append('Sentinel builds seen: ' + ' '.join(builds[-10:]))
jars = sorted(set(re.findall(r'href="([^"]*\.jar)"', t)))
out.append('Sentinel jars on root: ' + ' '.join(jars[:10]))
if builds:
    b = builds[-1]
    t2, c2 = get('https://ci.citizensnpcs.co/job/Sentinel/%s/' % b)
    out.append('build %s -> %s jars: %s' % (b, c2, ' '.join(sorted(set(re.findall(r'href="([^"]*\.jar)"', t2)))[:8])))
for u in ['https://repo.papermc.io/repository/maven-public/io/papermc/paper/paper-api/1.21.11-R0.1-SNAPSHOT/maven-metadata.xml',
          'https://repo.papermc.io/repository/maven-public/io/papermc/paper/paper-api/1.21.8-R0.1-SNAPSHOT/maven-metadata.xml',
          'https://repo.papermc.io/repository/maven-public/com/sk89q/worldedit/worldedit-bukkit/maven-metadata.xml',
          'https://maven.enginehub.org/repo/com/sk89q/worldedit/worldedit-bukkit/maven-metadata.xml',
          'https://repo.maven.apache.org/maven2/com/sk89q/worldedit/worldedit-bukkit/maven-metadata.xml',
          'https://fill.papermc.io/v3/projects/paper/versions/1.21.11/builds/latest',
          'https://api.papermc.io/v2/projects/paper/versions/1.21.11/builds']:
    t3, c3 = get(u)
    vers = re.findall(r'<version>([^<]+)</version>', t3)
    out.append('%s -> %s %s' % (u.split('://')[1][:90], c3, (' '.join(vers[-6:]) if vers else t3[:160].replace('\n', ' '))))
open('diag.txt', 'w').write('\n'.join(out) + '\n')

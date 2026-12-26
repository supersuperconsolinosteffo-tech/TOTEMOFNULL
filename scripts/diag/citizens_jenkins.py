import os, re, subprocess, zipfile

def run(args):
    return subprocess.run(args, capture_output=True, text=True, timeout=600)

out = []
for b, name in [('3763', 'Citizens-2.0.37-b3763.jar'), ('3821', 'Citizens-2.0.38-b3821.jar'),
                ('3949', 'Citizens-2.0.39-b3949.jar'), ('4000', 'Citizens-2.0.40-b4000.jar'),
                ('4200', 'Citizens-2.0.42-b4200.jar'), ('4287', 'Citizens-2.0.45-b4287.jar')]:
    path = os.path.join('/tmp', name)
    r = run(['curl', '-g', '-sSL', '-A', 'Mozilla/5.0 (X11; Linux x86_64) Chrome/120.0', '-o', path,
             'https://ci.citizensnpcs.co/job/Citizens2/%s/artifact/dist/target/%s' % (b, name)])
    size = os.path.getsize(path) if os.path.exists(path) else -1
    out.append('== %s size=%d rc=%d' % (name, size, r.returncode))
    if size > 0:
        try:
            z = zipfile.ZipFile(path)
            names = z.namelist()
            nms = sorted(set(re.match(r'(net/citizensnpcs/nms/[^/]+)/', n).group(1) for n in names if n.startswith('net/citizensnpcs/nms/')))
            out.append('nms: ' + ' '.join(x.split('/')[-1] for x in nms))
            out.append('classes: %d' % len([n for n in names if n.endswith('.class')]))
        except Exception as e:
            out.append('zip error: %s' % e)
open('diag.txt', 'w').write('\n'.join(out) + '\n')

#!/usr/bin/env python3
"""Resource check for one build of the app (E5: flavors). compile_check.sh stands in for the generated R class with every name the code mentions,
so a resource that does not exist would still compile there and only fail in CI. This looks the names up for real.

Usage (repo root): python3 -I tools/res_check.py [full|lite]    -> prints every missing resource, exit 1 if there is one.
A build's resources are app/src/main/res plus app/src/<variant>/res (the variant's value replaces the shared one); its code is app/src/main/kotlin
plus app/src/<variant>/kotlin; its manifests are app/src/main and app/src/<variant> AndroidManifest.xml.
Checked: R.<type>.<name> in the code, @<type>/<name> in the manifests and in res/ xml files, and the string / plurals / array / color / dimen / bool / integer
values (defined in values/*.xml) against the files for the file-based types (drawable, layout, xml, mipmap, raw, anim, font, menu).
"""
import glob
import os
import re
import sys

root = os.path.dirname(os.path.dirname(os.path.abspath(sys.argv[0])))
variant = sys.argv[1] if len(sys.argv) > 1 else 'full'
dirs = [os.path.join(root, 'app/src/main'), os.path.join(root, 'app/src', variant)]

VALUE_TYPES = {'string', 'plurals', 'array', 'color', 'dimen', 'bool', 'integer', 'style', 'attr', 'id'}
FILE_TYPES = {'drawable', 'layout', 'xml', 'mipmap', 'raw', 'anim', 'font', 'menu', 'animator', 'interpolator'}
TAG_TYPE = {'string': 'string', 'plurals': 'plurals', 'string-array': 'array', 'array': 'array', 'integer-array': 'array', 'color': 'color',
            'dimen': 'dimen', 'bool': 'bool', 'integer': 'integer', 'style': 'style', 'attr': 'attr', 'item': None}

defined = {t: set() for t in VALUE_TYPES | FILE_TYPES}
for d in dirs:
    for f in glob.glob(os.path.join(d, 'res', 'values*', '*.xml')):
        text = open(f, encoding='utf-8').read()
        for tag, name in re.findall(r'<([a-z-]+)\s+name="([^"]+)"', text):
            t = TAG_TYPE.get(tag)
            if t:
                defined[t].add(name.replace('.', '_'))
        for name in re.findall(r'<item\s+[^>]*name="([^"]+)"[^>]*type="id"', text):
            defined['id'].add(name)
        for m in re.findall(r'@\+id/([A-Za-z0-9_]+)', text):
            defined['id'].add(m)
    for f in glob.glob(os.path.join(d, 'res', '*', '*')):
        folder = os.path.basename(os.path.dirname(f))
        t = folder.split('-')[0]
        if t in FILE_TYPES:
            defined[t].add(os.path.splitext(os.path.basename(f))[0])
    # ids declared in layouts
    for f in glob.glob(os.path.join(d, 'res', 'layout*', '*.xml')):
        for m in re.findall(r'@\+id/([A-Za-z0-9_]+)', open(f, encoding='utf-8').read()):
            defined['id'].add(m)

missing = []
def need(kind, name, where):
    name = name.replace('.', '_')
    if kind in ('attr', 'styleable', 'id', 'style') or kind not in defined:
        return  # system or generated names are not checked
    if name not in defined[kind]:
        missing.append('%s: %s/%s is not defined' % (os.path.relpath(where, root), kind, name))

for d in dirs:
    for f in glob.glob(os.path.join(d, 'kotlin', '**', '*.kt'), recursive=True):
        text = open(f, encoding='utf-8').read()
        for kind, name in re.findall(r'(?<![A-Za-z_.])R\.([a-z]+)\.([A-Za-z_0-9]+)', text):
            need(kind, name, f)
    manifests = [os.path.join(d, 'AndroidManifest.xml')]
    manifests += glob.glob(os.path.join(d, 'res', '**', '*.xml'), recursive=True)
    for f in manifests:
        if not os.path.exists(f):
            continue
        text = open(f, encoding='utf-8').read()
        for kind, name in re.findall(r'@(?!android:)([a-z]+)/([A-Za-z_0-9.]+)', text):
            need(kind, name, f)

for line in sorted(set(missing)):
    print(line)
print('resource check (%s): %s' % (variant, 'MISSING: %d' % len(set(missing)) if missing else 'ok'))
sys.exit(1 if missing else 0)

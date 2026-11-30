# Writes a stand-in for the class the AIDL compiler generates from IVault.aidl (only the method list), so Kotlin code can be compile-checked offline.
# Usage: python3 -I tools/aidl_stub.py <IVault.aidl> <out IVault.java>   (used by tools/compile_check.sh and tools/vault_compile_check.sh)
import re, sys
src = re.sub(r'/\*.*?\*/', '', open(sys.argv[1], encoding='utf-8').read(), flags=re.S)
body = src[src.index('interface IVault'):]
# The real AIDL compiler refuses a type that is not imported (CI run #130 failed on it); the stand-in would not notice, so check it here.
imported = set(re.findall(r'^import\s+[\w\.]+\.(\w+);', src, flags=re.M))
known = {'int', 'long', 'boolean', 'byte', 'short', 'char', 'float', 'double', 'void', 'String', 'List', 'IBinder'}
missing = set()
for m in re.finditer(r'^\s*([\w<>\[\]\.]+)\s+(\w+)\(([^)]*)\);', body, flags=re.M):
    for t in [m.group(1)] + [re.sub(r'^(in|out|inout)\s+', '', a.strip()).rsplit(' ', 1)[0] for a in m.group(3).split(',') if a.strip()]:
        for word in re.findall(r'\w+', t):
            if word not in known and word not in imported:
                missing.add(word)
if missing:
    sys.exit('IVault.aidl uses types it does not import (the AIDL compiler would refuse it): ' + ', '.join(sorted(missing)))
out = ['package com.monsoonscript.vault;', 'public interface IVault extends android.os.IInterface {']
for m in re.finditer(r'^\s*([\w<>\[\]\.]+)\s+(\w+)\(([^)]*)\);', body, flags=re.M):
    ret, name, args = m.groups()
    conv = lambda t: t.replace('Uri', 'android.net.Uri').replace('ParcelFileDescriptor', 'android.os.ParcelFileDescriptor').replace('List<', 'java.util.List<')
    params = ', '.join(conv(re.sub(r'^in\s+', '', a.strip())) for a in args.split(',') if a.strip())
    out.append('  %s %s(%s) throws android.os.RemoteException;' % (conv(ret), name, params))
out += ['  abstract class Stub extends android.os.Binder implements IVault {',
        '    public static IVault asInterface(android.os.IBinder obj) { return null; }',
        '    public android.os.IBinder asBinder() { return this; }', '  }', '}']
open(sys.argv[2], 'w').write('\n'.join(out) + '\n')

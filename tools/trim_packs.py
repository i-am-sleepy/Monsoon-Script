#!/usr/bin/env python3
"""Cut the full prediction packs down for the lite app (E5, D133): app/src/full/assets/predict -> app/src/lite/assets/predict.

Usage (repo root): python3 -I tools/trim_packs.py

Per language pack (en, bn, rom): keep the WORDS most frequent words (ties: the earlier word in the sorted list), the BIGRAMS most frequent word pairs
whose two words were both kept, and no trigrams. Word ids change (they are the index in the sorted word list), so the pair lists and the
Banglish-to-Bangla bridge (rom2bn.bin) are rewritten with the new ids. The format of both files is unchanged (see tools/pack_wm_data.py and
app/src/main/kotlin/.../predict/Bridge.kt), so the same reader code runs on them. Run again after tools/pack_wm_data.py or BridgeBuilder changed the full files;
predict/LitePacksTest checks that the lite files are in step with the full ones.
"""
import os
import struct
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, 'app/src/full/assets/predict')
DST = os.path.join(ROOT, 'app/src/lite/assets/predict')
WORDS = 30_000
BIGRAMS = {'en': 30_000, 'bn': 30_000, 'rom': 0}  # rom has no pairs in the full pack either (D41)


def read_pack(path):
    d = open(path, 'rb').read()
    assert d[:4] == b'MSLM' and struct.unpack_from('<H', d, 4)[0] == 1
    nw, nb, nt = struct.unpack_from('<III', d, 8)
    off_words, off_blob, off_counts, off_bi, off_tri = struct.unpack_from('<IIIII', d, 20)
    total = struct.unpack_from('<Q', d, 40)[0]
    offs = struct.unpack_from('<%dI' % (nw + 1), d, off_words)
    words = [d[off_blob + offs[i]:off_blob + offs[i + 1]] for i in range(nw)]
    counts = list(d[off_counts:off_counts + nw])
    bigrams = []
    for p in range(off_bi, off_bi + nb * 7, 7):
        bigrams.append((int.from_bytes(d[p:p + 3], 'little'), int.from_bytes(d[p + 3:p + 6], 'little'), d[p + 6]))
    return words, counts, bigrams, total


def decode(q):
    return 2.0 ** (q / 10.0)


def write_pack(path, words, counts, bigrams, total):
    blob = b''.join(words)
    offsets = [0]
    for w in words:
        offsets.append(offsets[-1] + len(w))
    off_words = 48
    off_blob = off_words + 4 * (len(words) + 1)
    off_counts = off_blob + len(blob)
    off_bi = off_counts + len(words)
    off_tri = off_bi + 7 * len(bigrams)
    out = bytearray()
    out += b'MSLM' + struct.pack('<HH', 1, 0)
    out += struct.pack('<III', len(words), len(bigrams), 0)
    out += struct.pack('<IIIII', off_words, off_blob, off_counts, off_bi, off_tri)
    out += struct.pack('<Q', total)
    assert len(out) == 48
    out += struct.pack('<%dI' % len(offsets), *offsets)
    out += blob
    out += bytes(counts)
    for a, b, q in bigrams:
        out += a.to_bytes(3, 'little') + b.to_bytes(3, 'little') + bytes([q])
    open(path, 'wb').write(out)


def trim(name):
    words, counts, bigrams, total = read_pack(os.path.join(SRC, name + '.mslm'))
    order = sorted(range(len(words)), key=lambda i: (-counts[i], i))
    keep_old = sorted(order[:WORDS])  # old ids, ascending = still sorted by code point
    new_id = {old: new for new, old in enumerate(keep_old)}
    dropped = sum(decode(counts[i]) for i in range(len(words)) if i not in new_id)
    new_total = max(1, int(round(total - dropped)))
    pairs = [(new_id[a], new_id[b], q) for a, b, q in bigrams if a in new_id and b in new_id]
    pairs.sort(key=lambda t: (-t[2], t[0], t[1]))
    pairs = sorted(pairs[:BIGRAMS[name]], key=lambda t: (t[0], t[1]))
    write_pack(os.path.join(DST, name + '.mslm'), [words[i] for i in keep_old], [counts[i] for i in keep_old], pairs, new_total)
    print('%s: %d words, %d pairs, total %d -> %d' % (name, len(keep_old), len(pairs), total, new_total))
    return new_id


def main():
    os.makedirs(DST, exist_ok=True)
    ids = {n: trim(n) for n in ('en', 'bn', 'rom')}
    d = open(os.path.join(SRC, 'rom2bn.bin'), 'rb').read()
    assert d[:4] == b'MSBR'
    rom_n, bn_n = struct.unpack_from('<II', d, 8)
    keep_rom = sorted(ids['rom'])
    out = bytearray(b'MSBR' + struct.pack('<HH', 1, 0) + struct.pack('<II', len(keep_rom), len(ids['bn'])))
    linked = 0
    for old in keep_rom:
        v = int.from_bytes(d[16 + 3 * old:19 + 3 * old], 'little') - 1  # old bn id, -1 = none
        new = ids['bn'].get(v, -1) if v >= 0 else -1
        linked += new >= 0
        out += (new + 1).to_bytes(3, 'little')
    open(os.path.join(DST, 'rom2bn.bin'), 'wb').write(out)
    print('rom2bn.bin: %d rom words, %d linked to a kept Bangla word' % (len(keep_rom), linked))
    for f in sorted(os.listdir(DST)):
        print('  %s %d bytes' % (f, os.path.getsize(os.path.join(DST, f))))


main()

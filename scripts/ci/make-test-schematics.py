#!/usr/bin/env python3
"""Writes the small deterministic Sponge schematics used by the live construction phase.

Run from the repository root: python3 scripts/ci/make-test-schematics.py
Output: functional-tests/schematics/*.schem. The files are committed, so CI does not regenerate them; the script
exists so that every file can be reproduced and reviewed.

Sponge cell order is (y, z, x): index = (y * length + z) * width + x. Varints encode the palette indices.
"""
import gzip
import os
import struct
import sys

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', 'functional-tests', 'schematics')


def nbt_string(s):
    b = s.encode('utf-8')
    return struct.pack('>H', len(b)) + b


def nbt_payload(tag, value):
    if tag == 2:
        return struct.pack('>h', value)
    if tag == 3:
        return struct.pack('>i', value)
    if tag == 7:
        return struct.pack('>i', len(value)) + bytes(value)
    if tag == 8:
        return nbt_string(value)
    if tag == 9:
        elem_tag, items = value
        out = struct.pack('>bi', elem_tag, len(items))
        for item in items:
            out += nbt_payload(elem_tag, item)
        return out
    if tag == 10:
        return nbt_compound_body(value)
    if tag == 11:
        return struct.pack('>i', len(value)) + b''.join(struct.pack('>i', v) for v in value)
    raise ValueError('unsupported tag %d' % tag)


def nbt_compound_body(entries):
    out = b''
    for name, (tag, value) in entries:
        out += struct.pack('>b', tag) + nbt_string(name) + nbt_payload(tag, value)
    return out + b'\x00'


def varints(values):
    out = bytearray()
    for v in values:
        while v & ~0x7F:
            out.append((v & 0x7F) | 0x80)
            v >>= 7
        out.append(v)
    return bytes(out)


def root_file(body):
    """A Sponge file is one unnamed-by-convention root compound: tag 10, the name "Schematic", then the entries."""
    return b'\x0a' + nbt_string('Schematic') + body


def v3(width, height, length, states, cells, version=3):
    palette = [(state, (3, index)) for index, state in enumerate(states)]
    blocks = [
        ('Palette', (10, palette)),
        ('Data', (7, varints(cells))),
        ('BlockEntities', (9, (10, []))),
    ]
    root = [
        ('Version', (3, version)),
        ('DataVersion', (3, 4189)),
        ('Width', (2, width)),
        ('Height', (2, height)),
        ('Length', (2, length)),
        ('Offset', (11, [0, 0, 0])),
        ('Blocks', (10, blocks)),
    ]
    return root_file(nbt_compound_body(root))


def v2(width, height, length, states, cells):
    palette = [(state, (3, index)) for index, state in enumerate(states)]
    root = [
        ('Version', (3, 2)),
        ('DataVersion', (3, 3700)),
        ('Width', (2, width)),
        ('Height', (2, height)),
        ('Length', (2, length)),
        ('Offset', (11, [5, -2, 3])),
        ('PaletteMax', (3, len(states))),
        ('Palette', (10, palette)),
        ('BlockData', (7, varints(cells))),
        ('BlockEntities', (9, (10, []))),
    ]
    return root_file(nbt_compound_body(root))


def write(name, data, gzipped):
    path = os.path.join(OUT, name + '.schem')
    payload = gzip.compress(data, mtime=0) if gzipped else data
    with open(path, 'wb') as f:
        f.write(payload)
    print('wrote', os.path.relpath(path), len(payload), 'bytes')


def main():
    os.makedirs(OUT, exist_ok=True)
    # ft-wall: 6 wide, 3 high, 2 long, 24 planned blocks (6 air skipped). Two builders are needed.
    # y0: stone bricks across both rows. y1 (row z0): log axis x, log axis z, stairs east, stairs west,
    # planks, log axis y. y2 (row z0): top slabs over y1.
    wall_states = ['minecraft:stone_bricks', 'minecraft:air', 'minecraft:oak_log[axis=x]',
                   'minecraft:oak_log[axis=z]', 'minecraft:oak_stairs[facing=east,half=bottom]',
                   'minecraft:oak_stairs[facing=west,half=bottom]', 'minecraft:oak_planks',
                   'minecraft:oak_log[axis=y]', 'minecraft:stone_brick_slab[type=top]']
    w, h, l = 6, 3, 2
    wall = [0] * (w * h * l)
    def idx(x, y, z):
        return (y * l + z) * w + x
    for x in range(w):
        for z in range(l):
            wall[idx(x, 0, z)] = 0
    for x, state in enumerate([2, 3, 4, 5, 6, 7]):
        wall[idx(x, 1, 0)] = state
    for x in range(w):
        wall[idx(x, 1, 1)] = 1
        wall[idx(x, 2, 0)] = 8
        wall[idx(x, 2, 1)] = 1
    write('ft-wall', v3(w, h, l, wall_states, wall), gzipped=True)

    # ft-stair: 2 wide, 2 high, 1 long, 3 planned blocks (1 air skipped). Written as an uncompressed v2 file, and
    # built by a single NPC.
    stair_states = ['minecraft:stone', 'minecraft:air', 'minecraft:oak_stairs[facing=north,half=bottom]']
    stair_cells = [0, 0, 2, 1]
    write('ft-stair', v2(2, 2, 1, stair_states, stair_cells), gzipped=False)

    # ft-tower: 3 x 6 x 3 stone bricks, 54 blocks. Used by the cancel scenario, so it takes long enough to interrupt.
    tower_states = ['minecraft:stone_bricks']
    write('ft-tower', v3(3, 6, 3, tower_states, [0] * 54), gzipped=True)

    # Invalid on purpose: the palette names a block that does not exist. Rejected when the build starts.
    write('ft-bad-block', v3(1, 1, 1, ['minecraft:not_a_real_block'], [0]), gzipped=True)

    # Invalid on purpose: Sponge version 1 is not supported.
    write('ft-bad-version', v3(1, 1, 1, ['minecraft:stone'], [0], version=1), gzipped=True)
    return 0


if __name__ == '__main__':
    sys.exit(main())

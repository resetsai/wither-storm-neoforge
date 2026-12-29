#!/usr/bin/env python3
"""Create an optional diagnostic pack for the isolated flex-showcase profile."""
import binascii
from pathlib import Path
import struct
import zlib

# Asymmetric rows of eight colors. Green outside the strip signals a UV overrun.
ROWS = (
    (0xFF3344,0xFFA600,0xEFEE11,0x22CCCC,0x4090FF,0x7344D0,0xBE44CD,0xF0F1F2),
    (0x222728,0x75B8FF,0xDE4477,0xE7DECF,0x7344D0,0xF69540,0x0CBDF8,0x991122),
)


def image():
    def color(x, y):
        # Twice the resolution of the 64 by 64 layout.
        x, y = x//2 - 8, y//2 - 49
        value = ROWS[y][x] if 0 <= y < 2 and 0 <= x < 8 else 0x00FF00
        return value.to_bytes(3, 'big') + b'\xff'

    def chunk(tag, data):
        return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', binascii.crc32(tag+data))

    raw = b''.join(b'\x00'+b''.join(color(x,y) for x in range(128)) for y in range(128))
    return (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR',struct.pack('>IIBBBBB',128,128,8,6,0,0,0))
            + chunk(b'IDAT',zlib.compress(raw)) + chunk(b'IEND',b''))


def main():
    root = Path(__file__).resolve().parents[1] / 'run/flex-showcase/resourcepacks/shot-uv-check'
    paths = {'pack.mcmeta': b'{"pack":{"pack_format":34,"description":"Shot UV check, 128px"}}\n',
             'assets/minecraft/textures/entity/wither/wither.png': image()}
    if root.exists():
        if all((root/name).is_file() and (root/name).read_bytes() == data for name,data in paths.items()):
            print('Shot UV test pack ready')
            return
        raise SystemExit(f'Existing pack differs, leaving it alone: {root}')
    root.mkdir(parents=True)
    for name,data in paths.items():
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        with path.open('xb') as output:
            output.write(data)
    print('Created local test pack', root.name)


if __name__ == '__main__':
    main()

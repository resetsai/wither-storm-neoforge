#!/usr/bin/env python3
"""Check an isolated 1:1 mouth rehearsal. Optional raw frames need Pillow."""
import argparse
from math import dist, radians, tan
from pathlib import Path
import re

from shot_uv_fixture import ROWS

DISTANCES = {'Near': 35, 'Mid': 160, 'Far': 441, 'Tiny': 990}
STAGES = ['Stock', 'Check', 'Back']


def expect(cond, reason):
    if not cond:
        raise ValueError(reason)


def log_check(text, shader):
    expect('BUILD SUCCESSFUL' in text and 'BUILD FAILED' not in text and 'invalid director input' not in text
           and 'native projectile check failed' not in text, 'Runner did not complete')
    expect(('Using shaderpack: MakeUp-UltraFast-9.6b.zip' in text) == shader, 'Unexpected shader pack')
    loaded = re.findall(r'\[Dev: Marked (\d+ chunks in Overworld from .*?) to be force loaded\]', text)
    removed = re.findall(r'\[Dev: Unmarked (\d+ chunks in Overworld from .*?) for force loading\]', text)
    expect(loaded == removed == ['18 chunks in Overworld from [6, 71] to [8, 76]',
                                 '36 chunks in Overworld from [6, 77] to [9, 85]'], 'Chunk fixture')
    expect(text.count('STORM_SHOT_READY chunks=54 ') == 1 and '[Dev] VOL_B_READY' in text
           and '[Dev] VOLLEY_REHEARSE_PRESERVED' in text and 'op=stop 整模 STOP' in text, 'Target or cleanup')
    expect(re.findall(r'\[showcase\] \d+ /tick (.+)', text) == ['freeze', 'step 77', 'step 2', 'unfreeze'],
           'Wrong tick steps')
    fires = re.findall(r'STORM_VOLLEY id=([\da-f-]+) h=1 target=122, 270, 1340 live=false age=(\d+)', text)
    expect(len(fires) == text.count('STORM_VOLLEY ') == 2 and fires[0][0] == fires[1][0]
           and [t for _, t in fires] == ['72', '84'] and text.count('STORM_SHOT_HIT ') == 1
           and 'head=1 age=12' in text and 'target=122, 270, 1340 result=rehearsal' in text, 'Actual rehearsal')
    oracle = 'STORM_SHOT_UV head=WITHER_SKULL corners=64 quads=16 maxError=0.0'
    expect(text.count(oracle) == text.count('STORM_SHOT_UV ') == 3
           and re.findall(r'STORM_SHOT_PACK fixture=(\w+)', text) == ['true', 'false'], 'Native model or reload')
    shots = re.findall(r'\[showcase\] VIEW Uv([A-Za-z0-9_]*?)(Stock|Check|Back)(\w+) fps=\d+ '
                       r'pos=\(([^)]+)\) yaw=([-\d.]+) pitch=([-\d.]+)', text)
    expect([s+d for _, s, d, *_ in shots] == [s+d for s in STAGES for d in DISTANCES]
           and len({p for p, *_ in shots}) == 1, 'Missing or reordered views')
    prefix = 'Uv'+shots[0][0]
    markers = [oracle, 'STORM_SHOT_READY ', 'op=rehearse ', 'live=false age=72 ', '/tick step 2']
    for i, stage in enumerate(STAGES):
        if i:
            markers += [oracle, 'STORM_SHOT_PACK fixture='+('true' if i == 1 else 'false')]
        markers += ['VIEW '+prefix+stage+d+' ' for d in DISTANCES]
    markers += ['/tick unfreeze', 'STORM_SHOT_HIT ', 'live=false age=84 ', 'op=stop ']
    i = 0
    for m in markers:
        i = text.index(m, i) + len(m)
    for _, _, name, point, yaw, pitch in shots:
        eye = tuple(float(n) for n in point.split(', '))
        expect(dist(eye, (119.424,274.474,1267.038+DISTANCES[name])) < 1e-5
               and float(yaw) == 180 and float(pitch) == 0, 'Camera changed')
    return prefix


def controls(text, shader):
    tweaks = [('quads=16', 'quads=15'), ('maxError=0.0', 'maxError=0.1'),
              ('step 77', 'step 76'), ('fixture=true', 'fixture=false'),
              ('head=1 age=12', 'head=0 age=12'), ('live=false', 'live=true'),
              ('StockNear fps', 'StockFar fps'), ('119.424,', '118.424,'),
              ('Unmarked 36', 'Unmarked 35'), ('chunks=54 ', 'chunks=53 '),
              ('result=rehearsal', 'result=stopped'), ('BUILD SUCCESSFUL', 'BUILD FAILED')]
    for old, new in tweaks:
        expect(old in text, 'Missing negative case '+old)
        try:
            log_check(text.replace(old,new,1), shader)
        except ValueError:
            continue
        raise ValueError('False pass: '+old)
    return len(tweaks)


def samples(frames, prefix, shader):
    from PIL import Image
    expected = [tuple(round((c >> b & 255)*160/255) for b in (16,8,0)) for row in ROWS for c in row]
    for name, distance in DISTANCES.items():
        strip = []
        for stage in STAGES:
            path = frames / (prefix+stage+name+'.png')
            with Image.open(path) as frame:
                w,h = frame.size
                step = h/(tan(radians(23))*(distance-8))
                strip.append([frame.getpixel((int(w/2+(x-3.5)*step), int(h/2+(y+2.5)*step)))[:3]
                              for y in range(2) for x in range(8)])
        stock, check, back = strip

        def errors(a, b):
            return [max(abs(x-y) for x,y in zip(l,r)) for l,r in zip(a,b)]

        restore = errors(stock, back)
        if shader:
            # Tone mapping and temporal filters can change values in both directions.
            changed = sum(d >= 16 for d in errors(stock, check))
            expect(changed >= 12 and 4*sum(restore) < sum(errors(stock, check)),
                   'Weak or persistent palette switch at '+name)
            print(f'{name} centers changed by >=16: {changed}/16, restoration peak {max(restore)}')
        else:
            palette = errors(expected, check)
            expect(max(palette) <= 2 and max(restore) <= 2, 'Unexpected stock pixels at '+name)
            print(f'{name} pixel pitch {step:.3f}, swatch error {max(palette)}, restoration peak {max(restore)}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('log', type=Path)
    parser.add_argument('--makeup', action='store_true')
    parser.add_argument('--frames', type=Path, help='raw screenshots from the same run')
    parser.add_argument('--negatives', action='store_true')
    args = parser.parse_args()
    log = args.log.read_text(encoding='utf-8')
    tag = log_check(log, args.makeup)
    print(tag, 'native UV 64/64 before, during and after reload, 12 measured camera poses, 1 rehearsal')
    if args.negatives:
        print(controls(log, args.makeup), 'negative controls rejected')
    if args.frames:
        samples(args.frames, tag, args.makeup)

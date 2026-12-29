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


def shift(distance, paired):
    # Move the lens parallel to the plane. At the front of the target wall,
    # even the rightmost corner ray passes it by more than three blocks.
    return (distance-8)*0.25 if paired and distance > 35 else 0


def check_pair(text, prefix):
    # A local chat echo is not a second independent server observation.
    text = re.sub(r'^.*\[System\] \[CHAT\].*$', '', text, flags=re.MULTILINE)
    label = "Pair"+prefix[2:]
    shots = re.findall(r'\[showcase\] VIEW Pair(\w+) fps=\d+ pos=\(([^)]+)\) yaw=([-\d.]+) pitch=([-\d.]+)', text)
    expect(['Pair'+n for n, *_ in shots] == [label+s for s in ('Before','Native','Empty')], 'Reference frames')
    for _, point, yaw, pitch in shots:
        eye = tuple(float(n) for n in point.split(', '))
        expect(dist(eye, (130.424,274.474,1307.038)) < 1e-5 and float(yaw) == 180 and float(pitch) == 0,
               'Reference camera')
    expect(re.findall(r'SHOT_WITNESS_TOTAL n=(\d+)', text) == list('11110'), 'Missing or extra projectiles')
    witness = re.findall(r'SHOT_WITNESS pos=\(([^)]+)\) camera=\(([^)]+)\) rot=([-\d.]+),([-\d.]+) '
                         r'age=(\d+) compiled=(\w+) distanceOK=(\w+) dangerous=(\w+)', text)
    expect(len(witness) == text.count('SHOT_WITNESS pos=') == 4, 'Missing projectile samples')
    for i, (position, camera, yaw, pitch, age, compiled, near, dangerous) in enumerate(witness):
        point = tuple(float(n) for n in position.split(', '))
        expect(dist(point, (130.76775,274.224,1305.788)) < 1e-5 and dangerous=='false', 'Wrong reference entity')
        if i >= 2:
            expect(camera == shots[1][1] and float(pitch) == 0 and abs(float(yaw)) == 180
                   and age == '79' and compiled == near == 'true', 'Uncompiled or off-axis projectile')
    cursor = 0
    for token in ['[Dev: Changed the block at 141, 286, 1303]', '[Dev: Summoned new Wither Skull]',
                  '/tick step 6', '[Dev: Teleported Wither Skull', '/tick step 71', 'live=false age=72 ',
                  '/tick step 2', 'fov 46', 'VIEW '+label+'Before', 'SHOT_WITNESS_TOTAL n=1',
                  '[Dev] UV_NATIVE_READY', 'VIEW '+label+'Native', 'SHOT_WITNESS_TOTAL n=1',
                  '[Dev: Killed Wither Skull]', '[Dev] UV_NATIVE_GONE', 'SHOT_WITNESS_TOTAL n=0',
                  'VIEW '+label+'Empty', '[Dev: Successfully filled 1 block(s)]', 'VIEW '+prefix+'StockNear']:
        cursor = text.index(token, cursor) + len(token)


def cover_log(text, prefix, shader):
    label = 'Cover'+prefix[2:]
    views = re.findall(r'\[showcase\] VIEW Cover(\w+) fps=\d+ pos=\(([^)]+)\) yaw=([-\d.]+) pitch=([-\d.]+)',text)
    expect(['Cover'+tag for tag,*_ in views] == [label+k for k in ('Free','Closed','Slit','Clear')],
           'Wall views')
    for _, point, yaw, pitch in views:
        eye = tuple(float(n) for n in point.split(', '))
        expect(dist(eye,(119.424,274.474,1302.038)) < 1e-5 and float(yaw) == 180 and float(pitch) == 0,
               'Wall view moved')
    cursor = 0
    for token in ['VIEW '+prefix+'StockNear','VIEW '+label+'Free','[Dev: Successfully filled 165 block(s)]',
                  'VIEW '+label+'Closed','[Dev: Successfully filled 45 block(s)]','VIEW '+label+'Slit',
                  '[Dev: Successfully filled 120 block(s)]','VIEW '+label+'Clear','VIEW '+prefix+'StockMid']:
        cursor = text.index(token,cursor)+len(token)
    expect('Storm shot using basic UVs' not in text and 'Storm projectile display paused' not in text,
           'Render fallback')
    layers = re.findall(r'STORM_SHOT_LAYER material=entity_translucent depth=(\d+)',text)
    expect((len(layers) == 3 and all(int(b)>1 for b in layers)) if shader else not layers, 'Wrong active material')


def log_check(text, shader, paired=False, cover=False):
    expect('BUILD SUCCESSFUL' in text and 'BUILD FAILED' not in text and 'invalid director input' not in text
           and 'native projectile check failed' not in text, 'Runner did not complete')
    expect(('Using shaderpack: MakeUp-UltraFast-9.6b.zip' in text) == shader, 'Unexpected shader pack')
    loaded = re.findall(r'\[Dev: Marked (\d+ chunks in Overworld from .*?) to be force loaded\]', text)
    removed = re.findall(r'\[Dev: Unmarked (\d+ chunks in Overworld from .*?) for force loading\]', text)
    expect(loaded == removed == ['18 chunks in Overworld from [6, 71] to [8, 76]',
                                 '36 chunks in Overworld from [6, 77] to [9, 85]'], 'Chunk fixture')
    expect(text.count('STORM_SHOT_READY chunks=54 ') == 1 and '[Dev] VOL_B_READY' in text
           and '[Dev] VOLLEY_REHEARSE_PRESERVED' in text and 'op=stop 整模 STOP' in text, 'Target or cleanup')
    steps = ['step 6', 'step 71'] if paired else ['step 77']
    expect(re.findall(r'\[showcase\] \d+ /tick (.+)', text) == ['freeze', *steps, 'step 2', 'unfreeze'],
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
        expect(dist(eye, (119.424-shift(DISTANCES[name], paired),274.474,1267.038+DISTANCES[name])) < 1e-5
               and float(yaw) == 180 and float(pitch) == 0, 'Camera changed')
    if paired:
        check_pair(text, prefix)
    if cover:
        cover_log(text, prefix, shader)
    return prefix


def controls(text, shader, paired=False, cover=False):
    tweaks = [('quads=16', 'quads=15'), ('maxError=0.0', 'maxError=0.1'),
              ('step 71' if paired else 'step 77', 'step 76'), ('fixture=true', 'fixture=false'),
              ('head=1 age=12', 'head=0 age=12'), ('live=false', 'live=true'),
              ('StockNear fps', 'StockFar fps'), ('119.424,', '118.424,'),
              ('Unmarked 36', 'Unmarked 35'), ('chunks=54 ', 'chunks=53 '),
              ('result=rehearsal', 'result=stopped'), ('BUILD SUCCESSFUL', 'BUILD FAILED')]
    if paired:
        tweaks += [('81.424,', '119.424,'), ('age=79 compiled=true', 'age=79 compiled=false'),
                   ('[Dev] UV_NATIVE_READY', 'ABSENT'), ('[Dev] UV_NATIVE_GONE', 'PRESENT'),
                   ('age=79 compiled=true distanceOK=true dangerous=false',
                    'age=79 compiled=true distanceOK=true dangerous=true'),
                   ('Native fps=', 'Empty fps='), ('SHOT_WITNESS_TOTAL n=0', 'SHOT_WITNESS_TOTAL n=1')]
    if cover:
        tweaks += [('filled 165 block(s)', 'filled 164 block(s)'), ('Slit fps=', 'Clear fps='),
                   ('filled 120 block(s)', 'filled 119 block(s)')]
        if shader:
            tweaks.append(('STORM_SHOT_LAYER material=entity_translucent', 'fallback'))
    for old, new in tweaks:
        expect(old in text, 'Missing negative case '+old)
        try:
            log_check(text.replace(old,new,1), shader, paired, cover)
        except ValueError:
            continue
        raise ValueError('False pass: '+old)
    return len(tweaks)


def compare_pair(frames, prefix, shader, cover=False):
    from PIL import Image
    # The two faces are 16 blocks at depth 32, and 0.5 block at depth 1.
    # Capture only statistics. Never extract or redistribute game textures.
    def centers(stage, offsets=(0.,)):
        with Image.open(frames / ('Pair'+prefix[2:]+stage+'.png')) as image:
            w,h = image.size
            f = h/(2*tan(radians(23)))
            s = f/16
            return [[image.getpixel((int(w/2+side*11*f/32+(x-3.5+dx)*s), int(h/2+(y+2.5+dy)*s)))[:3]
                     for y in range(2) for x in range(8) for dx in offsets for dy in offsets] for side in (-1,1)]

    left,right = centers('Native')
    old,reference = centers('Before')
    kept,sky = centers('Empty')
    def errors(a,b):
        return [max(abs(x-y) for x,y in zip(l,r)) for l,r in zip(a,b)]
    cleared = sum(e>10 for e in errors(right,sky))
    before = max(errors(old,left)+errors(reference,right))
    after = max(errors(left,kept))
    expect(cleared >= 10, 'Removing the game projectile did not clear its silhouette')
    delta = errors(left,right)
    mean = sum(abs(x-y) for a,b in zip(left,right) for x,y in zip(a,b))/48
    if shader and cover:
        # MakeUp 9.6b at this specific time and angle, not a pack-independent bound.
        expect(mean < 16, 'Lit material diverges from the reference projectile')
    print(f'Projected mouth centers, mean absolute channel difference {mean:.2f}')
    if not shader:
        dense = errors(*centers('Native', (-.4, -.2, 0, .2, .4)))
        expect(max(dense) <= 2 and max(before, after) <= 2, 'Stock mouth brightness or placement')
        print(f'Native mouth interiors, {len(dense)} sample pairs, peak {max(dense)}')
    print(f'Native pair, cleared sites {cleared}/16, maximum channel difference {max(delta)}, '
          f'repeat peak {before}, left after cleanup {after}')


def cover_frames(frames, prefix):
    from PIL import Image
    def centers(stage):
        with Image.open(frames / ('Cover'+prefix[2:]+stage+'.png')) as im:
            w,h = im.size
            step = h/(tan(radians(23))*27)
            return [im.getpixel((int(w/2+(x-3.5)*step),int(h/2+(y+2.5)*step)))[:3]
                    for y in range(2) for x in range(8)]
    free,wall,gap,back = [centers(stage) for stage in ('Free','Closed','Slit','Clear')]
    # Compare with this view's measured wall and projectile colors. Hard-coded
    # thresholds on red fail under different light or color-mapping settings.
    visible = []
    for i,(a,b,c,d) in enumerate(zip(free,wall,gap,back)):
        span = dist(b,d)
        expect(span > 15 and dist(a,d) < .45*span, 'Ambiguous or unrestored mouth sample '+str(i))
        if dist(c,d) < dist(c,b):
            visible.append(i)
    expect(visible == [3,4,11,12], 'Wrong aperture in mouth '+str(visible))
    print('Mouth sites without wall, closed, center slit, cleared: 16, 0, 4, 16')


def samples(frames, prefix, shader, paired=False):
    from PIL import Image
    expected = [tuple(round((c >> b & 255)*186/255) for b in (16,8,0)) for row in ROWS for c in row]
    for name, distance in DISTANCES.items():
        strip = []
        for stage in STAGES:
            path = frames / (prefix+stage+name+'.png')
            with Image.open(path) as frame:
                w,h = frame.size
                step = h/(tan(radians(23))*(distance-8))
                u = w/2+shift(distance, paired)*step/2
                strip.append([frame.getpixel((int(u+(x-3.5)*step), int(h/2+(y+2.5)*step)))[:3]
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
    parser.add_argument('--paired', action='store_true', help='verify the paired rehearsal with three cameras offset to see past the target')
    parser.add_argument('--cover', action='store_true', help='verify all four occlusion poses including a three-block opening')
    parser.add_argument('--makeup', action='store_true')
    parser.add_argument('--frames', type=Path, help='raw screenshots from the same run')
    parser.add_argument('--negatives', action='store_true')
    args = parser.parse_args()
    log = args.log.read_text(encoding='utf-8')
    paired = args.paired or args.cover
    tag = log_check(log, args.makeup, paired, args.cover)
    print(tag, 'native UV 64/64 before, during and after reload, 12 measured camera poses, 1 rehearsal')
    if args.negatives:
        print(controls(log, args.makeup, paired, args.cover), 'negative controls rejected')
    if args.frames:
        if paired:
            compare_pair(args.frames, tag, args.makeup, args.cover)
        if args.cover:
            cover_frames(args.frames, tag)
        samples(args.frames, tag, args.makeup, paired)

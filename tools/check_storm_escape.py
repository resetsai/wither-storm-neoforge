#!/usr/bin/env python3
"""Verify the identities, times and score components of an escape replay."""
import argparse
from math import isclose
from pathlib import Path
import re
import uuid


def require(value, message):
    if not value:
        raise ValueError(message)


def events(text, kind):
    return [dict(re.findall(r'(\w+)=(-?\d+, -?\d+, -?\d+|\([^)]+\)|[^\s]+)', line))
            for line in text.splitlines() if 'Server thread/INFO]' in line and ']: ' + kind + ' ' in line]


def one(text, kind):
    records = events(text, kind)
    require(len(records) == 1, f'Expected one {kind}, got {len(records)}')
    return records[0]


def coord(value):
    return tuple(float(x) for x in value.strip('()').split(', '))


def identities(text):
    raw = re.findall(r'\[CHAT\] Pig has the following entity data: \[I; ([-\d ,]+)\]', text)
    return [str(uuid.UUID(hex=''.join(f'{int(n)&0xffffffff:08x}' for n in row.split(', ')))) for row in raw]


def contact(hit, feet):
    x, y, z = coord(hit['impact'])
    # The adult pig in this script is 0.9 by 0.9 and keeps its original body.
    require(abs(x-feet[0]) <= .45001 and -.00001 <= y-feet[1] <= .90001 and abs(z-feet[2]) <= .45001,
            'Impact is outside the reported subject')


def common(text, tickets, live=False):
    marks = re.findall(r'\[Dev: (Marked|Unmarked) (\d+) chunks in Overworld from (.+?) (?:for force loading|to be force loaded)\]', text)
    require([e[1:] for e in marks if e[0] == 'Marked'] == [e[1:] for e in marks if e[0] == 'Unmarked']
            and sum(int(e[1]) for e in marks if e[0] == 'Unmarked') == tickets, 'Temporary chunks left loaded')
    require('BUILD SUCCESSFUL' in text and '[showcase] ready' in text and 'BUILD FAILED' not in text,
            'Incomplete client run')
    require(not events(text, 'STORM_SUPPLY') and not events(text, 'STORM_MARK_HIT')
            and all(v['live'] == str(live).lower() for v in events(text, 'STORM_VOLLEY')), 'Unexpected damage or intake')
    # Every impulse in both replays slows lateral motion, lifts the pig and
    # accelerates it towards the eye. All three changes are server observations.
    for sample in events(text, 'STORM_DRAFT_ECHO'):
        vx, vy, vz = coord(sample['known'])
        nx, ny, nz = coord(sample['after'])
        require(0 < nx < vx and ny > vy and nz < vz and 0 < float(sample['normalized']) < 1
                and float(sample['gain']) == 1, 'Missing or reversed push')


def check(text):
    common(text, 165)
    marks = re.findall(r'\[minecraft/MinecraftServer\]: (?:\[Not Secure\] )?\[Dev\] (EXIT_[A-Z_]+)\s*$', text, re.M)
    require(marks == ['EXIT_BEGIN', 'EXIT_TRAVEL', 'EXIT_PRIORITY', 'EXIT_EXPIRED', 'EXIT_FINISH'],
            f'Unexpected checkpoints {marks}')
    grant = [int(e['t']) for e in events(text, 'STORM_STAGE') if e['op'] == 'draft']
    require(len(grant) == 1, 'Expected one force grant')
    crossed = one(text, 'STORM_ESCAPE')
    actor = str(uuid.UUID(crossed['id']))
    require(crossed['head'] == '1' and crossed['type'] == 'entity.minecraft.pig'
            and float(crossed['bonus']) == .24, 'Wrong subject or initial score')
    left = int(crossed['t'])
    trail = [e for e in events(text, 'STORM_DRAFT_ECHO') if e['id'] == actor]
    require(len(trail) == len(events(text, 'STORM_DRAFT_ECHO')) == 4
            and int(one(text, 'STORM_DRAFT_END')['applications']) == 4
            and [int(e['t']) for e in trail] == list(range(left-4, left))
            and coord(trail[-1]['mid'])[0] > coord(trail[-2]['mid'])[0]
            and all(72 <= int(e['t'])-grant[0] <= 118 for e in trail), 'No continuous push before exit')
    lock = one(text, 'STORM_PATROL_LOCK')
    stopped = one(text, 'STORM_PATROL_END')
    require(lock['h'] == crossed['head'] and lock['stage'] == stopped['stage']
            and int(lock['t']) < int(stopped['t']) and stopped['aborted'] == '0' and stopped['locks'] == '1',
            'Wrong patrol or unresolved lock')
    selected = events(text, 'STORM_HUNT')
    require(len(selected) == 2 and all(e['eligible'] == '2' and e['type'] == 'entity.minecraft.pig'
            and float(e['evidence']) == 0 for e in selected), 'Not a quiet two-subject ranking')
    early, late = selected
    delay = int(lock['t']) - left
    require(early['subject'] == actor and 0 < delay < 160
            and isclose(float(early['escape']), .24*(1-delay/160), abs_tol=1.e-8),
            'Wrong subject or early escape score')
    last = [int(e['t']) for e in events(text, 'STORM_STAGE') if e['op'] == 'hunt']
    require(len(last) == 1 and last[0]-left >= 160 and late['subject'] != actor
            and float(late['escape']) == 0, 'Escaper still preferred after expiry')
    ids = identities(text)
    require(ids == [actor, late['subject'], actor], 'Not the recorded living subjects')
    require(early['aim'] == '86, 190, 1341' and late['aim'] == '74, 190, 1334', 'Unexpected targets')
    rank = one(text, 'STORM_ESCAPE_RANK')
    require(int(rank['t']) == int(lock['t']) and float(rank['plain']) < float(rank['bestOther'])
            < float(rank['finalScore']) and isclose(float(rank['finalScore']), float(early['score']))
            and isclose(float(rank['plain']) + float(early['escape']), float(early['score'])),
            'Bonus did not actually reverse the raw ranking')
    volleys = events(text, 'STORM_VOLLEY')
    hits = events(text, 'STORM_SHOT_HIT')
    require(len(volleys) == 4 and len(hits) == 2 and len({v['id'] for v in hits}) == 2
            and all(v['id'] == lock['stage'] and v['h'] == lock['h'] for v in volleys)
            and all(hit['head'] == lock['h'] for hit in hits)
            and not events(text, 'STORM_SIGHT_LOST'), 'Missing or cancelled rehearsal')
    path = re.findall(r'\[CHAT\] Pig has the following entity data: \[([-\d,. d]+)\]', text)
    positions = [tuple(float(piece.removesuffix('d')) for piece in point.split(', ')) for point in path]
    require(len(positions) == 7 and positions[-2] == positions[-1]
            and all(0 < b[2]-a[2] < 12*1.5 for a, b in zip(positions[1:5], positions[2:6])),
            'No proof of motion followed by a stationary release')
    for i, pick in enumerate(selected):
        first, last_hit = volleys[2*i:2*i+2]
        require(int(first['age']) == 72 and hits[i]['result'] == 'rehearsal' and
                int(last_hit['age']) == 72+int(hits[i]['age']) and
                first['target'] == last_hit['target'] == hits[i]['target'] == pick['aim'],
                'Rehearsal did not connect to the selected target')
        contact(hits[i], positions[-1] if i == 0 else (74.5, 190, 1334.5))
    require(text.count('[CHAT] Pig has the following entity data: 10.0f') == 2, 'Health proof missing')
    print(f"ESCAPE_OK pulls={len(trail)} crossing=+{left-grant[0]} first=+{delay}"
          f" bonus={early['escape']} again=+{last[0]-left} live=0")


def controls(text):
    common(text, 85)
    marks = re.findall(r'\[minecraft/MinecraftServer\]: (?:\[Not Secure\] )?\[Dev\] (EXIT_[A-Z_]+)\s*$', text, re.M)
    require(marks == ['EXIT_UNLISTED', 'EXIT_WALL', 'EXIT_WALL_INTACT', 'EXIT_CHANGES',
                      'EXIT_POLICY_DONE'], 'Missing denied or blocked control')
    grants = [int(e['t']) for e in events(text, 'STORM_STAGE') if e['op'] == 'draft']
    ids = identities(text)
    crossing = one(text, 'STORM_ESCAPE')
    require(len(grants) == len(ids) == 3 and len(set(ids + [crossing['id']])) == 4, 'Wrong supplied actors')
    actors = [ids[0], ids[1], crossing['id']]
    require(int(crossing['t']) == grants[2]+88 and crossing['type'] == 'entity.minecraft.pig',
            'Credit outside the last grant')
    pulls = events(text, 'STORM_DRAFT_ECHO')
    require(len(pulls) == 11 and [int(e['applications']) for e in events(text, 'STORM_DRAFT_END')] == [4, 3, 4],
            'Wrong number of real force samples')
    for actor, start, steps in zip(actors, grants, [4, 3, 4]):
        trace = [e for e in pulls if e['id'] == actor]
        require([int(e['t'])-start for e in trace] == list(range(84, 84+steps))
                and coord(trace[-1]['mid'])[0] > coord(trace[0]['mid'])[0],
                'Missing outward movement in the control')
    require('基准 monsters' in text and '基准 all' in text and
            text.index('STORM_ESCAPE t=') < text.index('−minecraft:pig') < text.index('+minecraft:pig')
            < text.index('STORM_HUNT subject='), 'No withdrawal and renewal')
    lock = one(text, 'STORM_HUNT')
    again = [int(e['t']) for e in events(text, 'STORM_STAGE') if e['op'] == 'hunt']
    require(len(again) == 1 and 0 < again[0]-int(crossing['t']) < 160
            and lock['eligible'] == '2' and lock['subject'] == ids[2] and lock['aim'] == '62, 290, 1337'
            and float(lock['escape']) == 0, 'Renewed eligibility restored a previous grant')
    hit = one(text, 'STORM_SHOT_HIT')
    contact(hit, (62.5, 290, 1337.5))
    shots = events(text, 'STORM_VOLLEY')
    require(len(shots) == 2 and int(shots[0]['age']) == 72 and int(shots[1]['age']) == 72 + int(hit['age'])
            and shots[0]['target'] == shots[1]['target'] == hit['target'] == lock['aim']
            and hit['result'] == 'rehearsal'
            and '[CHAT] Pig has the following entity data: 10.0f' in text, 'Missing non-damaging control')
    print('ESCAPE_CONTROLS_OK unlisted=4 wall=3 changed=4 credits=1 reused=0')


def negatives(positive, control):
    mutations = [
        (check, positive, 'STORM_ESCAPE t=', 'NO_EXIT t='),
        (check, positive, 'bestOther=', 'bestOther=0 old='),
        (check, positive, 'STORM_DRAFT_ECHO t=', 'MISSING t='),
        (check, positive, 'live=false', 'live=true'),
        (check, positive, 'STORM_PATROL_END', 'INCOMPLETE'),
        (check, positive, ' h=1 target=', ' h=0 target='),
        (check, positive, 'gain=1.0', 'gain=0.0'),
        (controls, control, 'STORM_VOLLEY', 'NO_VOLLEY'),
        (check, positive, 'impact=(', 'impact=(1000, 300, 1000) old=('),
        (check, positive, 'result=rehearsal', 'result=missed'),
        (check, positive, 'Pig has the following entity data: 10.0f', 'health changed'),
        (check, positive, '[Dev: Unmarked', '[Dev: Unreleased'),
        (controls, control, '−minecraft:pig', 'missing-deny'),
        (controls, control, 'applications=3', 'applications=4'),
        (controls, control, 'EXIT_WALL_INTACT', 'MISSING_WALL'),
        (controls, control, 'evidence=0.0 escape=0.0', 'evidence=0.0 escape=0.1'),
    ]
    for fn, original, old, new in mutations:
        altered = original.replace(old, new)
        require(altered != original, f'No input to test {old}')
        try:
            fn(altered)
        except ValueError:
            continue
        raise ValueError(f'Accepted altered log {old}')
    print(f'ESCAPE_NEGATIVES_OK rejected={len(mutations)}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('log', type=Path)
    parser.add_argument('controls', type=Path)
    parser.add_argument('--negatives', action='store_true')
    args = parser.parse_args()
    a = args.log.read_text(encoding='utf-8')
    b = args.controls.read_text(encoding='utf-8')
    check(a)
    controls(b)
    if args.negatives:
        negatives(a, b)

#!/usr/bin/env python3
"""Replay checks for a local eye-driven patrol. Consumes English client command output."""
import argparse
from collections import Counter
from pathlib import Path
import re
from uuid import UUID

from check_storm_escape import coord, events, one, require


def identities(text, name):
    rows = re.findall(r'\[CHAT\] ' + name + r' has the following entity data: \[I; ([-\d ,]+)\]', text)
    return [str(UUID(hex=''.join(f'{int(n) & 0xffffffff:08x}' for n in data.split(', '))))
            for data in rows]


def positions(text, name):
    samples = re.findall(r'\[CHAT\] ' + name + r' has the following entity data: \[([-\d,. d]+)\]', text)
    return [tuple(float(i.removesuffix('d')) for i in entry.split(', ')) for entry in samples]


def times(part, command):
    return [int(v['t']) for v in events(part, 'STORM_STAGE') if v['op'] == command]


def sections(text):
    parts = re.split(r'^\[.*?Server thread/INFO\] \[minecraft/MinecraftServer\]: (?:\[Not Secure\] )?\[Dev\] PULL_([A-Z_]+)\s*$', text, flags=re.M)
    require(parts[1::2] == ['RADIUS', 'PASSIVE', 'TARGET', 'WALL', 'WALL_INTACT', 'POLICY', 'STOP',
                             'REACQUIRE', 'RELEASE', 'SCENE', 'END'], f'Bad checkpoints {parts[1::2]}')
    return dict(zip(parts[1::2], parts[2::2]))


def check(text, stationary=False):
    require('[showcase] ready' in text and 'BUILD SUCCESSFUL' in text
            and 'Stopping volume presentation' not in text and 'BUILD FAILED' not in text, 'Incomplete run')
    for kind in ('STORM_MARK_HIT', 'STORM_VOLLEY', 'STORM_SHOT_HIT', 'STORM_SUPPLY', 'STORM_ESCAPE'):
        require(not events(text, kind), 'Unexpected ' + kind)
    tickets = re.findall(r'\[Dev: (Marked|Unmarked) (\d+) chunks in Overworld from (.+?) (?:for force loading|to be force loaded)\]', text)
    require([t[0] for t in tickets] == ['Marked']*3 + ['Unmarked']*3
            and [t[1:] for t in tickets[:3]] == [t[1:] for t in tickets[3:]]
            and sum(int(t[1]) for t in tickets[:3]) == 165, 'Incorrect chunk tickets')
    pigs, husks = identities(text, 'Pig'), identities(text, 'Husk')
    require(len(pigs) == len(husks) == 2 and len(set(pigs+husks)) == 3 and husks[0] == husks[1],
            'Missing original actors')
    inner, outer = pigs
    husk = husks[0]
    require(text.count('[CHAT] Husk has the following entity data: 20.0f') == 2, 'Wrong health')
    by = sections(text)
    height = 190 if stationary else 290
    require('近场牵引请先将观察半径调至 8～24 格' in by['RADIUS'] and not times(by['RADIUS'], 'pull'),
            'Observation authorized over maximum radius')
    require('基准 monsters · 观察半径 12 格' in by['RADIUS'], 'Missing default monster mode')
    passive = one(by['PASSIVE'], 'STORM_PATROL_END')
    require(passive['locks'] == '0' and int(passive['scans']) >= 2 and not events(by['PASSIVE'], 'STORM_DRAFT_ECHO'),
            'Pigs alone were locked')
    stage = passive['stage']
    hunts = events(text, 'STORM_HUNT')
    pulls = events(text, 'STORM_PULL_LOCK')
    locks = events(text, 'STORM_PATROL_LOCK')
    require(len(hunts) == len(locks) == len(pulls) >= 6, 'Hunt and authorization count differ')
    for hunt, pull, lock in zip(hunts, pulls, locks):
        require(hunt['subject'] == pull['subject'] == husk and hunt['type'] == 'entity.minecraft.husk'
                and 0 < float(hunt['score']) < 1 and hunt['drift'] == 'false'
                and float(hunt['escape']) == float(hunt['evidence']) == 0
                and hunt['eligible'] == '1' and pull['h'] == lock['h'] == '1'
                and pull['stage'] == lock['stage'] == stage and pull['t'] == lock['t']
                and pull['aim'] == hunt['aim'] == f'62, {height}, 1300'
                and pull['center'] == f'70, {height}, 1300' and float(pull['radius']) == 12,
                'Wrong actor, aim, eye, or region')
    samples = events(text, 'STORM_DRAFT_ECHO')
    finishes = events(text, 'STORM_DRAFT_END')
    require(len(finishes) == len(pulls) and len(samples) == sum(int(d['applications']) for d in finishes),
            'Incomplete velocity audit')
    require(len(set((s['t'], s['id']) for s in samples)) == len(samples), 'Repeated velocity sample')
    for s in samples:
        x, y, z = coord(s['mid'])
        require(s['id'] in (husk, inner) and (x-70.5)**2 + (y-height-.5)**2 + (z-1300.5)**2 <= 144
                and 0 <= float(s['normalized']) < 1 and float(s['gain']) == 1
                and coord(s['after']) != coord(s['before']), 'Force outside observation grant')
    for i, (pull, finish) in enumerate(zip(pulls, finishes)):
        start = int(pull['t'])
        window = [s for s in samples if start <= int(s['t']) < (int(pulls[i+1]['t']) if i+1 < len(pulls) else 1 << 52)]
        require(len(window) == int(finish['applications']) and all(
                72 <= int(s['t'])-start <= min(float(finish['age']),118) for s in window), 'Outside pull timeline')

    near = by['TARGET']
    wall = by['WALL']+by['WALL_INTACT']
    first = one(near, 'STORM_PULL_LOCK')
    start = int(first['t'])
    require(times(near, 'pull') == [start-32], 'Lock before transition')
    pair = events(near, 'STORM_DRAFT_ECHO')
    require(Counter(s['id'] for s in pair) == {inner: 6, husk: 6}, 'Wrong targets or missing steps')
    for actor in (husk, inner):
        history = [s for s in pair if s['id'] == actor]
        require([int(s['t'])-start for s in history] == list(range(72, 78))
                and all(coord(s['after'])[2] < 0 for s in history), 'Incomplete pull toward the eye')
    sight = one(wall, 'STORM_SIGHT_LOST')
    end = one(wall, 'STORM_DRAFT_END')
    require(sight['reason'] == 'TERRAIN' and int(sight['t']) == start+77 and float(end['age']) == 77
            and int(end['applications']) == 12 and not events(wall, 'STORM_DRAFT_ECHO')
            and one(wall, 'STORM_PATROL_END')['aborted'] == '1', 'Wall did not stop the draft')
    hx, hy, hz = positions(near, 'Husk')[0]
    (px, py,pz), other = positions(near, 'Pig')
    require(other == (56.5, height,1300.5) and positions(text, 'Pig')[1::2] == [other, other]
            and positions(text, 'Pig')[-1] == other,
            'Outside pig moved')
    if stationary:
        require((hx, hy,hz) == (62.5, height-.5, 1300.5) and (px, py,pz) == (66.5, height,1300.5),
                'Stationary control moved')
    else:
        require(hy > height-.5 and py > height and 1295 < hz < 1299 and 1295 < pz < 1299,
                'Velocity changes without physical motion')
    policy = by['POLICY']
    require('−minecraft:husk' in policy and '+minecraft:husk' in policy
            and policy.index('−minecraft:husk') < policy.index('+minecraft:husk')
            and one(policy, 'STORM_PATROL_END')['reason'].startswith('配置已修改')
            and int(one(policy, 'STORM_DRAFT_END')['applications']) == 0
            and not events(policy, 'STORM_DRAFT_ECHO'), 'Restored a withdrawn permit')
    stopped = by['STOP']
    require(one(stopped, 'STORM_PATROL_END')['reason'] == '管理员停止'
            and times(stopped, 'unwatch') == [int(one(stopped, 'STORM_PULL_LOCK')['t'])+76]
            and int(one(stopped, 'STORM_DRAFT_END')['applications']) == 10, 'Failed to stop')
    repeat = by['REACQUIRE']
    expired = one(repeat, 'STORM_PATROL_END')
    require(times(repeat, 'pull') == [int(expired['t'])-400]
            and expired['reason'].startswith('授权、时限') and '头号 轮换' in repeat,
            'Patrol did not expire')
    lock_rows = events(repeat, 'STORM_PULL_LOCK')
    withdrawals = events(repeat, 'STORM_WITHDRAW')
    impulses = events(repeat, 'STORM_DRAFT_ECHO')
    expected = [(47, 129), (33, 105)] if stationary else [(13, 85)]
    require(len(lock_rows) == len(withdrawals) == int(expired['locks']) == len(expected)
            and int(expired['aborted']) == (0 if stationary else 1)
            and int(lock_rows[0]['t']) == times(repeat, 'pull')[0]+32, 'Reacquisition lock count')
    timeline = []
    for lock, withdraw, (frames, age) in zip(lock_rows, withdrawals, expected):
        t = int(lock['t'])
        require(withdraw['old'] == 'PULL' and withdraw['h'] == lock['h']
                and int(withdraw['t']) == t+age and float(withdraw['age']) == age,
                'Missing, delayed or early withdrawal')
        timeline.extend((s, actor) for s in range(t+72, t+72+frames) for actor in (inner, husk))
    require(Counter((int(s['t']), s['id']) for s in impulses) == Counter(timeline),
            'Impulse after loss of contact or missing impulse')
    if not stationary:
        drifted = positions(repeat, 'Husk')
        require(len(drifted) == 1 and drifted[0][1] > height + 12 and drifted[0][2] < 1289,
                'No actual drift after leaving the bounded pull')
    require(not events(by['WALL_INTACT'], 'STORM_PULL_LOCK')
            and not events(by['END'], 'STORM_PULL_LOCK'), 'Renewed permission after closure')
    scene = by['SCENE']
    done = one(scene, 'STORM_PATROL_END')
    require(times(scene, 'stop') == [int(done['t'])] and done['reason'].startswith('已停机')
            and one(scene, 'STORM_DRAFT_END')['applications'] == '0'
            and not events(by['END'], 'STORM_DRAFT_ECHO'), 'Scene retained a pull')
    release = by['RELEASE']
    if stationary:
        require('当前动作还在过渡' in release and not times(release, 'pull')
                and int(expired['locks']) == 2 and expired['aborted'] == '0',
                'Expected an actual second lock, then refusal during the transition')
    else:
        end = one(release, 'STORM_PATROL_END')
        require(end['reason'] == '已收回牵引授权' and end['locks'] == '1' and times(release, 'release') == [int(end['t'])]
                and one(release, 'STORM_DRAFT_END')['applications'] == '0', 'Full release retained a pull')
    return f'locks={len(pulls)} impulses={len(samples)} husk_z={hz:.4f} pig_z={pz:.4f} outside_z={other[2]:.4f}'


def negatives(text, stationary):
    cases = [(r'\btype=entity.minecraft.husk\b', 'type=entity.minecraft.pig'),
             (r'\beligible=1\b', 'eligible=2'),
             (r'\bscore=[\d.]+', 'score=-30.0'),
             (r'\bescape=0.0', 'escape=0.08'),
             (r'\bradius=12.0', 'radius=80.0'),
             (r'\bSTORM_DRAFT_ECHO t=\d+', 'STORM_DRAFT_ECHO t=7'),
             (r'\bmid=\([^)]+\)', 'mid=(56.5, 190.5, 1300.5)'),
             (r'\bgain=1.0', 'gain=0.0'),
             (r'Pig has the following entity data: \[56.5d', 'Pig has the following entity data: [63.5d'),
             (r'Husk has the following entity data: 20.0f', 'Husk has the following entity data: 8.0f'),
             ('reason=TERRAIN', 'reason=SELF'),
             ('配置已修改', '管理员停止'),
             ('reason=授权、时限', 'reason=管理员停止'),
             ('reason=已停机', 'reason=管理员停止'),
             ('Dev: Unmarked', 'Dev: Marked'),
             ('BUILD SUCCESSFUL', 'BUILD FAILED'),
             (r'\bold=PULL age=129.0' if stationary else r'\bold=PULL age=85.0', 'old=PULL age=44.0'),
             ('当前动作还在过渡' if stationary else 'reason=已收回牵引授权', 'reason=unknown')]
    for pattern, replacement in cases:
        changed, n = re.subn(pattern, replacement, text, count=1)
        require(n and text != changed, 'No such record: '+pattern)
        try:
            check(changed, stationary)
        except ValueError:
            continue
        raise ValueError('Bad data escaped detection: '+pattern)
    return len(cases)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('motion_log', type=Path)
    parser.add_argument('stationary_log', type=Path)
    parser.add_argument('--negatives', action='store_true')
    args = parser.parse_args()
    for stationary, path in enumerate((args.motion_log, args.stationary_log)):
        text = path.read_text(encoding='utf-8')
        print('STORM_PULL_CHECK', 'NoAI' if stationary else 'AI', check(text, stationary))
        if args.negatives:
            print('STORM_PULL_REJECTED', negatives(text, stationary))

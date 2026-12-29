#!/usr/bin/env python3
"""Audit the integrated client's combined patrol using authoritative tick records."""
import argparse
from pathlib import Path
import re
from math import isclose

from check_storm_escape import common, contact, coord, events, one, require
from check_storm_pull import identities, positions, times


def health(text, name='Husk'):
    return [float(v) for v in re.findall(r'\[CHAT\] ' + name + r' has the following entity data: ([\d.]+)f', text)]


def check(text, already_pulled=False):
    require('[showcase] ready' in text and 'BUILD SUCCESSFUL' in text
            and 'Stopping volume presentation' not in text and 'BUILD FAILED' not in text, 'Incomplete run')
    parts = re.split(r'^\[.*?Server thread/INFO\] \[minecraft/MinecraftServer\]: (?:\[Not Secure\] )?'
                     r'\[Dev\] ENGAGE_([A-Z_]+)\s*$', text, flags=re.M)
    require(parts[1::2] == ['RADIUS', 'MIX', 'THREAT', 'RELEASE', 'EDIT', 'END'], 'Checkpoints')
    by = dict(zip(parts[1::2], parts[2::2]))
    tickets = re.findall(r'\[Dev: (Marked|Unmarked) (\d+) chunks in Overworld from (.+?) '
                         r'(?:for force loading|to be force loaded)\]', text)
    require([t[0] for t in tickets] == ['Marked']*3 + ['Unmarked']*3
            and [t[1:] for t in tickets[:3]] == [t[1:] for t in tickets[3:]]
            and sum(int(t[1]) for t in tickets[:3]) == 165, 'Force loads')
    require('联合实测请先将观察半径调至 8～24 格' in by['RADIUS'] and not times(by['RADIUS'], 'engage')
            and '基准 monsters · 观察半径 20 格' in by['RADIUS'], 'Overbroad grant or wrong mode')
    require(len(times(text, 'engage')) == 4 and times(by['END'], 'stop'), 'Grant count or stop')
    require(all(not times(text, cmd) for cmd in ('mark', 'fire', 'watch', 'pull', 'draft', 'lift', 'strike'))
            and not events(text, 'STORM_SUPPLY') and 'result=removed=' not in text, 'Unexpected attack')
    quiet, low, angry, stopped = identities(text, 'Husk')
    require(len({quiet, low, angry, stopped}) == 4, 'Subject replacement')
    require(len(events(text, 'STORM_PATROL_LOCK')) == len(events(text, 'STORM_HUNT'))
            == len(events(text, 'STORM_ENGAGE')) == 5, 'Unexpected locks')
    require(len(events(text, 'STORM_PATROL_END')) == 4 and len(events(text, 'STORM_SHOT_HIT')) == (1 if already_pulled else 2),
            'Repeated hit or unfinished patrol')
    upper, lower = '86, 290, 1341', '86, 268, 1341'
    second = (low, 'pull', '86, 277, 1336') if already_pulled else (low, 'shot', lower)
    require(health(by['MIX']) == [20, 20, 20, 20 if already_pulled else 18.08]
            and health(by['THREAT']) == [20, 18.08] and health(by['THREAT'], 'Cow') == [10, 9]
            and health(by['RELEASE']) == [20, 20] and health(by['EDIT']) == [20], 'Unexpected health')
    for case, expected in (
            ('MIX', [(quiet, 'pull', upper), second]),
            ('THREAT', [(angry, 'shot', upper)]),
            ('RELEASE', [(stopped, 'shot', lower)]),
            ('EDIT', [(stopped, 'shot', lower)])):
        part = by[case]
        grants = times(part, 'engage')
        locks = events(part, 'STORM_PATROL_LOCK')
        end = one(part, 'STORM_PATROL_END')
        require(len(grants) == 1 and int(end['locks']) == len(locks) == len(expected)
                and int(locks[0]['t']) == grants[0]+32 and grants[0] < int(end['t']) <= grants[0]+400,
                case+' permission')
        observed = events(part, 'STORM_ENGAGE')
        selected = events(part, 'STORM_HUNT')
        for i, ((entity, action, aim), lock, job, hunt) in enumerate(
                zip(expected, locks, observed, selected, strict=True), 1):
            require(int(lock['n']) == i and lock['h'] == job['h'] == '1' and lock['t'] == job['t']
                    and lock['stage'] == end['stage'] and int(lock['t']) < int(end['t']), case+' wrong order')
            require(entity == hunt['subject'] == job['subject'] and aim == hunt['aim'] and job['action'] == action
                    and hunt['type'] == 'entity.minecraft.husk' and job['escaped'] == 'false'
                    and job['threat'] == str(case == 'THREAT').lower(), case+' intent or target')
            require(float(hunt['evidence']) == (0.132 if case == 'THREAT' else 0)
                    and float(hunt['escape']) == 0, case+' unearned priority')
        volleys = events(part, 'STORM_VOLLEY')
        if case == 'MIX':
            lost = events(part, 'STORM_WITHDRAW')
            require(len(lost) == (2 if already_pulled else 1)
                    and int(locks[1]['t'])-int(lost[0]['t']) == 44
                    and all(int(x['t']) == int(locks[i]['t']) + 88 + i*2 for i, x in enumerate(lost)), 'Bad recovery')
            require(selected[-1]['drift'] == str(already_pulled).lower(), 'Passive motion rewarded')
            if already_pulled:
                require(not volleys and not events(part, 'STORM_SHOT_HIT')
                        and end['reason'] == '管理员停止', 'Bystander pressure incorrectly fired')
                continue
        require(len(volleys) == 2 and all(v['live'] == 'true' and v['h'] == '1' and v['id'] == end['stage']
                and v['target'] == expected[-1][2] for v in volleys)
                and volleys[0]['result'] == '已放出单体试射' and int(volleys[0]['age']) == 72,
                case+' muzzle release')
        hits = events(part, 'STORM_SHOT_HIT')
        if case in ('MIX', 'THREAT'):
            require(len(hits) == 1 and hits[0]['result'] == 'marked'
                    and hits[0]['head'] == '1' and int(hits[0]['age']) == (11 if case == 'MIX' else 10)
                    and hits[0]['target'] == expected[-1][2] and int(hits[0]['age'])+72 == int(volleys[-1]['age'])
                    and int(locks[-1]['t'])+int(volleys[-1]['age']) == int(end['t'])
                    and end['reason'] == '本次单体试射授权已用尽', case+' wrong direct impact')
        else:
            require(not hits and float(one(part, 'STORM_WITHDRAW')['age']) == 75
                    and int(end['t'])-int(locks[0]['t']) == 75, case+' shot outlived grant')
            reason = '已收回牵引授权' if case == 'RELEASE' else '配置已修改，实测授权失效'
            require(end['reason'] == reason == volleys[-1]['result'] and int(volleys[-1]['age']) == 75,
                    case+' revocation reason')
    first, last, other = positions(by['MIX'], 'Husk')
    require(last[2] < first[2] < 1341.5 and last[1] > first[1] > other[1], 'First selection did not move')
    require(other[1] > 275 and other[2] < 1338 if already_pulled else other == (86.5, 267.5, 1341.5),
            'Second target position')
    pulls = events(text, 'STORM_PULL_LOCK')
    endings = events(text, 'STORM_DRAFT_END')
    samples = events(text, 'STORM_DRAFT_ECHO')
    require(len(pulls) == len(endings) == (2 if already_pulled else 1)
            and len(samples) == len({(s['id'], s['t']) for s in samples})
            and len(samples) == sum(int(e['applications']) for e in endings), 'Wrong impulse count')
    transitions = events(by['MIX'], 'STORM_PATROL_LOCK')
    for i, (pull, end) in enumerate(zip(pulls, endings)):
        require(pull['subject'] == (low if i else quiet) and pull['t'] == transitions[i]['t']
                and pull['center'] == '86, 279, 1341' and pull['aim'] == (second[2] if i else upper)
                and float(pull['radius']) == 20 and pull['h'] == '1', 'Incorrect force grant')
        impulses = [s for s in samples if 72 <= int(s['t'])-int(pull['t']) <= min(float(end['age']),118)]
        frames = 18 if i else 16
        require(end['head'] == '1' and int(end['frames']) == frames and float(end['age']) == 71 + frames
                and len(impulses) == int(end['applications']), 'Force timing')
        order = {low: list(range(72, 90))} if i else {quiet: list(range(72, 88))}
        if already_pulled and i == 0:
            order[low] = list(range(78, 88))
        require({s['id'] for s in impulses} == set(order), 'Unexpected acceleration')
        for subject, ticks in order.items():
            require([int(s['t']) - int(pull['t']) for s in impulses if s['id'] == subject] == ticks,
                    'Missing or mistimed impulse')
        for s in impulses:
            x, y, z = coord(s['mid'])
            require((x-86.5)**2 + (y-279.5)**2 + (z-1341.5)**2 <= 400
                    and 0 <= float(s['normalized']) < 1 and coord(s['before']) != coord(s['after']), 'Impulse')
    count = 1 if already_pulled else 2
    return f'ENGAGE 4 grants / {len(samples)} impulses / {count+2} launches / {count} marked / 2 revoked'


def sides(text, order=None):
    delays = []
    if order:
        require('WING_' not in text, 'Mixed checkpoints')
        text = text.replace('[Dev] ORDER_', '[Dev] WING_')
    require('[showcase] ready' in text and 'BUILD SUCCESSFUL' in text and 'BUILD FAILED' not in text
            and 'Stopping volume presentation' not in text and '原点 80, 530, 160' in text
            and '基准 monsters · 观察半径 20 格' in text, 'Side setup')
    parts = re.split(r'^\[.*?Server thread/INFO\] \[minecraft/MinecraftServer\]: (?:\[Not Secure\] )?'
                     r'\[Dev\] WING_([A-Z_]+)\s*$', text, flags=re.M)
    require(parts[1::2] == [f'{s}_{name}' for s in ('WEST', 'EAST') for name in ('PREP', 'LIFT', 'THREAT')]
            + ['DONE'], 'Side checkpoints')
    by = dict(zip(parts[1::2], parts[2::2]))
    require(len(times(text, 'engage')) == 4 and times(by['DONE'], 'stop')
            and len(set(identities(text, 'Husk'))) == 4 and len(set(identities(text, 'Cow'))) == 2
            and len(events(text, 'STORM_DRAFT_ECHO')) == 48 and len(events(text, 'STORM_SHOT_HIT')) == 2
            and not events(text, 'STORM_SUPPLY')
            and all(not times(text, cmd) for cmd in ('mark', 'fire', 'watch', 'pull', 'draft', 'lift', 'strike')),
            'Unexpected extra work')
    stages = {lock['stage'] for lock in events(text, 'STORM_PATROL_LOCK')}
    require(len(stages) == 1 and len(events(text, 'STORM_PATROL_LOCK')) == 4, 'Unexpected stage')
    for wing, h, aim in (('WEST', '0', '-292, 223, 1260'), ('EAST', '2', '438, 169, 1277')):
        prep, lift, threat = [by[wing+'_'+name] for name in ('PREP', 'LIFT', 'THREAT')]
        tickets = re.findall(r'\[Dev: (Marked|Unmarked) 170 chunks in Overworld from (.+?) '
                             r'(?:for force loading|to be force loaded)\]', prep+lift+threat)
        require(len(tickets) == 2 and tickets[0][0] == 'Marked' and tickets[1] == ('Unmarked', tickets[0][1]),
                wing+' test tickets')
        for part, shoot in ((lift, False), (threat, True)):
            subject, = identities(part, 'Husk')
            grant, = times(part, 'engage')
            head = '轮换' if order else h
            require(any('op=engage ' in line and f'观察中心 {aim} · 头号 {head} ·' in line
                        for line in part.splitlines()), wing+' grant')
            lock = one(part, 'STORM_PATROL_LOCK')
            end = one(part, 'STORM_PATROL_END')
            job = one(part, 'STORM_ENGAGE')
            hunt = one(part, 'STORM_HUNT')
            delay = int(lock['t'])-grant
            scans = int(lock['scans'])
            if order == 'before':
                require(scans == (3 if h == '0' else 2) and 16*(scans-1) <= delay-32 <= 22*(scans-1)
                        and 'autoMask' not in lock, wing+' baseline rotation')
            else:
                require(delay == 32 and scans == 1, wing+' first observation')
                if order == 'after':
                    require(int(lock['autoMask']) == 1 << int(h), wing+' reachable heads')
            expected_end = delay+83 if shoot else (172 if order else 128)
            require(lock['t'] == job['t'] and lock['stage'] == end['stage']
                    and int(end['t']) == grant+expected_end
                    and lock['h'] == job['h'] == h and lock['n'] == end['locks'] == '1', wing+' schedule')
            if order:
                delays.append(delay)
                if not shoot:
                    status, = times(part, 'watching')
                    stop = one(part, 'STORM_WITHDRAW')
                    require(status == grant+110 and int(stop['t']) == int(lock['t'])+96 and stop['h'] == h
                            and float(stop['age']) == 96 and end['aborted'] == '1', wing+' release')
                    x, y, z = (int(v)+.5 for v in aim.split(', '))
                    pos, = positions(part, 'Husk')
                    if order == 'before':
                        require(pos == (x, y-1, z), wing+' moved before force')
                    else:
                        require(pos[1] > y and pos[2] < z-1 and (pos[0]-x)*(1-int(h)) > 0,
                                wing+' pull delayed')
            require(subject == hunt['subject'] == job['subject'] and aim == hunt['aim']
                    and job['action'] == ('shot' if shoot else 'pull') and job['escaped'] == 'false'
                    and job['threat'] == str(shoot).lower() and isclose(float(hunt['evidence']), .22*(1-delay/80) if shoot else 0),
                    wing+' priority')
        pull = one(lift, 'STORM_PULL_LOCK')
        draft = one(lift, 'STORM_DRAFT_END')
        wind = events(lift, 'STORM_DRAFT_ECHO')
        require(pull['subject'] == identities(lift, 'Husk')[0] and pull['h'] == draft['head'] == h
                and pull['center'] == pull['aim'] == aim and float(pull['radius']) == 20
                and pull['t'] == one(lift, 'STORM_PATROL_LOCK')['t']
                and draft['frames'] == draft['applications'] == '24'
                and [int(s['t'])-int(pull['t']) for s in wind] == list(range(72, 96))
                and not events(lift, 'STORM_VOLLEY') and health(lift) == [20, 20], wing+' lift')
        x, y, z = (int(v)+0.5 for v in aim.split(', '))
        for s in wind:
            a, b, c = coord(s['mid'])
            require(s['id'] == pull['subject'] and coord(s['before']) != coord(s['after'])
                    and (a-x)**2 + (b-y)**2 + (c-z)**2 <= 400, wing+' force')
        a, b, c = coord(wind[-1]['mid'])
        require(b-y > 8 and z-c > 16 and (a-x)*(1-int(h)) > 3, wing+' direction')
        start, finish = events(threat, 'STORM_VOLLEY')
        hit = one(threat, 'STORM_SHOT_HIT')
        require(start['h'] == hit['head'] == finish['h'] == h and start['id'] == finish['id'] in stages
                and start['target'] == finish['target'] == hit['target'] == aim
                and start['live'] == finish['live'] == 'true' and start['result'] == '已放出单体试射'
                and [int(v['age']) for v in (start, hit, finish)] == [72, 11, 83]
                and hit['result'] == 'marked' and not events(threat, 'STORM_DRAFT_ECHO')
                and health(threat) == [20, 18.08] and health(threat, 'Cow') == [10, 9], wing+' discharge')
    return 'ENGAGE sides / 4 grants / 48 impulses / 2 direct hits' + (f' / {order} {delays}' if order else '')


def escaped(text):
    common(text, 165, live=True)
    require('基准 all · 观察半径 20 格' in text and not events(text, 'STORM_LEAD')
            and 'Stopping volume presentation' not in text and times(text, 'stop')
            and all(not times(text, op) for op in ('watch', 'hunt', 'mark', 'fire', 'lift', 'strike')),
            'Unexpected mode, aim or grant')
    subject, other, again, last = identities(text, 'Pig')
    lost = one(text, 'STORM_ESCAPE')
    require(lost['id'] == subject == again == last and subject != other and float(lost['bonus']) == .24
            and lost['head'] == '1' and lost['type'] == 'entity.minecraft.pig', 'Escape identity')
    left = int(lost['t'])
    trail = events(text, 'STORM_DRAFT_ECHO')
    require(times(text, 'draft') == [left-88] and [int(t['t']) for t in trail] == list(range(left-4, left))
            and all(t['id'] == subject for t in trail)
            and [int(d['applications']) for d in events(text, 'STORM_DRAFT_END')] == [4, 0],
            'Initial force or post-stop impulse')
    grants = times(text, 'engage')
    first, second = events(text, 'STORM_PATROL_LOCK')
    start, later = int(first['t']), int(second['t'])
    require(grants == [start-32, later-32] and start-left == 112 and later-left == 278
            and first['stage'] == second['stage'] and first['h'] == second['h'] == '1', 'Window or expiry')
    rank = one(text, 'STORM_ESCAPE_RANK')
    early, late = events(text, 'STORM_HUNT')
    require(int(rank['t']) == start and float(rank['plain']) < float(rank['bestOther']) < float(rank['finalScore'])
            and isclose(float(early['score']), float(rank['finalScore']))
            and isclose(float(early['escape']), .24*(1-(start-left)/160))
            and isclose(float(early['score']), float(rank['plain']) + float(early['escape']))
            and float(late['escape']) == 0, 'Escape did not reverse raw scores or expire')
    shot, pull = events(text, 'STORM_ENGAGE')
    for lock, job, selection, actor in ((first, shot, early, subject), (second, pull, late, other)):
        require(lock['t'] == job['t'] and job['subject'] == actor == selection['subject']
                and job['h'] == '1' and job['threat'] == 'false' and selection['eligible'] == '2'
                and float(selection['evidence']) == 0 and selection['drift'] == 'false'
                and job['escaped'] == str(actor == subject).lower()
                and job['action'] == ('shot' if actor == subject else 'pull'), 'Wrong action')
    release, end = events(text, 'STORM_VOLLEY')
    hit = one(text, 'STORM_SHOT_HIT')
    path = positions(text, 'Pig')
    require(len(path) == 7 and path[-1] == path[-2] and all(0 < b[2]-a[2] < 18 for a, b in zip(path[1:5], path[2:6])),
            'Unverified movement or unsteady subject')
    contact(hit, path[-1])
    require(release['target'] == end['target'] == early['aim'] == hit['target'] == '86, 190, 1341'
            and hit['result'] == 'marked' and [int(v['age']) for v in (release, hit, end)] == [72, 10, 82]
            and end['id'] == release['id'] == first['stage'] and release['h'] == end['h'] == hit['head'] == '1'
            and health(text, 'Pig') == [10, 10, 8, 10, 8, 10], 'Direct contact')
    a, b = events(text, 'STORM_PATROL_END')
    wind = one(text, 'STORM_PULL_LOCK')
    require(a['reason'] == '本次单体试射授权已用尽' and int(a['t']) == start+82
            and wind['subject'] == other and wind['aim'] == late['aim'] == '74, 190, 1334'
            and int(wind['t']) == later and b['reason'] == '管理员停止' and int(b['t']) == later+16,
            'Not stopped before second pull')
    return 'ENGAGE escape / 4 impulses / priority at +112 / hit / expired at +278 / stop before force'


def negatives(text, early):
    replacements = [
        ('联合实测请先', 'missing'), ('ENGAGE_THREAT', 'ENGAGE_OTHER'), ('BUILD SUCCESSFUL', 'failed'),
        ('op=engage ', 'op=mark '), ('Unmarked 104', 'Unmarked 103'), ('threat=true', 'threat=false'),
        ('escaped=false', 'escaped=true'), ('action=pull', 'action=shot'), ('n=2 h=1', 'n=1 h=1'),
        ('op=show ', 'op=fire '), ('86, 290, 1341', '86, 289, 1341'), ('live=true', 'live=false'),
        ('age=72 result=', 'age=71 result='), ('result=marked', 'result=blocked'),
        ('reason=已收回牵引授权', 'reason=none'), ('reason=配置已修改', 'reason=none'),
        ('20.0f', '18.0f'), ('18.08f', '20.0f'), ('9.0f', '8.0f'),
        ('STORM_DRAFT_ECHO ', 'missing '), ('STORM_PATROL_LOCK ', 'missing '),
        ('evidence=0.132', 'evidence=0.0'), ('frames=16', 'frames=15'), ('escape=0.0', 'escape=0.2'),
        ('head=1 age=10 ', 'head=0 age=10 '), ('STORM_WITHDRAW ', 'missing '), ('STORM_HUNT ', 'missing '), ('STORM_ENGAGE ', 'missing '),
    ]
    return reject(text, replacements, lambda changed: check(changed, early))


def reject(text, replacements, test):
    for a, b in replacements:
        changed = text.replace(a, b, 1)
        require(changed != text, 'Missing negative case '+a)
        try:
            test(changed)
        except ValueError:
            continue
        raise ValueError('False pass: '+a)
    return len(replacements)


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('late', type=Path, help='second target enters after the field has ended')
    cli.add_argument('early', type=Path, help='second target enters during the first field')
    cli.add_argument('--negatives', action='store_true')
    cli.add_argument('--sides', type=Path, help='west and east with their own targets')
    cli.add_argument('--escaped', type=Path, help='live shot after a real escape')
    cli.add_argument('--order', type=Path, nargs=2, metavar=('BEFORE', 'AFTER'), help='rotation on the same flanks')
    args = cli.parse_args()
    for path, early in ((args.late, False), (args.early, True)):
        log = path.read_text(encoding='utf-8')
        print(path.name, check(log, early))
        if args.negatives:
            print(negatives(log, early), 'negative controls rejected')
    if args.sides:
        log = args.sides.read_text(encoding='utf-8')
        print(args.sides.name, sides(log))
        if args.negatives:
            changes = [('head=0 age=11', 'head=2 age=11'), ('head=2 age=11', 'head=0 age=11'),
                       ('frames=24', 'frames=25'), ('threat=true', 'threat=false'),
                       ('WING_EAST_THREAT', 'WING_EAST_LIFT'), ('action=pull', 'action=shot'),
                       ('Unmarked 170', 'Unmarked 169'), ('438, 169, 1277', '448, 169, 1277'),
                       ('result=marked', 'result=blocked'), ('18.08f', '20.0f'), ('9.0f', '8.0f'),
                       ('STORM_DRAFT_ECHO ', 'missing ')]
            print(reject(log, changes, sides), 'side negative controls rejected')
    if args.order:
        for case, path in zip(('before', 'after'), args.order):
            log = path.read_text(encoding='utf-8')
            print(path.name, sides(log, case))
            if args.negatives:
                changes = [('头号 轮换', '头号 0'), ('frames=24', 'frames=23'),
                           ('old=PULL age=96', 'old=PULL age=95'), ('age=11', 'age=12'),
                           ('Marked 170 chunks', 'Marked 175 chunks'), ('ORDER_EAST_LIFT', 'ORDER_WEST_LIFT')]
                if case == 'after':
                    changes += [('autoMask=1', 'autoMask=3'), ('autoMask=4', 'autoMask=1'),
                                ('scans=1', 'scans=2')]
                else:
                    changes += [('scans=3', 'scans=2'), ('scans=2', 'scans=1')]
                print(reject(log, changes, lambda t: sides(t, case)), 'negative controls rejected')
    if args.escaped:
        log = args.escaped.read_text(encoding='utf-8')
        print(args.escaped.name, escaped(log))
        if args.negatives:
            changes = [('STORM_ESCAPE ', 'missing '), ('escaped=true', 'escaped=false'),
                       ('action=shot', 'action=pull'), ('evidence=0.0', 'evidence=0.1'),
                       ('live=true', 'live=false'), ('bonus=0.24', 'bonus=0.1'),
                       ('applications=0', 'applications=1'), ('result=marked', 'result=blocked'),
                       ('impact=(', 'impact=(0, 0, 0) old=('), ('8.0f', '7.0f'),
                       ('eligible=2', 'eligible=1'), ('bestOther=', 'bestOther=0 other='),
                       ('STORM_DRAFT_ECHO ', 'missing '), ('STORM_PULL_LOCK ', 'missing ')]
            print(reject(log, changes, escaped), 'escape negative controls rejected')

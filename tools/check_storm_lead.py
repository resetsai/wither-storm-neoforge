#!/usr/bin/env python3
"""Compare an uncorrected v1 shot and an engage shot against the same commanded transverse motion."""
import argparse
from pathlib import Path
import re

from check_storm_engage import health, reject
from check_storm_escape import events, one, require
from check_storm_pull import identities, positions, times


def check(log, corrected):
    require('[showcase] ready' in log and 'BUILD SUCCESSFUL' in log and 'BUILD FAILED' not in log
            and 'Stopping volume presentation' not in log and '基准 monsters · 观察半径 20 格' in log,
            'Incomplete lead test')
    parts = re.split(r'^\[.*?Server thread/INFO\] \[minecraft/MinecraftServer\]: (?:\[Not Secure\] )?'
                     r'\[Dev\] LEAD_([A-Z_]+)\s*$', log, flags=re.M)
    require(parts[1::2] == ['BEGIN', 'RUN', 'TURN', 'STOP', 'END'], 'Scenario order')
    sections = dict(zip(parts[1::2], parts[2::2]))
    tickets = re.findall(r'\[Dev: (Marked|Unmarked) (\d+) chunks in Overworld from (.+?) '
                         r'(?:for force loading|to be force loaded)\]', log)
    require([t[0] for t in tickets] == ['Marked']*3 + ['Unmarked']*3
            and [t[1:] for t in tickets[:3]] == [t[1:] for t in tickets[3:]]
            and sum(int(t[1]) for t in tickets[:3]) == 165, 'Unreleased test chunks')
    require(len(times(log, 'engage')) == 3 and times(sections['END'], 'stop')
            and all(not times(log, cmd) for cmd in ('mark', 'fire', 'watch', 'pull', 'draft', 'lift', 'strike'))
            and len(set(identities(log, 'Husk'))) == 3 and len(set(identities(log, 'Cow'))) == 3,
            'Repeated subject or unwanted grant')
    require(len(events(log, 'STORM_LEAD')) == (3 if corrected else 0)
            and len(events(log, 'STORM_SHOT_HIT')) == 1 and not events(log, 'STORM_DRAFT_ECHO')
            and not events(log, 'STORM_SUPPLY'), 'Extra impacts, effects or adjustments')
    samples = []
    for name in ('RUN', 'TURN', 'STOP'):
        part = sections[name]
        stopped = name == 'STOP'
        hit = name == ('RUN' if corrected else 'TURN')
        who, = identities(part, 'Husk')
        grant, = times(part, 'engage')
        job = one(part, 'STORM_ENGAGE')
        lock = one(part, 'STORM_PATROL_LOCK')
        hunt = one(part, 'STORM_HUNT')
        end = one(part, 'STORM_PATROL_END')
        require(who == job['subject'] == hunt['subject'] and job['h'] == lock['h'] == '1'
                and job['action'] == 'shot' and job['threat'] == 'true' and job['escaped'] == 'false'
                and float(hunt['evidence']) == .132 and hunt['aim'] == '75, 268, 1341'
                and lock['stage'] == end['stage'] and lock['n'] == end['locks'] == '1'
                and int(lock['t']) == int(job['t']) == grant+32, name+' initial lock')
        if corrected:
            lead = one(part, 'STORM_LEAD')
            require(lead['subject'] == who and lead['h'] == job['h'] and lead['original'] == hunt['aim']
                    and int(lead['t']) == grant+64 and lead['age'] == '32' and lead['aim'] == '89, 268, 1341',
                    name+' retargeted or mistimed')
        volleys = events(part, 'STORM_VOLLEY')
        require([int(v['age']) for v in volleys] == ([48] if stopped else [72, 83])
                and all(v['h'] == '1' and v['id'] == lock['stage'] and v['live'] == 'true'
                        and v['target'] == ('89, 268, 1341' if corrected else hunt['aim']) for v in volleys)
                and int(end['t']) == grant+32+int(volleys[-1]['age']), name+' unexpected shot clock or aim')
        if stopped:
            require(end['reason'] == volleys[0]['result'] == '已收回牵引授权'
                    and float(one(part, 'STORM_WITHDRAW')['age']) == 48, 'Wind-up survived stop')
        else:
            require(volleys[0]['result'] == '已放出单体试射' and end['reason'] == '本次单体试射授权已用尽'
                    and volleys[-1]['result'] == ('接触停止，未爆破' if hit else '已到达本轮飞行上限'),
                    name+' wrong outcome')
        if hit:
            impact = one(part, 'STORM_SHOT_HIT')
            require(impact['result'] == 'marked' and impact['target'] == volleys[0]['target']
                    and impact['age'] == '11' and impact['head'] == '1', name+' contact')
        require(health(part) == [20, 18.08 if hit else 20] and health(part, 'Cow') == [10, 9],
                name+' damage')
        path = positions(part, 'Husk')
        require(len(path) == (5 if stopped else 9) and all(p[1:] == (267.5, 1341.5) for p in path[:7]),
                name+' sample count or height')
        x = [p[0] for p in path]
        require(x[0] == 75.5 and 83.7 < x[3] < 83.8 and x[0] < x[1] < x[2] < x[3],
                name+' different first 48 ticks')
        if not stopped:
            direction = -1 if name == 'TURN' else 1
            require(all(direction*(b-a) > 0 for a, b in zip(x[3:], x[4:]))
                    and (x[6] < 77 if name == 'TURN' else x[6] > 89), name+' invalid path')
        # Compare only through the last pre-contact sample. Actual damage may impart velocity.
        samples.append(x[:4 if stopped else 7])
    require(samples[0][:4] == samples[1][:4] == samples[2], 'Mismatched paths at turn')
    return samples


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('before', type=Path)
    parser.add_argument('after', type=Path)
    parser.add_argument('--negatives', action='store_true')
    args = parser.parse_args()
    paths = []
    for path, corrected in ((args.before, False), (args.after, True)):
        log = path.read_text(encoding='utf-8')
        paths.append(check(log, corrected))
        print(path.name, 'lead' if corrected else 'fixed', '3 grants, 2 releases, 1 hit, 1 stop')
        if args.negatives:
            changes = [('BUILD SUCCESSFUL', 'fail'), ('LEAD_TURN', 'LEAD_RUN'), ('op=show ', 'op=fire '),
                       ('Unmarked 104', 'Unmarked 103'), ('n=1 h=1', 'n=2 h=1'),
                       ('evidence=0.132', 'evidence=0.0'), ('threat=true', 'threat=false'),
                       ('75.5d', '70.5d'), ('89.1873', '86.1873'), ('age=72 result=', 'age=71 result='),
                       ('result=marked', 'result=blocked'), ('age=11 center=', 'age=12 center='),
                       ('18.08f', '20.0f'), ('9.0f', '8.0f'), ('20.0f', '19.0f'),
                       ('已到达本轮飞行上限', '超时'), ('age=48 result=', 'age=54 result=')]
            if corrected:
                changes += [('age=32 original=', 'age=36 original='), ('aim=89,', 'aim=88,'),
                            ('target=89,', 'target=75,'), ('STORM_LEAD ', 'missing ')]
            print(reject(log, changes, lambda changed: check(changed, corrected)), 'negative controls rejected')
    require(paths[0] == paths[1], 'Motion before contact changed between versions')
    print('Same pre-impact coordinates; only transverse run hit with lead')

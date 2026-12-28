"""Run with python3 tools/check_flexible_room.py. Static full-volume geometry, no game runtime.

A hollow two-storey shell and a row of six full-block machine placeholders share one
map, including empty cells. No rigid pads. As in check_flex_grid.py, six tetrahedra
per cell follow the increasing local coordinate paths from (0,0,0) to (1,1,1).
"""
from collections import Counter, defaultdict
from itertools import permutations, product
from math import cos, dist, radians, sin, sqrt

SIZE = (10, 7, 7)
CELLS = list(product(*(range(n) for n in SIZE)))
HOLE, DEVICE = (4, 4, 0), (4, 4, 2)
EPS = 1e-9


def check(ok, *detail):
    if not ok:
        raise AssertionError(detail)


def material(cell):
    x, y, z = cell
    if any(v in (0, n-1) for v, n in zip(cell, SIZE)):
        return "wall"
    if y == 3 and (x, z) != (1, 4):
        return "floor"
    if y == 4 and z == 2 and 2 <= x <= 7:
        return "machine"
    return "air"


def sub(a, b):
    return tuple(x-y for x, y in zip(a, b))


def dot(a, b):
    return sum(x*y for x, y in zip(a, b))


def cross(a, b):
    x, y, z = a
    u, v, w = b
    return y*w-z*v, z*u-x*w, x*v-y*u


def mix(points, weights):
    return tuple(dot(c, weights) for c in zip(*points))


def vertex(p, angle):
    # All vertices, including those surrounded by air, obey exactly the same rule.
    x, y, z = p
    offset = z - SIZE[2]/2
    if angle == 0:
        return x, y, offset
    r = SIZE[0]/angle
    a = angle*x/SIZE[0]
    return (r-offset)*sin(a), y, r*(1-cos(a)) + offset*cos(a)


def tetrahedra(cell):
    for order in permutations(range(3)):
        verts = [cell]
        for axis in order:
            v = list(verts[-1])
            v[axis] += 1
            verts.append(tuple(v))
        yield order, verts


def project(point, nodes):
    # Piecewise affine interpolation, NOT a sample of the continuous arc inside a cell.
    base = tuple(int(v) for v in point)
    frac = sub(point, base)
    for order, verts in tetrahedra(base):
        a, b, c = (frac[i] for i in order)
        if a >= b >= c:
            return mix([nodes[v] for v in verts], (1-a, a-b, b-c, c))


def measure(nodes):
    faces = defaultdict(list)
    ranges = defaultdict(list)
    min_det, inverse_error = float("inf"), 0
    for cell in CELLS:
        for order, verts in tetrahedra(cell):
            xyz = [nodes[v] for v in verts]
            gradient = [None]*3
            for i, axis in enumerate(order):
                gradient[axis] = sub(xyz[i+1], xyz[i])
            (a, _, c), up, (b, _, d) = gradient
            check(up == (0, 1, 0), "unexpected vertical map")
            det = a*d-b*c
            min_det = min(min_det, det)
            check(abs(det) > EPS, "singular cell", cell, order)
            p, q = sqrt((a+d)**2+(b-c)**2), sqrt((a-d)**2+(b+c)**2)
            ranges[material(cell)].extend((abs(p-q)/2, (p+q)/2, 1.0))
            # For each known simplex, test an interior point against its inverse.
            point = mix(verts, (.1, .2, .3, .4))
            x, y, z = sub(project(point, nodes), xyz[0])
            local = ((x*d-z*b)/det, y, (z*a-x*c)/det)
            inverse_error = max(inverse_error, dist(local, sub(point, cell)))
            for i in range(4):
                face = tuple(verts[:i] + verts[i+1:])
                faces[face].append(cell)
    interfaces = 0
    for face, owners in faces.items():
        exterior = any(all(p[i] == edge for p in face)
                       for i, n in enumerate(SIZE) for edge in (0, n))
        check(len(owners) == (1 if exterior else 2), "unmatched face", face)
        if len(owners) == 2 and owners[0] != owners[1]:
            interfaces += 1
    expected = sum((n-1)*len(CELLS)//n for n in SIZE)
    check(interfaces == 2*expected, "missing shared triangles")
    check(inverse_error < EPS, "inverse error", inverse_error)
    return faces, ranges, min_det, inverse_error, interfaces


def first_hit(nodes, faces, origin, ray, open_wall, installed=True):
    """Intersect the world ray with exposed triangles, then invert via barycentric weights."""
    hits = []
    for face, owners in faces.items():
        solid = [cell for cell in owners if material(cell) != "air"
                 and (installed or material(cell) != "machine")
                 and not (open_wall and cell == HOLE)]
        if len(solid) != 1:
            continue
        a, b, c = (nodes[v] for v in face)
        e1, e2, s = sub(b, a), sub(c, a), sub(origin, a)
        p, q = cross(ray, e2), cross(s, e1)
        det = dot(e1, p)
        if abs(det) < EPS:
            continue
        u, v, t = dot(s, p)/det, dot(ray, q)/det, dot(e2, q)/det
        if t < 0 or min(1-u-v, u, v) < -EPS:
            continue
        hits.append((t, solid[0], mix(face, (1-u-v, u, v))))
    return min(hits, default=None)


def probe(degrees, accept):
    nodes = {p: vertex(p, radians(degrees)) for p in product(*(range(n+1) for n in SIZE))}
    faces, ranges, det, err, shared = measure(nodes)
    lo = min(map(min, ranges.values()))
    hi = max(map(max, ranges.values()))
    allowed = det > 0 and lo >= .8 and hi <= 1.2
    check(allowed == accept, degrees, lo, hi, det)
    if degrees == 45:
        check(det > 0 and (lo < .8 or hi > 1.2), "expected excessive strain without inversion")
    if degrees == 180:
        check(det < 0, "missing local inversion")
    print(f"{degrees:+3d} deg  minDet={det:.6f}  sharedTriangles={shared}  inverseError={err:.2e}  accepted={allowed}")
    print("  " + "  ".join(f"{key}=[{min(v):.5f},{max(v):.5f}]" for key, v in sorted(ranges.items())))
    if not allowed:
        return
    if degrees:
        for key, values in ranges.items():
            check(max(abs(s-1) for s in values) > .01, "rigid category", key)
        # Three equally spaced machine points were collinear at rest. Rigid transforms preserve that.
        a, b, c = [project((x, 4.5, 2.5), nodes) for x in (2.5, 4.5, 6.5)]
        sag = dist(b, mix((a, c), (.5, .5)))
        check(sag > .01, "machine remained straight")
        print(f"  machineMidpointOffset={sag:.6f}")

    # Fix one world-space ray for all three states of a particular pose.
    outer, inner = (4.37, 4.63, 0), (4.37, 4.63, 2)
    wall, device = project(outer, nodes), project(inner, nodes)
    ray = tuple(v/dist(device, wall) for v in sub(device, wall))
    origin = sub(wall, ray)
    air = project((4.37, 4.63, 1.5), nodes)
    # Hold the control pose fixed. With no device the ray exits through the far wall.
    empty = first_hit(nodes, faces, origin, ray, True, installed=False)
    check(empty and empty[1][2] == SIZE[2]-1 and empty[0] > dist(device, origin),
          "unexpected empty room hit", empty)
    print(f"  open, no machine: far wall {empty[1]}@{empty[0]:.5f}")
    path = []
    for opened in (False, True, False):
        front = first_hit(nodes, faces, origin, ray, opened)
        check(front is not None, "no visible surface")
        t, hit, point = front
        expected = inner if opened else outer
        check(hit == (DEVICE if opened else HOLE), "wrong owner", hit)
        check(dist(point, expected) < EPS, "wrong local face or point", point)
        check(abs(t-dist(origin, project(expected, nodes))) < EPS, "wrong depth")
        # A second ray starts inside the room's air cell and looks back out.
        back = first_hit(nodes, faces, air, tuple(-v for v in ray), opened)
        if opened:
            check(back is None, "phantom surface blocking exit", back)
        else:
            check(back and back[1] == HOLE and abs(back[2][2]-1) < EPS, "wrong inner wall", back)
        path.append(f"{hit}@{t:.5f}")
    print("  sealed/open/resealed  " + " -> ".join(path))
    print("  from inside air: inner wall -> clear -> inner wall")


if __name__ == "__main__":
    print("cells", dict(Counter(map(material, CELLS))), "tetrahedra", 6*len(CELLS))
    for angle in (0, 24, -24, 45, 180):
        probe(angle, abs(angle) <= 24)

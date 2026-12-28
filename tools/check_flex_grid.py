"""Offline geometry probe. A 5x5 bend with three rigid cells at each end. Python 3, no dependencies."""
from collections import Counter
from itertools import combinations, permutations, product
from math import cos, radians, sin, sqrt

WIDTH = 5
PAD = 3
LIMIT = 0.20  # Proposed strain budget for experiments, not a game constant.


def measure(length, degrees):
    """Piecewise affine map. Each coordinate has a single vertex shared by all incident cells."""
    theta = radians(degrees)
    vertices = {}
    for x, y, z in product(range(-PAD, length + PAD + 1), range(WIDTH + 1), range(WIDTH + 1)):
        offset = z - WIDTH / 2
        if not theta or x <= 0:
            pos = x, y, offset
        else:
            radius = length / theta
            u = min(x, length)
            a = theta * u / length
            # Rigid continuation past the last bending slice.
            pos = ((radius - offset)*sin(a) + (x-u)*cos(a), y,
                   radius*(1 - cos(a)) + offset*cos(a) + (x-u)*sin(a))
        vertices[x, y, z] = pos

    faces = Counter()
    lo, hi, min_det, rigid_error = 1, 1, 1, 0
    for cell in product(range(-PAD, length + PAD), range(WIDTH), range(WIDTH)):
        for axes in permutations(range(3)):
            # Six tetrahedra along a consistent body diagonal. Consecutive edges are unit basis vectors.
            v = [cell]
            gradient = [None] * 3
            for dim in axes:
                pt = list(v[-1])
                pt[dim] += 1
                v.append(tuple(pt))
                gradient[dim] = tuple(b-a for a, b in zip(vertices[v[-2]], vertices[v[-1]]))
            faces.update(combinations(v, 3))  # Vertex lists are already lexicographically sorted.
            (a, _, c), up, (b, _, d) = gradient
            assert up == (0, 1, 0)
            det = a*d - b*c
            # Exact singular values of the x,z submatrix. The third stretch, along y, is 1.
            p = sqrt((a+d)**2 + (b-c)**2)
            q = sqrt((a-d)**2 + (b+c)**2)
            small, large = abs(p-q)/2, (p+q)/2
            lo, hi, min_det = min(lo, small), max(hi, large), min(min_det, det)
            if cell[0] < 0 or cell[0] >= length:
                rigid_error = max(rigid_error, abs(1-small), abs(1-large))
    xmax = length + PAD
    for face, count in faces.items():
        exterior = any(all(p[i] == edge for p in face)
                       for i, edge in ((0, -PAD), (0, xmax), (1, 0), (1, WIDTH), (2, 0), (2, WIDTH)))
        assert count == (1 if exterior else 2), (face, count)
    assert rigid_error < 1e-10
    ok = min_det > 0 and lo >= 1-LIMIT and hi <= 1+LIMIT
    return lo, hi, min_det, rigid_error, ok


if __name__ == "__main__":
    print("degrees  length  minStretch  maxStretch   minDet  rigidError  within20pct")
    for degrees, length in [(0, 4), (18, 3), (18, 4), (18, 5), (-18, 5),
                            (30, 4), (30, 7), (90, 3), (90, 20), (90, 21), (90, 24)]:
        lo, hi, det, error, ok = measure(length, degrees)
        print(f"{degrees:7d} {length:7d}   {lo:9.5f}   {hi:9.5f} {det:8.5f}  {error:10.2e}  {ok}")
        if (degrees, length) in [(0, 4), (18, 5), (-18, 5), (90, 24)]:
            assert ok
        if (degrees, length) in [(18, 3), (30, 4), (90, 3)]:
            assert not ok

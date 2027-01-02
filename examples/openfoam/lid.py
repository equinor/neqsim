"""Wall-normal startup diagnostics for the single-block laminar cavity."""

import math
import re

from check_fields import field, lid_rows, step_count

AREA = 0.1 * 0.01  # width times depth [m²]
NX = 20


def cell_volumes(case):
    """Use actual blockMesh points in x-fastest order, with one cell in z."""
    points = (case / "constant/polyMesh/points").read_text()
    xyz = [
        tuple(map(float, line.split()))
        for line in re.findall(r"^\(([^()\n]+)\)$", points, re.MULTILINE)
    ]
    rows = lid_rows(case)
    if len(xyz) != 2 * (NX + 1) * (rows + 1):
        raise ValueError("Unexpected graded mesh size")
    y = [xyz[j * (NX + 1)][1] for j in range(rows + 1)]
    for i, point in enumerate(xyz):
        layer, j = divmod(i // (NX + 1), rows + 1)
        expected = (0.1 * (i % (NX + 1)) / NX, y[j], 0.01 * layer)
        if not all(math.isclose(a, b) for a, b in zip(point, expected, strict=True)):
            raise ValueError("Unexpected cavity coordinates or ordering")
    dy = [y[j + 1] - y[j] for j in range(rows)]
    if (
        y[0] != 0
        or y[-1] != 0.1
        or min(dy) <= 0
        or not math.isclose(dy[-1] / dy[0], 0.01, rel_tol=1e-6)
    ):
        raise ValueError("Invalid lid grading")
    return [height * AREA / NX for height in dy for _ in range(NX)]


def startup(area, duration, coefficient, diffusivity, jump):
    """Integrate a constant-property half-space step over area and time.

    Differentiating jump * erfc(y / (2 sqrt(diffusivity t))) at the wall
    gives an inward flux coefficient * jump / sqrt(pi diffusivity t).
    For shear, multiply the impulse by the imposed speed to get work.
    """
    return 2 * area * coefficient * jump * math.sqrt(duration / (math.pi * diffusivity))


def wall_inputs(case, table):
    """Reconstruct positive-inward molecular heat and tangential work in joules."""
    log = (case / "log.foamRun").read_text()
    steps = step_count(case)
    if "Selecting turbulence model type laminar" not in log or "Fourier" not in log:
        raise ValueError("Expected laminar momentum and Fourier heat transport")
    iterations = re.findall(r"^PIMPLE: Iteration (\d+)$", log, re.MULTILINE)
    outer = 6 if case.name.startswith(("lid-outer-", "lid-tight-")) else 3
    if list(map(int, iterations)) != list(range(1, outer + 1)) * steps:
        raise ValueError("Unexpected lid correction history")
    material = case / "constant/physicalProperties"
    kappa, mu = table(material, "kappa"), table(material, "mu")
    rho = table(material, "rho")(100000, 300)
    cp = table(material, "Cp")(100000, 300)
    k, viscosity = kappa(100000, 300), mu(100000, 300)
    duration = 0.001
    heat_ref = startup(AREA, duration, k, k / (rho * cp), 5)
    lid_speed = 1.0  # m/s
    work_ref = (
        startup(AREA, duration, viscosity, viscosity / rho, lid_speed) * lid_speed
    )
    volumes = cell_volumes(case)
    distance = 0.5 * volumes[-1] * NX / AREA
    count = len(volumes)
    heat = work = 0.0
    for i in range(1, steps + 1):
        folder = case / f"{duration * i / steps:g}"
        p = field(folder, "p", count, verbose=False)
        t = field(folder, "T", count, verbose=False)
        u = field(folder, "U", count, 3, verbose=False)
        if not (50000 < min(p) <= max(p) < 500000 and 280 < min(t) <= max(t) < 325):
            raise ValueError(f"Outside material grid at {folder}")
        tw = field(folder, "T", NX, 1, "movingWall", False)
        uw = field(folder, "U", NX, 3, "movingWall", False)
        if tw != [305] * NX or uw != [1, 0, 0] * NX:
            raise ValueError("Unexpected lid driving conditions")
        # Zero normal pressure gradient. Use the last row of cells adjacent
        # to the wall and the backward Euler end-step state on each face.
        weight = AREA / NX * duration / steps / distance
        for face in range(NX):
            j = count - NX + face
            speed = uw[3 * face]
            heat += weight * kappa(p[j], tw[face]) * (tw[face] - t[j])
            work += weight * mu(p[j], tw[face]) * (speed - u[3 * j]) * speed
    print(f"{case.name} lid cell height [m] = {2 * distance:.9g}")
    for name, value, reference in (("heat", heat, heat_ref), ("work", work, work_ref)):
        print(
            f"{name} [J] = {value:.9g}, half-space [J] = {reference:.9g}, ratio = {value / reference:.7g}"
        )
        if not value > 0:
            raise ValueError(f"Expected positive {name}")
    return heat, work

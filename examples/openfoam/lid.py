"""Wall-normal startup diagnostics for the single-block laminar cavity."""

import math
import re

from check_fields import field, lid_columns, lid_rows, step_count

AREA = 0.1 * 0.01  # width times depth [m²]


def cell_volumes(case):
    """Use actual blockMesh points in x-fastest order, with one cell in z."""
    points = (case / "constant/polyMesh/points").read_text()
    xyz = [
        tuple(map(float, line.split()))
        for line in re.findall(r"^\(([^()\n]+)\)$", points, re.MULTILINE)
    ]
    nx, rows = lid_columns(case), lid_rows(case)
    if len(xyz) != 2 * (nx + 1) * (rows + 1):
        raise ValueError("Unexpected graded mesh size")
    y = [xyz[j * (nx + 1)][1] for j in range(rows + 1)]
    for i, point in enumerate(xyz):
        layer, j = divmod(i // (nx + 1), rows + 1)
        expected = (0.1 * (i % (nx + 1)) / nx, y[j], 0.01 * layer)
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
    return [height * AREA / nx for height in dy for _ in range(nx)]


def startup(area, duration, coefficient, diffusivity, jump):
    """Integrate a constant-property half-space step over area and time.

    Differentiating jump * erfc(y / (2 sqrt(diffusivity t))) at the wall
    gives an inward flux coefficient * jump / sqrt(pi diffusivity t).
    For shear, multiply the impulse by the imposed speed to get work.
    """
    return 2 * area * coefficient * jump * math.sqrt(duration / (math.pi * diffusivity))


def profile_error(values, heights, nx, diffusion_length):
    """Maximum deviation of a normalized centreline profile from a wall step.

    Traverse cell centres from the lid downwards. Average the two columns
    straddling the midplane, away from the discontinuity at each corner.
    The local half-space reference uses sqrt(diffusivity * time) in metres.
    """
    depth = worst = 0.0
    for row in reversed(range(len(heights))):
        right = row * nx + nx // 2
        measured = (values[right - 1] + values[right]) / 2
        reference = math.erfc((depth + heights[row] / 2) / (2 * diffusion_length))
        worst = max(worst, abs(measured - reference))
        depth += heights[row]
    return worst


def native_inputs(folder, nx, rows, speed):
    """Return inward heat and shear power [W] on the closed cavity.

    Foundation 13 wallHeatFlux and wallShearStress store -q and -devTau
    on the boundary. Only the lid moves, along +x. The bottom and sides
    form one insulated patch with unequal face areas, so check each face.
    """
    heat = field(folder, "wallHeatFlux", nx, 1, "movingWall", False)
    stress = field(folder, "wallShearStress", nx, 3, "movingWall", False)
    fixed = field(folder, "wallHeatFlux", nx + 2 * rows, 1, "fixedWalls", False)
    # Allow roundoff well below the resolution of the wall work estimate.
    # 1e-6 W/m² over 0.003 m² for 1 ms contributes at most 3e-12 J.
    if max(map(abs, fixed)) > 1e-6:
        raise ValueError(f"Unexpected fixed wall heat flux at {folder}")
    area = AREA / nx
    return area * math.fsum(heat), area * speed * math.fsum(stress[::3])


def coupling_residuals(log, steps, outer):
    """Measure the defect entering the last outer pass and its linear solves.

    This fixture solves h once and p twice per pass. The first pressure
    residual precedes both pressure corrections. The last follows both.
    Return maxima over steps, not only residuals at the end of the run.
    """
    times = re.split(r"^Time = .*?$", log, flags=re.MULTILINE)[1:]
    if len(times) != steps:
        raise ValueError("Unexpected number of lid timesteps")
    peaks = [0.0] * 4
    for time in times:
        passes = re.split(r"^PIMPLE: Iteration (\d+)$", time, flags=re.MULTILINE)
        if list(map(int, passes[1::2])) != list(range(1, outer + 1)):
            raise ValueError("Unexpected lid correction history within timestep")
        solves = re.findall(
            r"Solving for (h|p), Initial residual = ([^,]+), Final residual = ([^,]+),",
            passes[-1],
        )
        if [row[0] for row in solves] != ["h", "p", "p"]:
            raise ValueError("Expected one h and two p solves on final lid pass")
        if any(
            not math.isfinite(float(x)) or float(x) < 0
            for row in solves
            for x in row[1:]
        ):
            raise ValueError("Invalid lid solver residual")
        h, first, last = solves
        values = (h[1], h[2], first[1], last[2])
        peaks = list(map(max, peaks, map(float, values)))
    return peaks


def wall_inputs(case, table):
    """Reconstruct positive-inward molecular heat and tangential work in joules."""
    log = (case / "log.foamRun").read_text()
    steps = step_count(case)
    if "Selecting turbulence model type laminar" not in log or "Fourier" not in log:
        raise ValueError("Expected laminar momentum and Fourier heat transport")
    iterations = re.findall(r"^PIMPLE: Iteration (\d+)$", log, re.MULTILINE)
    outer = 6 if case.name.startswith(("lid-outer-", "lid-tight-")) else 3
    sweep = re.match(r"lid-tight-(9|12|15)-", case.name)
    if sweep:
        outer = int(sweep[1])
    if list(map(int, iterations)) != list(range(1, outer + 1)) * steps:
        raise ValueError("Unexpected lid correction history")
    if case.name.startswith("lid-tight-"):
        h_in, h_out, p_in, p_out = coupling_residuals(log, steps, outer)
        print(
            f"Outer passes={outer}, peak last-pass residuals: "
            f"h in={h_in:.8g} out={h_out:.8g}, p in={p_in:.8g} out={p_out:.8g}"
        )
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
    nx = lid_columns(case)
    volumes = cell_volumes(case)
    distance = 0.5 * volumes[-1] * nx / AREA
    count = len(volumes)
    heat = work = 0.0
    # Pre-instrumentation archives have no system/functions dictionary.
    native = (case / "system/functions").is_file()
    model_heat = model_work = 0.0
    for i in range(1, steps + 1):
        folder = case / f"{duration * i / steps:g}"
        p = field(folder, "p", count, verbose=False)
        t = field(folder, "T", count, verbose=False)
        u = field(folder, "U", count, 3, verbose=False)
        if not (50000 < min(p) <= max(p) < 500000 and 280 < min(t) <= max(t) < 325):
            raise ValueError(f"Outside material grid at {folder}")
        tw = field(folder, "T", nx, 1, "movingWall", False)
        uw = field(folder, "U", nx, 3, "movingWall", False)
        if tw != [305] * nx or uw != [1, 0, 0] * nx:
            raise ValueError("Unexpected lid driving conditions")
        if native:
            q, power = native_inputs(folder, nx, lid_rows(case), lid_speed)
            model_heat += q * duration / steps
            model_work += power * duration / steps
        # Zero normal pressure gradient. Use the last row of cells adjacent
        # to the wall and the backward Euler end-step state on each face.
        weight = AREA / nx * duration / steps / distance
        for face in range(nx):
            j = count - nx + face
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
    # Use the final saved fields, normalized by the imposed wall jumps.
    heights = [v * nx / AREA for v in volumes[::nx]]
    temperature = [(value - 300) / 5 for value in t]
    velocity = [value / lid_speed for value in u[::3]]
    for name, values, diffusivity in (
        ("T", temperature, k / (rho * cp)),
        ("Ux", velocity, viscosity / rho),
    ):
        error = profile_error(values, heights, nx, math.sqrt(diffusivity * duration))
        print(f"{name} centreline max deviation / wall jump = {error:.8g}")
    if native:
        for name, measured, estimate in (
            ("heat", model_heat, heat),
            ("work", model_work, work),
        ):
            print(
                f"Native {name} [J] = {measured:.10g}, ratio to estimate = {measured / estimate:.9g}"
            )
            if not math.isfinite(measured) or measured <= 0:
                raise ValueError(f"Unexpected integrated native {name}")
        return heat, work, model_heat, model_work
    return heat, work, None, None

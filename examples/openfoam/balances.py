"""Control-volume diagnostics for the fixed Foundation 13 example meshes."""

import math
import re
import sys
from pathlib import Path

from check_fields import check, column_mesh, field, step_count
from lid import cell_volumes, wall_inputs


def table(path, key):
    """Independently interpolate the example's 46 x 46 p-major SI grid."""
    block = path.read_text().split(f"\n        {key}\n")[1].split(";", 3)
    if "low (50000.0 280.0)" not in block[0] or "high (500000.0 325.0)" not in block[1]:
        raise ValueError("Unexpected grid")
    data = list(map(float, re.findall(r"[^()\s]+", block[2].split("values 46 46")[1])))
    if len(data) != 46**2 or not all(map(math.isfinite, data)):
        raise ValueError(f"Invalid {key} matrix")

    def interpolate(p, t):
        x, y = (p - 50000) / 10000, t - 280
        if not (0 <= x < 45 and 0 <= y < 45):
            raise ValueError("Outside material table")
        i, j = int(x), int(y)
        a, b = x - i, y - j
        k = i * 46 + j
        return (1 - a) * ((1 - b) * data[k] + b * data[k + 1]) + a * (
            (1 - b) * data[k + 46] + b * data[k + 47]
        )

    return interpolate


def inventory(folder, phase, count, density, enthalpy):
    """Integrate mass and sensible internal plus kinetic energy, u = hs - p/rho."""
    p = field(folder, "p", count, verbose=False)
    t = field(folder, "T" + phase, count, verbose=False)
    u = field(folder, "U" + phase, count, 3, verbose=False)
    alpha = (
        field(folder, "alpha" + phase, count, verbose=False) if phase else [1.0] * count
    )
    # blockMeshDict dimensions in metres, one layer through the depth.
    if folder.parent.name.startswith("lid"):
        volumes = cell_volumes(folder.parent)
    else:
        volumes = [(0.015 if phase else 0.0001) / count] * count
    rho = list(map(density, p, t))
    if not phase and folder.name != "0":
        actual = field(folder, "rho", count, verbose=False)
        mismatch = max(abs(a / b - 1) for a, b in zip(actual, rho, strict=True))
        print(f"Maximum relative solver density mismatch {mismatch:.6g}")
        if mismatch > 1e-5:
            raise ValueError("Solver and independent density lookup disagree")
    mass = [v * a * r for v, a, r in zip(volumes, alpha, rho, strict=True)]
    energy = math.fsum(
        m
        * (
            enthalpy(p[i], t[i])
            - p[i] / rho[i]
            + 0.5 * sum(v * v for v in u[3 * i : 3 * i + 3])
        )
        for i, m in enumerate(mass)
    )
    potential = 0.0
    if phase:
        # constant/g points down. In blockMesh order x varies fastest.
        # The inlet is the zero of height and the outlet is at 1 m.
        nx, ny = column_mesh(folder.parent)
        potential = 9.81 * math.fsum(
            m * ((i // nx + 0.5) / ny) for i, m in enumerate(mass)
        )
    return math.fsum(mass), energy, potential


def inlet_error(phase, rates, pressure, temperature, velocity, density):
    """Check the signed mass rate of each inlet face against the tutorial inputs."""
    if phase != ".air":
        # The liquids have finite inlet fractions but zero normal speed.
        if any(rates) or any(velocity[1::3]):
            raise ValueError(f"Flow through stationary {phase} inlet")
        return 0.0, 0.0

    # Outward normal is -y. Prescribed alpha=0.5 and Uy=0.1 m/s over
    # 0.15 x 0.1 m². Use the prescribed values, independent of alphaRhoPhi.
    volume_rate = -0.5 * 0.1 * 0.15 * 0.1 / len(rates)
    # Low-pressure check: rho = p M / (R T). M in kg/mol from the 79:21
    # nitrogen/oxygen fixture. R = N_A k_B (BIPM SI Brochure, section 2.2).
    molar_mass = 0.028850455
    gas_constant = 6.02214076e23 * 1.380649e-23
    lookup = ideal = 0.0
    for i, rate in enumerate(rates):
        if velocity[3 * i + 1] != 0.1 or temperature[i] != 300:
            raise ValueError("Unexpected air inlet state")
        p = pressure[i]
        expected = volume_rate * density(p, 300)
        dilute = volume_rate * p * molar_mass / (gas_constant * 300)
        lookup = max(lookup, abs(rate / expected - 1))
        ideal = max(ideal, abs(rate / dilute - 1))
    # Regression limits for this near-atmospheric fixture only. The saved
    # flux can precede the final pressure correction, and SRK is nonideal.
    if lookup > 0.001 or ideal > 0.005:
        raise ValueError(f"Air inlet mismatch: table={lookup}, ideal={ideal}")
    return lookup, ideal


def flux(folder, phase, enthalpy, density):
    """Sum signed mass and advective energy rates through the end patches."""
    faces, _ = column_mesh(folder.parent)
    mass = energy = potential = 0.0
    for patch in ("inlet", "outlet"):
        rates = field(folder, "alphaRhoPhi" + phase, faces, 1, patch, False)
        p = field(folder, "p", faces, 1, patch, False)
        t = field(folder, "T" + phase, faces, 1, patch, False)
        u = field(folder, "U" + phase, faces, 3, patch, False)
        mass += math.fsum(rates)
        if patch == "inlet":
            lookup, ideal = inlet_error(phase, rates, p, t, u, density)
        if patch == "outlet":
            potential = 9.81 * math.fsum(rates)
        energy += math.fsum(
            rate
            * (enthalpy(p[i], t[i]) + 0.5 * sum(v * v for v in u[3 * i : 3 * i + 3]))
            for i, rate in enumerate(rates)
        )
    return mass, energy, potential, lookup, ideal


def shifted_step(before, after, rates, dt, h0):
    """Apply the same phase datum to storage and outward flux in one Euler step."""
    m0, e0, g0 = before
    m1, e1, g1 = after
    mass, energy, potential = rates[:3]
    return (e1 - e0) + (g1 - g0) + dt * (energy + potential) - h0 * (
        m1 - m0 + dt * mass
    )


def audit(case):
    """Use every Euler step for open boundaries. Never extrapolate one final rate."""
    phases, count = check(case)
    energy_change = gravity = datum = startup = 0.0
    steps = step_count(case)
    dt = 0.001 / steps
    for phase in phases:
        path = case / "constant" / ("physicalProperties" + phase)
        rho, hs = table(path, "rho"), table(path, "hs")
        m0, e0, g0 = inventory(case / "0", phase, count, rho, hs)
        m1, e1, g1 = inventory(case / "0.001", phase, count, rho, hs)
        dm, de = m1 - m0, e1 - e0
        print(
            f"{case.name}{phase} initial kg={m0:.12g} delta kg={dm:.9g} delta J={de:.9g}"
        )
        if phase:
            times = [case / f"{i * dt:g}" for i in range(1, steps + 1)]
            rates = [flux(folder, phase, hs, rho) for folder in times]
            if phase == ".air":
                print(
                    f"Peak inlet relative errors: table={max(r[3] for r in rates):.8g} "
                    f"ideal={max(r[4] for r in rates):.8g}"
                )
            first_state = inventory(times[0], phase, count, rho, hs)
            first = first_state[0] - m0 + dt * rates[0][0]
            print(f"First step mass residual / initial mass = {first / m0:.8g}")
            dm += dt * math.fsum(r[0] for r in rates)
            de += dt * math.fsum(r[1] for r in rates)
            gravity += g1 - g0 + dt * math.fsum(r[2] for r in rates)
            # Subtracting a constant h0 from stored and transported energy
            # changes the residual by -h0 times the signed mass error.
            initial_t = field(case / "0", "T" + phase, count, verbose=False)
            h0 = hs(100000, initial_t[0])
            datum += h0 * dm
            startup += shifted_step((m0, e0, g0), first_state, rates[0], dt, h0)
        print(f"Signed mass residual / initial mass = {dm / m0:.8g}")
        if not phase and abs(dm / m0) > 1e-6:
            raise ValueError("Closed cavity mass drift exceeds 1 ppm")
        energy_change += de
    print(f"Energy change plus net advective export [J] = {energy_change:.9g}")

    if case.name.startswith("lid"):
        heat, work, model_heat, model_work = wall_inputs(case, table)
        if model_heat is not None:
            # Foundation 13 fluid/thermophysicalPredictor.C includes divq
            # but no explicit viscous stress power in the energy predictor.
            residual = energy_change - model_heat
            print(f"Storage minus native heat [J] = {residual:.10g}")
            print(
                f"Storage minus native heat and work [J] = {residual - model_work:.10g}"
            )
        print(f"Storage minus heating [J] = {energy_change - heat:.9g}")
        print(
            f"Storage minus heating and lid work [J] = {energy_change - heat - work:.9g}"
        )
    if phases[0]:
        # Subtract only after summing phases. Interphase heat and work
        # need not cancel in any one phase taken separately.
        later = energy_change + gravity - datum - startup
        print(f"Shifted first step [J] = {startup:.10g}")
        print(f"Shifted remaining steps [J] = {later:.10g}")
        print(f"Potential energy change plus export [J] = {gravity:.9g}")
        print(f"Mass residual times initial enthalpy [J] = {datum:.9g}")
        print(
            f"Re-referenced balance including gravity [J] = {energy_change + gravity - datum:.9g}"
        )


if __name__ == "__main__":
    audit(Path(sys.argv[1]))

package neqsim.thermodynamicoperations.flashops;

import neqsim.thermo.system.SystemInterface;

/**
 * Flash of a pure component at given volume and internal energy, for every equation of state except EOS-CG.
 *
 * <p>
 * A pure fluid is either in one phase, where pressure and temperature are independent, or boiling, where the pressure
 * follows from the temperature. The two cases need different unknowns:
 * </p>
 * <ul>
 * <li>One phase: Newton iteration on pressure and temperature ({@link PureComponentSinglePhaseVUFlash}).</li>
 * <li>Boiling: iteration on pressure along the saturation line. The energy gives the vapour fraction at each pressure,
 * and the volume decides the pressure ({@link EOSCGSaturationVUFlash}).</li>
 * </ul>
 *
 * <p>
 * The saturated gas and liquid at the present pressure show which case is most likely, and that case is tried first.
 * This only affects the speed. A state is accepted only when it has the wanted volume and energy and is the stable one.
 * If no such state is found, the flash throws an exception and never returns the last trial as an answer.
 * </p>
 *
 * @author even solbraa
 * @version $Id: $Id
 */
public class VUflashSingleComp extends Flash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Largest relative error in volume and energy of the returned state. */
  public static final double ENERGY_TOLERANCE = PureComponentVUSpecification.ACCEPTED_RESIDUAL;

  /** Start temperatures divided by the critical temperature, for a fluid denser than at the critical point. */
  private static final double[] DENSE_START_TEMPERATURES = {0.6, 0.85, 1.1, 1.5};
  /** Start temperatures divided by the critical temperature, for a fluid lighter than at the critical point. */
  private static final double[] GAS_START_TEMPERATURES = {1.0, 1.5, 0.75, 2.5, 0.55};

  double Uspec = 0;
  double Vspec = 0;

  /**
   * Constructor for VUflashSingleComp.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   * @param Vspec total volume in NeqSim internal volume units (1e-5 m3)
   * @param Uspec total internal energy in J
   */
  public VUflashSingleComp(SystemInterface system, double Vspec, double Uspec) {
    this.system = system;
    this.Vspec = Vspec;
    this.Uspec = Uspec;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalArgumentException if the volume is not positive or a specification is not finite
   * @throws IllegalStateException if no stable state with the wanted volume and energy is found
   */
  @Override
  public void run() {
    PureComponentVUSpecification specification = new PureComponentVUSpecification(Vspec, Uspec);
    double initialPressure = system.getPressure();
    double initialTemperature = system.getTemperature();

    EOSCGSaturationVUFlash saturation = new EOSCGSaturationVUFlash(system, Vspec, Uspec);
    boolean boilingIsLikely = saturation.isInsideEnvelopeAtCurrentPressure();
    if (boilingIsLikely && saturation.solveNearCurrentPressure()) {
      return;
    }
    if (solveSinglePhase(specification, saturation)) {
      return;
    }
    resetState(initialPressure, initialTemperature);
    if (!boilingIsLikely && saturation.solveNearCurrentPressure()) {
      return;
    }
    if (solveSinglePhaseFromStandardStates(specification, saturation) || saturation.solve()) {
      return;
    }
    resetState(initialPressure, initialTemperature);
    throw new IllegalStateException(
        "VU flash found no stable state of pure " + system.getPhase(0).getComponent(0).getComponentName()
            + " with volume " + Vspec * 1.0e-5 + " m3 and internal energy " + Uspec + " J");
  }

  /**
   * Try the one-phase solution from a few states spread over the phase diagram.
   *
   * <p>
   * The Newton iteration can fail when the wanted state is far from the present one, for instance because the present
   * temperature has no liquid root. A dense fluid starts at or above the critical pressure, and a gas at the ideal gas
   * pressure.
   * </p>
   *
   * @param specification wanted volume and energy
   * @param saturation solver that knows the saturated volumes
   * @return {@code true} when the system holds a stable one-phase state that meets the specification
   */
  private boolean solveSinglePhaseFromStandardStates(PureComponentVUSpecification specification,
      EOSCGSaturationVUFlash saturation) {
    double criticalTemperature = system.getPhase(0).getComponent(0).getTC();
    double criticalPressure = system.getPhase(0).getComponent(0).getPC();
    boolean dense = specification.isDense(system);
    for (double reducedTemperature : dense ? DENSE_START_TEMPERATURES : GAS_START_TEMPERATURES) {
      double temperature = reducedTemperature * criticalTemperature;
      double pressure = dense ? criticalPressure * Math.max(1.0, 8.0 * reducedTemperature - 7.0)
          : specification.idealGasPressurePerKelvin(system) * temperature;
      resetState(pressure, temperature);
      if (solveSinglePhase(specification, saturation)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Try the one-phase solution.
   *
   * @param specification wanted volume and energy
   * @param saturation solver that knows the saturated volumes
   * @return {@code true} when the system holds a stable one-phase state that meets the specification
   */
  private boolean solveSinglePhase(PureComponentVUSpecification specification, EOSCGSaturationVUFlash saturation) {
    return new PureComponentSinglePhaseVUFlash(system, specification).solve()
        && !saturation.isInsideEnvelopeAtCurrentPressure();
  }

  private void resetState(double pressure, double temperature) {
    system.setPressure(pressure);
    system.setTemperature(temperature);
  }

  /** {@inheritDoc} */
  @Override
  public org.jfree.chart.JFreeChart getJFreeChart(String name) {
    return null;
  }
}

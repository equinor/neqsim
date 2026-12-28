package neqsim.process.equipment.subsea;

import neqsim.process.equipment.pipeline.AdiabaticTwoPhasePipe;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;

/**
 * Pipe for wells and flowlines that calculates the pressure in segments with Beggs and Brill, including the elevation.
 *
 * <p>
 * The parent class uses one step with the inlet density. That is too little pressure loss for gas when the pressure
 * falls a lot. All other functions of the parent, such as the flow for a given outlet pressure, are unchanged.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class SubseaPipeHydraulics extends AdiabaticTwoPhasePipe {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Rise from inlet to outlet in m, or NaN to use the elevations of the pipe. */
  private double rise = Double.NaN;

  /** True while the flow for an outlet pressure is searched for. */
  private boolean searching;

  /**
   * Creates a pipe without an inlet stream.
   *
   * @param name name of the pipe
   */
  SubseaPipeHydraulics(String name) {
    super(name);
  }

  /**
   * Sets the rise from inlet to outlet.
   *
   * @param rise rise in m, negative when the outlet is lower; NaN to use the elevations of the pipe
   */
  void setRise(double rise) {
    this.rise = rise;
  }

  /** {@inheritDoc} */
  @Override
  public double calcFlow(double pressureOut) {
    searching = true;
    try {
      return super.calcFlow(pressureOut);
    } finally {
      searching = false;
    }
  }

  /**
   * Calculates the outlet pressure in segments.
   *
   * @return outlet pressure in bara
   * @throws IllegalStateException if the pressure runs out in the pipe
   */
  @Override
  public double calcPressureOut() {
    // Sets velocity and flow pattern.
    double oneStep = super.calcPressureOut();
    double elevationChange = Double.isNaN(rise) ? getOutletElevation() - getInletElevation() : rise;
    if (!(system.getFlowRate("kg/sec") > 1.0e-9) || !(getLength() > 0.0)) {
      return Double.isNaN(rise) ? oneStep
          : inletPressure - system.getDensity("kg/m3") * neqsim.thermo.ThermodynamicConstantsInterface.gravity
              * elevationChange / 1.0e5;
    }
    SystemInterface fluid = system.clone();
    fluid.setPressure(inletPressure);
    Stream inlet = new Stream(getName() + " segment inlet", fluid);
    inlet.run();
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills(getName() + " segments", inlet);
    pipe.setLength(getLength());
    pipe.setDiameter(getDiameter());
    pipe.setPipeWallRoughness(getPipeWallRoughness());
    pipe.setElevation(elevationChange);
    pipe.setNumberOfIncrements((int) Math.max(10, Math.min(50, Math.ceil(getLength() / 100.0))));
    try {
      pipe.run();
    } catch (IllegalStateException ex) {
      if (searching) {
        return 0.0;
      }
      throw new IllegalStateException(
          "The pressure runs out in " + getName() + ": " + ex.getMessage() + ". Use a larger diameter or a lower flow",
          ex);
    }
    return pipe.getOutletStream().getPressure("bara");
  }

  /**
   * Subtracts a pressure drop from a fluid.
   *
   * @param fluid fluid to change
   * @param drop pressure drop in bar
   * @param name name of the equipment, for the error text
   * @throws IllegalStateException if the drop is larger than the pressure
   */
  static void subtractPressureDrop(SystemInterface fluid, double drop, String name) {
    double outlet = fluid.getPressure("bara") - drop;
    if (!(outlet > 0.0)) {
      throw new IllegalStateException(String.format(java.util.Locale.ROOT,
          "The pressure runs out in %s: the pressure drop is %.1f bar and the pressure is %.1f bara. "
              + "Use a larger diameter or a lower flow",
          name, drop, fluid.getPressure("bara")));
    }
    fluid.setPressure(outlet, "bara");
  }
}

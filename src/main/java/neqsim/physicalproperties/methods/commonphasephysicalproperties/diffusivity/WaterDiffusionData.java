package neqsim.physicalproperties.methods.commonphasephysicalproperties.diffusivity;

/** Infinite dilution in pure water at 298.15 K from Cussler (1997) and the experimental data in PMC4654740. */
public final class WaterDiffusionData {
  /** Utility class. */
  private WaterDiffusionData() {
  }

  /**
   * Look up a tracer in water at 298.15 K. No pressure, temperature or salinity extrapolation is applied.
   *
   * @param solute NeqSim component name
   * @return limiting diffusivity in m2/s
   */
  public static double at298K(String solute) {
    switch (solute) {
    case "CO2":
      return 1.92e-9;
    case "hydrogen":
      return 4.50e-9;
    case "methane":
      return 1.49e-9;
    case "nitrogen":
      return 1.88e-9;
    case "oxygen":
      return 2.10e-9;
    case "Na+":
      return DiluteIonTransport.Ion.SODIUM.inWater();
    case "K+":
      return DiluteIonTransport.Ion.POTASSIUM.inWater();
    case "Cl-":
      return DiluteIonTransport.Ion.CHLORIDE.inWater();
    case "Br-":
      return DiluteIonTransport.Ion.BROMIDE.inWater();
    default:
      throw new IllegalArgumentException("No limiting water diffusivity for " + solute);
    }
  }
}

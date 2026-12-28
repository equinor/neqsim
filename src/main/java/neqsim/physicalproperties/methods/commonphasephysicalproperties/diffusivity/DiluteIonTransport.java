package neqsim.physicalproperties.methods.commonphasephysicalproperties.diffusivity;

/** Dilute aqueous ion transport in the solvent frame at 298.15 K with no external current. */
public final class DiluteIonTransport {
  /** Limiting experimental diffusivities from Table VI of PMC4654740 in m2/s. */
  public enum Ion {
    /** Sodium. */
    SODIUM(1, 1.334e-9),
    /** Potassium. */
    POTASSIUM(1, 1.957e-9),
    /** Chloride. */
    CHLORIDE(-1, 2.032e-9),
    /** Bromide. */
    BROMIDE(-1, 2.080e-9);

    private final int charge;
    private final double diffusion;

    /**
     * Store the limiting ion mobility data.
     *
     * @param charge signed charge number
     * @param diffusion limiting diffusivity in m2/s
     */
    Ion(int charge, double diffusion) {
      this.charge = charge;
      this.diffusion = diffusion;
    }

    /**
     * Return the infinite dilution ion-water coefficient.
     *
     * @return diffusivity in m2/s
     */
    public double inWater() {
      return diffusion;
    }
  }

  /** Utility class. */
  private DiluteIonTransport() {
  }

  /**
   * Eliminate the electric potential gradient from ideal dilute Nernst-Planck transport by zero current.
   *
   * @param ions ion identities
   * @param concentration electroneutral concentrations in mol/m3
   * @param gradient electroneutral concentration gradients in mol/m4
   * @return ion fluxes in mol/(m2 s)
   */
  public static double[] flux(Ion[] ions, double[] concentration, double[] gradient) {
    if (ions.length != concentration.length || ions.length != gradient.length) {
      throw new IllegalArgumentException("Inconsistent ion vector lengths");
    }
    double charge = 0;
    double change = 0;
    double total = 0;
    double scale = 0;
    double current = 0;
    double conductance = 0;
    for (int i = 0; i < ions.length; i++) {
      Ion ion = ions[i];
      if (ion == null || !Double.isFinite(concentration[i]) || concentration[i] < 0 || !Double.isFinite(gradient[i])) {
        throw new IllegalArgumentException("Invalid ion data");
      }
      charge += ion.charge * concentration[i];
      total += concentration[i];
      change += ion.charge * gradient[i];
      scale += Math.abs(gradient[i]);
      current += ion.charge * ion.diffusion * gradient[i];
      conductance += ion.charge * ion.charge * ion.diffusion * concentration[i];
    }
    if (!(conductance > 0) || Math.abs(charge) > 1e-10 * total || Math.abs(change) > 1e-10 * scale) {
      throw new IllegalArgumentException("Require electroneutral solution and gradients");
    }
    double[] result = new double[ions.length];
    for (int i = 0; i < ions.length; i++) {
      Ion ion = ions[i];
      result[i] = -ion.diffusion * (gradient[i] - ion.charge * concentration[i] * current / conductance);
    }
    return result;
  }
}

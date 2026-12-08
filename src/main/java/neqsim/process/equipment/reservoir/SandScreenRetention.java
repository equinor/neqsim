package neqsim.process.equipment.reservoir;

/**
 * Applies a measured retention efficiency to a size-resolved formation-sand feed. Rates and efficiencies must use
 * identical size bins. Bypass is a caller-specified fraction of incoming sand mass routed around the filter.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class SandScreenRetention {
  private SandScreenRetention() {
  }

  /**
   * Calculate sand passing a completion by size bin. For a measured downstream feed use the rates directly.
   *
   * @param formationKgPerSecond input sand mass rates per size bin (kg/s)
   * @param retainedFraction measured mass fraction retained in each bin of the filtered stream
   * @param bypassFraction fraction of sand in each bin bypassing filtration
   * @return downstream rates in the supplied bin order (kg/s)
   */
  public static double[] passingRates(double[] formationKgPerSecond, double[] retainedFraction, double bypassFraction) {
    if (formationKgPerSecond == null || retainedFraction == null || formationKgPerSecond.length == 0
        || formationKgPerSecond.length != retainedFraction.length || !(bypassFraction >= 0 && bypassFraction <= 1)) {
      throw new IllegalArgumentException("Provide matching nonempty size bins and bypass between zero and one");
    }
    double[] passing = new double[retainedFraction.length];
    for (int i = 0; i < passing.length; i++) {
      double feed = formationKgPerSecond[i];
      double retained = retainedFraction[i];
      if (!Double.isFinite(feed) || feed < 0 || !(retained >= 0 && retained <= 1)) {
        throw new IllegalArgumentException("Invalid mass rate or retention in size bin " + i);
      }
      passing[i] = feed * ((1 - retained) + retained * bypassFraction);
    }
    return passing;
  }
}

package neqsim.process.equipment.absorber;

import java.util.Arrays;

/**
 * Isothermal reactive CO2 contact at fixed pressure, carrier inventory and solvent composition. Implementations balance
 * chemical species and match gas and liquid fugacities using an electrolyte EOS or an activity model. Each instance
 * belongs to a single column solve and may reuse private trial fluids.
 *
 * @author NeqSim
 * @version 1.0
 */
@FunctionalInterface
public interface ReactiveAmineContact {
  /**
   * Equilibrates one finite contact.
   *
   * @param gasCO2 incoming gas CO2 in mol/s
   * @param liquidCO2 total incoming solvent CO2 in mol/s, including bound carbon
   * @return mol/s transferred from gas to liquid, negative for stripping
   */
  double transfer(double gasCO2, double liquidCO2);

  /**
   * Sweeps upwards with fresh gas values and the previous sweep's liquid from above. The largest change in liquid flow
   * bounds every stage balance residual. Check overall closure independently.
   *
   * @param stages number of ideal contacts
   * @param gasFeed gas CO2 in mol/s at the bottom
   * @param leanFeed liquid CO2 in mol/s at the top
   * @return signed net uptake in mol/s
   */
  default double countercurrent(int stages, double gasFeed, double leanFeed) {
    if (stages < 1 || stages > 500 || !Double.isFinite(gasFeed + leanFeed) || gasFeed < 0.0 || leanFeed < 0.0) {
      throw new IllegalArgumentException("Expected 1 to 500 stages and finite nonnegative CO2 feeds");
    }
    double[] liquid = new double[stages + 1];
    Arrays.fill(liquid, leanFeed);
    double tolerance = 1.0e-10 * (gasFeed + leanFeed);
    for (int sweep = 0; sweep < 500; sweep++) {
      double gas = gasFeed;
      double change = 0.0;
      for (int i = 0; i < stages; i++) {
        double incoming = liquid[i + 1];
        double uptake = transfer(gas, incoming);
        if (!Double.isFinite(uptake) || uptake > gas || uptake < -incoming) {
          throw new IllegalStateException("Invalid CO2 transfer at stage " + (i + 1));
        }
        gas -= uptake;
        double outgoing = incoming + uptake;
        change = Math.max(change, Math.abs(outgoing - liquid[i]));
        liquid[i] = outgoing;
        if (stages == 1) {
          return uptake;
        }
      }
      double net = gasFeed - gas;
      if (change <= tolerance && Math.abs(liquid[0] - leanFeed - net) <= tolerance) {
        return net;
      }
    }
    throw new IllegalStateException("Countercurrent CO2 balances did not converge in 500 sweeps");
  }
}

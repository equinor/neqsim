package neqsim.thermo.phase;

import neqsim.thermo.component.ComponentInterface;

/**
 * Water-basis ion inventory calculations shared by electrolyte phases.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
final class AqueousIonBalance {
  /** Prevents instantiation. */
  private AqueousIonBalance() {
  }

  /**
   * Sums charge equivalents before conversion to molality to retain small residuals in concentrated brines.
   *
   * @param phase phase supplying water and ion amounts
   * @param strength true for ionic strength, false for net charge
   * @return requested quantity per kilogram of water
   * @throws IllegalArgumentException if the phase lacks water
   * @throws IllegalStateException if the inventory or result is invalid
   */
  static double calculate(PhaseInterface phase, boolean strength) {
    if (!phase.hasComponent("water")) {
      throw new IllegalArgumentException("Water-basis ion calculations require water");
    }
    ComponentInterface water = phase.getComponent("water");
    double waterMass = water.getNumberOfMolesInPhase() * water.getMolarMass();
    if (!Double.isFinite(waterMass) || waterMass <= 0.0) {
      throw new IllegalStateException("Expected positive finite water mass");
    }
    double sum = 0.0;
    double correction = 0.0;
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      ComponentInterface species = phase.getComponent(i);
      double charge = species.getIonicCharge();
      if (charge == 0.0) {
        continue;
      }
      double moles = species.getNumberOfMolesInPhase();
      if (!Double.isFinite(moles) || moles < 0.0) {
        throw new IllegalStateException("Invalid ion inventory for " + species.getComponentName());
      }
      double term = moles * charge * (strength ? 0.5 * charge : 1.0);
      // Neumaier summation retains small terms between two nearly cancelling major ions.
      double next = sum + term;
      correction += Math.abs(sum) >= Math.abs(term) ? (sum - next) + term : (term - next) + sum;
      sum = next;
    }
    double result = (sum + correction) / waterMass;
    if (!Double.isFinite(result)) {
      throw new IllegalStateException("Non-finite water-basis ion balance");
    }
    return result;
  }
}

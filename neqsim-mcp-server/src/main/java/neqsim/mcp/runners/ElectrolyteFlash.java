package neqsim.mcp.runners;

import java.util.Map;
import java.util.HashMap;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.readwrite.FluidResponse;
import neqsim.thermo.util.readwrite.Value;

/**
 * Nonreactive electrolyte CPA adapter shared by JSON and typed runFlash requests. Component amounts are relative moles
 * of the actual species, including both counterions.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class ElectrolyteFlash {
  /** Utility class. */
  private ElectrolyteFlash() {
  }

  /**
   * Check model-specific options before creating a fluid or executing a flash.
   *
   * @param type flash operation
   * @param rule mixing rule identifier
   */
  static void validateOptions(String type, String rule) {
    if (!"TP".equals(type) && !"hydrateTP".equals(type)) {
      throw new IllegalArgumentException("ECPA supports TP and hydrateTP only");
    }
    if (!"10".equals(rule) && !"CLASSIC_TX_CPA".equalsIgnoreCase(rule)) {
      throw new IllegalArgumentException("ECPA requires mixing rule 10 (CLASSIC_TX_CPA)");
    }
  }

  /**
   * Check the molecular salt names for which explicit ionic input is required.
   *
   * @param name component name
   * @return whether the component is a molecular salt shorthand
   */
  static boolean isMolecularSalt(String name) {
    return "NaCl".equalsIgnoreCase(name) || "KCl".equalsIgnoreCase(name) || "CaCl2".equalsIgnoreCase(name);
  }

  /**
   * Build the system for a TP or hydrate boundary calculation without adding reaction species.
   *
   * @param temperature absolute temperature in K
   * @param pressure absolute pressure in bar
   * @param type requested flash operation
   * @param rule CPA mixing rule name or number
   * @param feed component amounts on a common molar basis
   * @return charge-balanced multiphase system
   */
  static SystemInterface create(double temperature, double pressure, String type, String rule,
      Map<String, Double> feed) {
    validateOptions(type, rule);
    if (!Double.isFinite(temperature) || temperature <= 0 || !Double.isFinite(pressure) || pressure <= 0) {
      throw new IllegalArgumentException("ECPA needs positive finite absolute temperature and pressure");
    }
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(temperature, pressure);
    for (Map.Entry<String, Double> entry : feed.entrySet()) {
      Double amount = entry.getValue();
      if (amount == null || !Double.isFinite(amount) || amount < 0) {
        throw new IllegalArgumentException("Invalid molar amount for " + entry.getKey());
      }
      if (amount > 0) {
        if (isMolecularSalt(entry.getKey())) {
          throw new IllegalArgumentException("ECPA requires explicit charge-balanced ions instead of " + entry.getKey()
              + " (for NaCl, use equal amounts of Na+ and Cl-)");
        }
        fluid.addComponent(entry.getKey(), amount);
      }
    }
    if (fluid.getNumberOfComponents() == 0 || !fluid.hasComponent("water")) {
      throw new IllegalArgumentException("ECPA needs a positive amount of water");
    }
    double charge = 0;
    double absoluteCharge = 0;
    boolean guest = false;
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      ComponentInterface component = fluid.getComponent(i);
      double equivalents = component.getNumberOfmoles() * component.getIonicCharge();
      charge += equivalents;
      absoluteCharge += Math.abs(equivalents);
      guest |= component.isHydrateFormer() && !"water".equals(component.getComponentName());
    }
    // Relative residual on ionic equivalents keeps the test independent of feed scaling and water dilution.
    if (!Double.isFinite(absoluteCharge) || Math.abs(charge) > 1e-9 * absoluteCharge) {
      throw new IllegalArgumentException("ECPA requires charge-balanced ions. Supply both cations and anions");
    }
    if ("hydrateTP".equals(type) && !guest) {
      throw new IllegalArgumentException("hydrateTP requires a hydrate-forming guest such as methane");
    }
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Reject a gas-only solution for a saline feed before computing properties or claiming a successful flash.
   *
   * @param fluid system after the equilibrium operation
   */
  static void checkPhase(SystemInterface fluid) {
    if (fluid.getPhase(0).hasIons() && !fluid.hasPhaseType(PhaseType.AQUEOUS)) {
      throw new IllegalStateException("Ions supplied but no aqueous phase resolved. Check the free water inventory");
    }
  }

  /**
   * Add aqueous properties without changing the ordinary gas or oil response. Phase indices distinguish multiple
   * aqueous phases where the legacy fluid table has only a single name key.
   *
   * @param fluid flashed system
   * @param response target properties in the existing value/unit representation
   */
  static void report(SystemInterface fluid, FluidResponse response) {
    int count = 0;
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      if (fluid.getPhase(i).getType() == PhaseType.AQUEOUS) {
        count++;
      }
    }
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      PhaseInterface phase = fluid.getPhase(i);
      if (phase.getType() == PhaseType.AQUEOUS) {
        String key = count == 1 ? "aqueous" : "aqueous[" + i + "]";
        addActivities(phase, response.properties.computeIfAbsent(key, k -> new HashMap<>()));
      }
    }
  }

  /**
   * Use the phase API's pure-water and infinite-dilution ion reference states. Water activity is xw times gamma-w. The
   * mean uses the phase's stoichiometric molal convention, including for multivalent counterions.
   *
   * @param phase aqueous phase at the final flash state
   * @param values destination property table
   */
  private static void addActivities(PhaseInterface phase, Map<String, Value> values) {
    ComponentInterface water = phase.getComponent("water");
    int w = water.getComponentNumber();
    double gamma = phase.getActivityCoefficient(w);
    values.put("activityCoefficient.water", value(gamma, "-"));
    values.put("waterActivity", value(water.getx() * gamma, "-"));
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      ComponentInterface ion = phase.getComponent(i);
      if (ion.getIonicCharge() == 0) {
        continue;
      }
      String name = ion.getComponentName();
      values.put("activityCoefficient." + name, value(phase.getActivityCoefficient(i, w), "-"));
      values.put("molality." + name, value(ion.getMolalityPerKgWater(phase), "mol/kg water"));
      if (ion.getIonicCharge() > 0) {
        for (int j = 0; j < phase.getNumberOfComponents(); j++) {
          ComponentInterface anion = phase.getComponent(j);
          if (anion.getIonicCharge() < 0) {
            values.put("meanMolalActivityCoefficient." + name + "." + anion.getComponentName(),
                value(phase.getMolalMeanIonicActivity(i, j), "-"));
          }
        }
      }
    }
  }

  /**
   * Guard the string-valued transport format against silent NaN and infinity.
   *
   * @param number calculated property
   * @param unit property unit
   * @return finite value with its basis
   */
  private static Value value(double number, String unit) {
    if (!Double.isFinite(number) || number < 0) {
      throw new IllegalStateException("Invalid aqueous electrolyte property");
    }
    return new Value(Double.toString(number), unit);
  }
}

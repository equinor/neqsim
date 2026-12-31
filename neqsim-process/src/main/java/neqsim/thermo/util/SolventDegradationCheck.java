package neqsim.thermo.util;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * Compares the temperature of a gas treating solvent with the highest temperature that is normal in its reboiler.
 *
 * <p>
 * The equilibrium and duty models have no degradation reactions, so a regenerator at 300 degC looks like any other
 * case. This check has one temperature limit per solvent and tells when it is passed. It needs no flash.
 * </p>
 *
 * <p>
 * The limits are screening values for the bulk liquid, not a decomposition rate:
 * </p>
 * <ul>
 * <li><b>MEA, DEA and MDEA: 125 degC</b>, the top of the normal reboiler range of 110 to 125 degC. The amines degrade
 * at different rates, and slowly also below the limit. Davis (2009, University of Texas at Austin) measured 29 % loss
 * of MEA in 16 weeks at 120 degC, and about four times faster degradation for each 15 degC.</li>
 * <li><b>TEG: 204.4 degC (400 degF)</b>, the top of the normal reboiler range. TEG decomposes at about 206.7 degC (404
 * degF).</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class SolventDegradationCheck {
  /** Highest normal reboiler temperature of aqueous alkanolamines in degC. */
  private static final double AMINE_LIMIT_C = 125.0;
  /** Highest normal reboiler temperature of triethylene glycol in degC, equal to 400 degF. */
  private static final double TEG_LIMIT_C = 204.4;
  /** Rounding from conversions between K, degC and degF that is not a real excess, in K. */
  private static final double TOLERANCE_K = 0.05;
  /** Smallest mass fraction that makes a fluid a solvent. Vapour losses and carry-over in gas are below this. */
  private static final double SMALLEST_SOLVENT_MASS_FRACTION = 0.05;

  /** Temperature limit in degC for each component name. */
  private static final Map<String, Double> LIMITS_C = createLimits();

  /** Prevents creation of objects. */
  private SolventDegradationCheck() {
  }

  /**
   * Creates the table of limits.
   *
   * @return limit in degC for each component name
   */
  private static Map<String, Double> createLimits() {
    Map<String, Double> limits = new LinkedHashMap<>();
    limits.put("MEA", AMINE_LIMIT_C);
    limits.put("DEA", AMINE_LIMIT_C);
    limits.put("MDEA", AMINE_LIMIT_C);
    limits.put("TEG", TEG_LIMIT_C);
    return limits;
  }

  /** Solvent that is warmer than its limit. */
  public static final class Finding {
    private final String solvent;
    private final double temperatureC;
    private final double limitC;

    /**
     * Stores the finding.
     *
     * @param solvent component name of the solvent
     * @param temperatureC temperature in degC
     * @param limitC limit in degC
     */
    private Finding(String solvent, double temperatureC, double limitC) {
      this.solvent = solvent;
      this.temperatureC = temperatureC;
      this.limitC = limitC;
    }

    /**
     * Gets the solvent.
     *
     * @return component name, for example MDEA
     */
    public String getSolvent() {
      return solvent;
    }

    /**
     * Gets the temperature of the solvent.
     *
     * @return temperature in degC
     */
    public double getTemperatureC() {
      return temperatureC;
    }

    /**
     * Gets the highest normal reboiler temperature of the solvent.
     *
     * @return limit in degC
     */
    public double getLimitC() {
      return limitC;
    }

    /**
     * Describes the finding for a user.
     *
     * @return one sentence with the solvent, its temperature and the limit, and one about the result
     */
    public String describe() {
      return String
          .format(Locale.ROOT,
              "%s at %.1f degC is above %.1f degC, the highest normal reboiler temperature before it degrades. "
                  + "The calculation has no degradation, so the result does not show it.",
              solvent, temperatureC, limitC);
    }
  }

  /**
   * Compares a temperature with the limit of a named solvent.
   *
   * @param solvent component name of the solvent
   * @param temperatureC temperature in degC
   * @return the finding, or empty when the temperature is within the limit or the solvent has no limit here
   */
  public static Optional<Finding> find(String solvent, double temperatureC) {
    Double limitC = LIMITS_C.get(solvent);
    if (limitC == null || !(temperatureC > limitC + TOLERANCE_K)) {
      return Optional.empty();
    }
    return Optional.of(new Finding(solvent, temperatureC, limitC));
  }

  /**
   * Checks the solvents in a flashed fluid. A component counts as solvent when it is at least 5 % of the mass of the
   * fluid or of one liquid phase, so that solvent vapour in a hot gas gives no message.
   *
   * @param fluid flashed fluid
   * @return the solvent that is most above its limit, or empty when there is none
   */
  public static Optional<Finding> find(SystemInterface fluid) {
    double temperatureC = fluid.getTemperature() - 273.15;
    Finding worst = null;
    for (String solvent : LIMITS_C.keySet()) {
      // The temperature is compared first, because it rules out most fluids without reading a composition.
      Finding found = find(solvent, temperatureC).orElse(null);
      if (found != null && isSolventIn(fluid, solvent)
          && (worst == null || found.temperatureC - found.limitC > worst.temperatureC - worst.limitC)) {
        worst = found;
      }
    }
    return Optional.ofNullable(worst);
  }

  /**
   * Tells if a component is a main part of the fluid or of one of its liquids.
   *
   * @param fluid flashed fluid
   * @param solvent component name
   * @return true if its mass fraction is large enough
   */
  private static boolean isSolventIn(SystemInterface fluid, String solvent) {
    if (!fluid.hasComponent(solvent)) {
      return false;
    }
    ComponentInterface component = fluid.getComponent(solvent);
    double solventMass = component.getNumberOfmoles() * component.getMolarMass();
    double fluidMass = fluid.getTotalNumberOfMoles() * fluid.getMolarMass();
    if (solventMass >= SMALLEST_SOLVENT_MASS_FRACTION * fluidMass && solventMass > 0.0) {
      return true;
    }
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      PhaseInterface phase = fluid.getPhase(i);
      if (phase.getType() != PhaseType.GAS && phase.getWtFrac(solvent) >= SMALLEST_SOLVENT_MASS_FRACTION) {
        return true;
      }
    }
    return false;
  }
}

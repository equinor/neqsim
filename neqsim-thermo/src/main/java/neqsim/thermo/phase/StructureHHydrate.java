package neqsim.thermo.phase;

import java.io.Serializable;
import neqsim.thermo.system.SystemInterface;

/**
 * Three-cage van der Waals-Platteeuw model for methane, water and one measured structure-H promoter. Constants use
 * fugacities in bar. See docs/thermo/structure_h_parameter_qualification.md for the fit and holdouts.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class StructureHHydrate implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final double R = 8.314462618;
  private static final double T0 = 273.15;
  /** Difference between empty lattice and liquid-water molar volumes in m3/mol. */
  private static final double DELTA_VOLUME = 5.451e-6;
  /** Constant host-water molar volume in m3/mol over the fitted range. */
  public static final double HOST_VOLUME = 18.01528e-6 + DELTA_VOLUME;

  private final String promoter;
  private final double small;
  private final double medium;
  private final double large;
  private final double logWaterRatio;

  /**
   * Creates a lattice state at the current fluid guest fugacities.
   *
   * @param promoter canonical NeqSim promoter name
   * @param t temperature in K
   * @param p absolute pressure in bar
   * @param methaneFugacity methane fugacity in bar
   * @param promoterFugacity promoter fugacity in bar
   */
  private StructureHHydrate(String promoter, double t, double p, double methaneFugacity, double promoterFugacity) {
    this.promoter = promoter;
    double smallProduct = langmuir("methane", 0, t) * methaneFugacity;
    double mediumProduct = langmuir("methane", 1, t) * methaneFugacity;
    double largeProduct = langmuir(promoter, 2, t) * promoterFugacity;
    small = smallProduct / (1.0 + smallProduct);
    medium = mediumProduct / (1.0 + mediumProduct);
    large = largeProduct / (1.0 + largeProduct);
    double empty = 914.38 / (R * T0) + (846.57 - 6009.5) / R * (1.0 / t - 1.0 / T0)
        + DELTA_VOLUME * p * 1.0e5 / (R * t);
    logWaterRatio = empty
        - (3.0 * Math.log1p(smallProduct) + 2.0 * Math.log1p(mediumProduct) + Math.log1p(largeProduct)) / 34.0;
  }

  /**
   * Builds a candidate for a supported ternary feed, taking the promoter fugacity from its richest fluid phase.
   *
   * @param fluid flashed fluid
   * @param gas index of the gas or reference fluid phase
   * @return candidate, or null for feeds without a supported guest pair and water
   */
  static StructureHHydrate from(SystemInterface fluid, int gas) {
    if (fluid.getNumberOfComponents() != 3 || fluid.isChemicalSystem()) {
      return null;
    }
    PhaseInterface vapor = fluid.getPhase(gas);
    if (!vapor.hasComponent("methane") || !vapor.hasComponent("water")) {
      return null;
    }
    for (int i = 0; i < 3; i++) {
      String name = vapor.getComponent(i).getComponentName();
      if (isPromoter(name) && vapor.getComponent(i).getNumberOfmoles() > 0.0
          && vapor.getComponent("methane").getNumberOfmoles() > 0.0) {
        PhaseInterface rich = vapor;
        for (int j = 0; j < fluid.getNumberOfPhases(); j++) {
          PhaseInterface phase = fluid.getPhase(j);
          if (phase.getComponent(i).getx() > rich.getComponent(i).getx()) {
            rich = phase;
          }
        }
        double methane = vapor.getFugacity("methane");
        double promoterFugacity = rich.getFugacity(i);
        if (!(methane > 0.0) || !Double.isFinite(methane) || !(promoterFugacity > 0.0)
            || !Double.isFinite(promoterFugacity)) {
          throw new IllegalStateException("Invalid structure-H guest fugacity");
        }
        return new StructureHHydrate(name, fluid.getTemperature(), fluid.getPressure(), methane, promoterFugacity);
      }
    }
    return null;
  }

  /**
   * Identifies supported large guests independently of their sI/sII component flags.
   *
   * @param name canonical NeqSim component name
   * @return true for a fitted promoter
   */
  public static boolean isPromoter(String name) {
    return "M-cy-C6".equals(name) || "22-dim-C4".equals(name) || "i-pentane".equals(name);
  }

  /**
   * Evaluates a structure-H Langmuir constant. Cages 0, 1 and 2 are small, medium and large.
   *
   * @param guest canonical component name
   * @param cage zero-based cage index
   * @param temperature temperature in kelvin
   * @return Langmuir constant in inverse bar, zero for excluded guest/cage pairs
   */
  public static double langmuir(String guest, int cage, double temperature) {
    double inverse = 1.0 / temperature - 1.0 / 280.0;
    if ("methane".equals(guest)) {
      if (cage == 0) {
        return Math.exp(-1.575999699 + 3036.949159 * inverse);
      }
      return cage == 1 ? Math.exp(-1.140163897 + 2923.388810 * inverse) : 0.0;
    }
    if (cage == 2) {
      if ("M-cy-C6".equals(guest)) {
        return Math.exp(9.306725020 + 10167.526927 * inverse);
      }
      if ("22-dim-C4".equals(guest)) {
        return Math.exp(7.784382813 + 5153.412229 * inverse);
      }
      if ("i-pentane".equals(guest)) {
        return Math.exp(4.802019465 + 3978.294135 * inverse);
      }
    }
    return 0.0;
  }

  /**
   * Rejects an unqualified extrapolation when publishing an sH boundary or finite amount.
   *
   * @param t temperature in K
   * @param p pressure in bara
   */
  public void checkDomain(double t, double p) {
    double maximumT = 280.0;
    double minimumP = 24.0;
    double maximumP = 45.0;
    if ("M-cy-C6".equals(promoter)) {
      maximumT = 292.0;
      minimumP = 14.0;
      maximumP = 150.0;
    } else if ("22-dim-C4".equals(promoter)) {
      maximumT = 283.0;
      minimumP = 12.0;
      maximumP = 37.0;
    }
    if (t < 273.15 || t > maximumT || p < minimumP || p > maximumP) {
      throw new IllegalStateException(
          "Structure-H result outside the assessed range for " + promoter + " at " + t + " K and " + p + " bara");
    }
  }

  /** @return logarithm of hydrate host-water fugacity divided by pure liquid-water fugacity */
  public double getLogWaterRatio() {
    return logWaterRatio;
  }

  /**
   * Returns the single-guest occupancy for a cage.
   *
   * @param guest canonical component name
   * @param cage zero-based small, medium or large cage
   * @return occupied fraction from zero to one
   */
  public double occupancy(String guest, int cage) {
    if ("methane".equals(guest)) {
      return cage == 0 ? small : cage == 1 ? medium : 0.0;
    }
    return cage == 2 && promoter.equals(guest) ? large : 0.0;
  }
}

package neqsim.thermo.system;

import neqsim.thermo.component.ComponentElectrolyteCPA;
import neqsim.thermo.mixingrule.ElectrolyteMixingRulesInterface;
import neqsim.thermo.phase.PhaseElectrolyteCPAstatoil;
import neqsim.thermo.phase.PhaseType;

/**
 * Experimental sodium chloride activity and EOS density fit at 298.15 K and 1 bar.
 * Each calculation uses fresh single-phase systems; no fitted phase escapes to a flash.
 */
public final class StatoilNaClJointFit {
  private static final double WATER_KG_PER_MOL = 0.018015;
  private static final double DIAMETER_SCALE = 0.88;
  private static final double PAIR_SHIFT = 8.47891393967942e-5;
  private static final double WATER_SHIFT = -1.0225724036445778e-5;

  private final double waterActivity;
  private final double osmoticCoefficient;
  private final double meanIonicActivityCoefficient;
  private final double eosDensity;

  private StatoilNaClJointFit(double molality) {
    PhaseElectrolyteCPAstatoil solution = liquid(molality);
    double logWater = Math.log(solution.getComponent(0).getx()) + solution.getComponent(0).getLogFugacityCoefficient()
        - liquid(0.0).getComponent(0).getLogFugacityCoefficient();
    // Extrapolate in sqrt(m) using the same fitted interactions at both reference points.
    double infiniteDilution = 2.0 * logIonFactor(liquid(1e-8)) - logIonFactor(liquid(4e-8));
    waterActivity = Math.exp(logWater);
    osmoticCoefficient = -logWater / (2.0 * WATER_KG_PER_MOL * molality);
    meanIonicActivityCoefficient = Math.exp(logIonFactor(solution) - infiniteDilution);
    eosDensity = solution.getDensity();
    if (!Double.isFinite(osmoticCoefficient) || !Double.isFinite(meanIonicActivityCoefficient)
        || !Double.isFinite(eosDensity) || !(waterActivity > 0.0 && waterActivity <= 1.0)
        || meanIonicActivityCoefficient <= 0.0 || eosDensity <= 0.0) {
      throw new IllegalStateException("Invalid sodium chloride properties at " + molality + " mol/kg");
    }
  }

  /**
   * Evaluate the joint fit for aqueous sodium chloride.
   *
   * @param molality moles of salt per kilogram of water, from 0.001 to 6 inclusive
   * @return immutable single-liquid results
   * @throws IllegalArgumentException for molalities outside the fitted range
   */
  public static StatoilNaClJointFit calculate(double molality) {
    if (!(molality >= 0.001 && molality <= 6.0)) {
      throw new IllegalArgumentException("Sodium chloride molality must be in [0.001, 6] mol/kg");
    }
    return new StatoilNaClJointFit(molality);
  }

  private static PhaseElectrolyteCPAstatoil liquid(double molality) {
    SystemElectrolyteCPAstatoil system = new SystemElectrolyteCPAstatoil(298.15, 1.0);
    system.addComponent("water", 1.0 / WATER_KG_PER_MOL);
    if (molality > 0.0) {
      system.addComponent("Na+", molality);
      system.addComponent("Cl-", molality);
    }
    system.setMixingRule(10);
    system.init(0);
    system.setNumberOfPhases(1);
    system.setPhaseType(0, PhaseType.AQUEOUS);
    system.init(1);
    PhaseElectrolyteCPAstatoil phase = (PhaseElectrolyteCPAstatoil) system.getPhase(0);
    if (molality > 0.0) {
      ElectrolyteMixingRulesInterface rule = phase.getElectrolyteMixingRule();
      for (int i = 1; i <= 2; i++) {
        ComponentElectrolyteCPA ion = (ComponentElectrolyteCPA) phase.getComponent(i);
        ion.setb(ion.getb() * Math.pow(DIAMETER_SCALE, 3));
        ion.setLennardJonesMolecularDiameter(ion.getLennardJonesMolecularDiameter() * DIAMETER_SCALE);
        rule.setWijParameter(0, i, rule.getWijParameter(0, i) + WATER_SHIFT);
      }
      rule.setWijParameter(1, 2, rule.getWijParameter(1, 2) + PAIR_SHIFT);
      system.init(1);
    }
    if (phase.getType() != PhaseType.AQUEOUS || !(phase.getMolarVolume() > 1.0 && phase.getMolarVolume() < 4.0)) {
      throw new IllegalStateException("Expected an aqueous liquid root at " + molality + " mol/kg");
    }
    return phase;
  }

  private static double logIonFactor(PhaseElectrolyteCPAstatoil phase) {
    return Math.log(phase.getComponent(0).getx()) + 0.5 * (phase.getComponent(1).getLogFugacityCoefficient()
        + phase.getComponent(2).getLogFugacityCoefficient());
  }

  /** @return water activity relative to pure liquid water */
  public double getWaterActivity() {
    return waterActivity;
  }

  /** @return dimensionless osmotic coefficient */
  public double getOsmoticCoefficient() {
    return osmoticCoefficient;
  }

  /** @return mean ionic activity coefficient on the molality scale */
  public double getMeanIonicActivityCoefficient() {
    return meanIonicActivityCoefficient;
  }

  /** @return untranslated EOS density in kg/m3 */
  public double getEosDensity() {
    return eosDensity;
  }
}

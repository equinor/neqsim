package neqsim.thermo.phase;

import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermo.util.humidair.HumidAir;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Experimental isothermal gas solubility in NaCl solution using SRK vapor and a reduced Pitzer neutral model.
 *
 * <p>
 * This calculation targets one kilogram of final aqueous water. The internal fluid is never reused at another state. It
 * provides no caloric properties or evidence of experimental qualification.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class PitzerGasBrineFlash {
  /** Molecular solubility in mol/kg water. */
  private final double molality;
  /** Gas fugacity in bar. */
  private final double fugacity;
  /** Dimensionless water activity. */
  private final double waterActivity;
  /** Water mole fraction in the vapor. */
  private final double vaporWater;
  /** Maximum absolute molecular log fugacity mismatch. */
  private final double logResidual;
  /** Maximum normalized component balance residual. */
  private final double balance;

  /**
   * Checks the final phase inventories and stores the equilibrium observables.
   *
   * @param system flashed system
   * @param waterFeed water charged in mol
   * @param salt NaCl charged in mol
   */
  private PitzerGasBrineFlash(SystemPitzer system, double waterFeed, double salt) {
    PhaseInterface vapor = system.getPhase(PhaseType.GAS);
    PhasePitzer liquid = (PhasePitzer) system.getPhase(PhaseType.AQUEOUS);
    double[] feed = {10.0, waterFeed, salt, salt};
    double error = 0.0;
    double mismatch = 0.0;
    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      double gasAmount = vapor.getComponent(i).getNumberOfMolesInPhase();
      double liquidAmount = liquid.getComponent(i).getNumberOfMolesInPhase();
      if (!(gasAmount >= 0.0 && liquidAmount >= 0.0) || (i >= 2 && gasAmount > 1.0e-30)) {
        throw new IllegalStateException("Invalid phase inventory or ion leakage");
      }
      error = Math.max(error, Math.abs(gasAmount + liquidAmount - feed[i]) / Math.max(1.0, feed[i]));
      if (i < 2) {
        mismatch = Math.max(mismatch, Math.abs(Math.log(vapor.getFugacity(i) / liquid.getFugacity(i))));
      }
    }
    balance = error;
    logResidual = mismatch;
    molality = liquid.getComponent(0).getMolalityPerKgWater(liquid);
    fugacity = vapor.getFugacity(0);
    waterActivity = liquid.getPitzerActivity(1);
    vaporWater = vapor.getComponent(1).getx();
    if (!(balance <= 1.0e-10 && logResidual <= 1.0e-8 && Math.abs(liquid.getChargeResidualPerKgWater()) <= 1.0e-10
        && Math.abs(liquid.getIonicStrengthPerKgWater() - salt) <= 1.0e-9 && waterActivity > 0.0 && waterActivity <= 1.0
        && molality > 0.0 && Double.isFinite(molality) && fugacity > 0.0 && Double.isFinite(fugacity)
        && vaporWater > 0.0 && vaporWater < 1.0)) {
      throw new IllegalStateException("Gas solubility flash failed inventory, activity or equilibrium checks");
    }
  }

  /**
   * Evaluates the methane-sodium coefficient in the zero-chloride gauge of Duan and Mao (2006), Eq. 9, Table 3.
   *
   * @param t temperature in K
   * @param p pressure in bar
   * @return lambda in kg/mol
   */
  static double methaneSodiumLambda(double t, double p) {
    return -0.81222036 + 0.0010635172 * t + 188.94036 / t + 4.4105635e-5 * p - 4.6797718e-11 * p * p * t;
  }

  /**
   * Uses only the isothermal difference of Duan and Mao's reduced standard chemical potential (Eq. 9, Table 3). The
   * IAPWS standard state at saturation supplies the intercept.
   *
   * @param t temperature in K
   * @param p pressure in bar
   * @return natural logarithm of the pressure multiplier
   */
  static double methaneLogPressureFactor(double t, double p) {
    double slope = 0.007698589 - 5.0253331e-6 * t - 3.0092013 / t + 484.68502 / (t * t);
    return slope * (p - HumidAir.saturationPressureWater(t) / 1.0e5);
  }

  /**
   * Solves a single gas and water equilibrium at a specified final NaCl molality.
   *
   * @param gas hydrogen or methane
   * @param temperatureK temperature from 298.15 to 423.15 K
   * @param pressureBar absolute pressure above water saturation, up to 300 bar for methane or 460 bar for hydrogen
   * @param salt NaCl in mol/kg water, up to 4 for methane or 2.5 for hydrogen
   * @return checked gas and aqueous state observables
   * @throws IllegalArgumentException for an unsupported input
   * @throws IllegalStateException when phase equilibrium or the target inventory cannot be established
   */
  public static PitzerGasBrineFlash solve(String gas, double temperatureK, double pressureBar, double salt) {
    if ("methane".equals(gas)) {
      if (!(temperatureK >= 298.15 && temperatureK <= 423.15 && salt >= 0.0 && salt <= 4.0 && pressureBar <= 300.0
          && pressureBar > HumidAir.saturationPressureWater(temperatureK) / 1.0e5)) {
        throw new IllegalArgumentException("Unsupported methane temperature, pressure or salt molality");
      }
    } else {
      PitzerGasSolubilityDiagnostic.checkWindow(gas, temperatureK, pressureBar, salt);
      if (pressureBar <= HumidAir.saturationPressureWater(temperatureK) / 1.0e5) {
        throw new IllegalArgumentException("Expected pressure above water saturation");
      }
    }
    double waterFeed = 1.0 / 0.018015;
    SystemPitzer system = new SystemPitzer(temperatureK, pressureBar);
    system.addComponent(gas, 10.0);
    system.addComponent("water", waterFeed);
    if (salt > 0.0) {
      system.addComponent("Na+", salt);
      system.addComponent("Cl-", salt);
    }
    system.setMixingRule("classic");
    system.setMultiPhaseCheck(true);
    system.init(0);
    ((PhasePitzer) system.getGeLiquidPhase()).configureGasSolubility(gas, salt);
    double previousCorrection = Double.NaN;
    double previousFeed = waterFeed;
    for (int step = 0; step < 20; step++) {
      new ThermodynamicOperations(system).TPflash();
      system.init(1);
      if (system.getNumberOfPhases() != 2 || !system.hasPhaseType(PhaseType.GAS)
          || !system.hasPhaseType(PhaseType.AQUEOUS)) {
        throw new IllegalStateException("Expected gas and aqueous phases");
      }
      ComponentInterface water = system.getPhase(PhaseType.AQUEOUS).getComponent("water");
      double correction = 1.0 / water.getMolarMass() - water.getNumberOfMolesInPhase();
      if (Math.abs(correction) * water.getMolarMass() <= 1.0e-11) {
        return new PitzerGasBrineFlash(system, waterFeed, salt);
      }
      double update = correction;
      // Keep the direct water correction when successive residuals are too close for a stable secant step.
      double difference = previousCorrection - correction;
      if (step > 0 && Math.abs(difference) > 1.0e-8 * Math.abs(previousCorrection)) {
        double secant = correction * (waterFeed - previousFeed) / difference;
        if (secant / correction > 0.5 && secant / correction < 2.0) {
          update = secant;
        }
      }
      previousCorrection = correction;
      previousFeed = waterFeed;
      waterFeed += update;
      system.addComponent("water", update);
      system.init(0);
    }
    throw new IllegalStateException("Could not match the final water inventory");
  }

  /** @return molecular gas solubility in mol/kg water */
  public double getMolality() {
    return molality;
  }

  /** @return gas fugacity in bar */
  public double getFugacityBar() {
    return fugacity;
  }

  /** @return dimensionless aqueous water activity */
  public double getWaterActivity() {
    return waterActivity;
  }

  /** @return vapor water mole fraction */
  public double getVaporWaterMoleFraction() {
    return vaporWater;
  }

  /** @return maximum absolute molecular log fugacity mismatch */
  public double getLogFugacityResidual() {
    return logResidual;
  }

  /** @return maximum component error normalized by the larger of feed amount and one mole */
  public double getBalanceResidual() {
    return balance;
  }
}

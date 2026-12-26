package neqsim.process.safety.overpressure;

import java.util.List;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Package-private immutable snapshot of the relieving-fluid properties evaluated at a given relief pressure and
 * temperature.
 *
 * <p>
 * The snapshot is produced by flashing a clone of a NeqSim fluid at the relieving conditions and reading the
 * specific-heat ratio, molar mass, compressibility, density and phase distribution. It is used by the TR3001
 * relief-load calculators so the same property-evaluation logic is shared and any flash failure degrades gracefully to
 * documented default values.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class ReliefFluidState {
  /**
   * Compressibility factor below which a gas is treated as dense. The ideal gas formula was within 8 % of the real
   * fluid flow above this value, and gave down to 37 % too low flow below it (ethane and CO2 at 40 to 150 bara).
   */
  private static final double DENSE_GAS_COMPRESSIBILITY = 0.8;
  /** Specific-heat ratio Cp/Cv (dimensionless). */
  final double specificHeatRatio;
  /** Molar mass in kg/mol. */
  final double molarMassKgPerMol;
  /** Compressibility factor Z (dimensionless). */
  final double compressibility;
  /** Bulk density in kg/m^3. */
  final double densityKgPerM3;
  /** Relieving temperature in K. */
  final double temperatureK;
  /** Ideal gas ratio of heat capacities Cp / (Cp - R), which the control valve standard uses (dimensionless). */
  final double idealHeatCapacityRatio;
  /** Phase classification of the relieving stream. */
  final ReliefPhase phase;

  /**
   * Creates an immutable relieving-fluid property snapshot.
   *
   * @param specificHeatRatio specific-heat ratio Cp/Cv (dimensionless)
   * @param molarMassKgPerMol molar mass in kg/mol
   * @param compressibility compressibility factor Z (dimensionless)
   * @param densityKgPerM3 bulk density in kg/m^3
   * @param temperatureK relieving temperature in K
   * @param idealHeatCapacityRatio ideal gas ratio of heat capacities (dimensionless)
   * @param phase phase classification of the relieving stream
   */
  private ReliefFluidState(double specificHeatRatio, double molarMassKgPerMol, double compressibility,
      double densityKgPerM3, double temperatureK, double idealHeatCapacityRatio, ReliefPhase phase) {
    this.specificHeatRatio = specificHeatRatio;
    this.molarMassKgPerMol = molarMassKgPerMol;
    this.compressibility = compressibility;
    this.densityKgPerM3 = densityKgPerM3;
    this.temperatureK = temperatureK;
    this.idealHeatCapacityRatio = idealHeatCapacityRatio;
    this.phase = phase;
  }

  /**
   * Evaluates the relieving-fluid properties by flashing a clone of the supplied fluid at the given pressure and
   * temperature. Any failure falls back to documented light-hydrocarbon defaults and records a warning.
   *
   * @param fluid the NeqSim fluid to evaluate; not null
   * @param pressureBara the relieving pressure in bara; must be positive
   * @param temperatureK the relieving temperature in K; must be positive
   * @param warnings list to which warning messages are appended; not null
   * @return an immutable {@link ReliefFluidState}
   */
  static ReliefFluidState evaluate(SystemInterface fluid, double pressureBara, double temperatureK,
      List<String> warnings) {
    double k = 1.3;
    double mm = 0.020;
    double z = 1.0;
    double rho = 10.0;
    double idealRatio = 1.3;
    ReliefPhase phase = ReliefPhase.VAPOUR;
    try {
      SystemInterface state = fluid.clone();
      state.setPressure(pressureBara, "bara");
      state.setTemperature(temperatureK);
      new ThermodynamicOperations(state).TPflash();
      state.initProperties();

      phase = classifyPhase(state);
      idealRatio = idealHeatCapacityRatio(state);

      double kappa = state.getKappa();
      if (!Double.isNaN(kappa) && kappa > 1.0) {
        k = kappa;
      } else if (phase == ReliefPhase.VAPOUR) {
        warnings.add("Fluid Cp/Cv non-physical at relief conditions; using default specific-heat ratio 1.3");
      }

      double molar = state.getMolarMass("kg/mol");
      if (!Double.isNaN(molar) && molar > 0.0) {
        mm = molar;
      } else {
        warnings.add("Fluid molar mass non-physical; using default 0.020 kg/mol");
      }

      try {
        double zz = state.getZ();
        if (!Double.isNaN(zz) && zz > 0.0) {
          z = zz;
        }
      } catch (Exception ex) {
        warnings.add("Failed to read compressibility factor (" + ex.getMessage() + "); using Z = 1.0");
      }

      try {
        double density = state.getDensity("kg/m3");
        if (!Double.isNaN(density) && density > 0.0) {
          rho = density;
        }
      } catch (Exception ex) {
        warnings.add("Failed to read density (" + ex.getMessage() + "); using 10 kg/m3");
      }
    } catch (Exception ex) {
      warnings.add("Relief-fluid flash failed (" + ex.getMessage() + "); using default vapour properties");
    }
    return new ReliefFluidState(k, mm, z, rho, temperatureK, idealRatio, phase);
  }

  /**
   * Calculates the ratio of heat capacities of the fluid as an ideal gas, Cp0 / (Cp0 - R). The pressure has no effect
   * on it, unlike on the real gas ratio, which is much higher in a dense gas.
   *
   * @param state fluid at the wanted temperature
   * @return ideal gas ratio of heat capacities (dimensionless)
   */
  static double idealHeatCapacityRatio(SystemInterface state) {
    double heatCapacity = 0.0;
    for (int i = 0; i < state.getNumberOfComponents(); i++) {
      heatCapacity += state.getPhase(0).getComponent(i).getz()
          * state.getPhase(0).getComponent(i).getCp0(state.getTemperature());
    }
    double ratio = heatCapacity / (heatCapacity - NozzleFlow.R_GAS);
    return Double.isFinite(ratio) && ratio > 1.0 ? ratio : 1.3;
  }

  /**
   * Tells if the ideal gas nozzle formula is not good enough, because the fluid has liquid or is a dense gas.
   *
   * @return true when the flow must be found from the real fluid
   */
  boolean needsRealFluidFlow() {
    return phase != ReliefPhase.VAPOUR || compressibility < DENSE_GAS_COMPRESSIBILITY;
  }

  /**
   * Classifies the phase of a flashed fluid state into vapour, liquid or two-phase. Oil and water without gas is a
   * liquid.
   *
   * @param state the flashed NeqSim fluid state; not null
   * @return the {@link ReliefPhase} classification
   */
  private static ReliefPhase classifyPhase(SystemInterface state) {
    if (!state.hasPhaseType("gas")) {
      return ReliefPhase.LIQUID;
    }
    return state.getNumberOfPhases() > 1 ? ReliefPhase.TWO_PHASE : ReliefPhase.VAPOUR;
  }
}

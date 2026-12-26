package neqsim.process.safety.settleout;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.unit.PressureUnit;
import neqsim.util.unit.TemperatureUnit;

/**
 * Compressor settle-out (and general gas-volume equalisation) pressure screening.
 *
 * <p>
 * Implements the HAZOP "More Pressure" deviation that follows a compressor trip. When a compressor stops, the gas held
 * on the low-pressure (suction) side and the gas held on the high-pressure (discharge) side equalise through the
 * machine and across non-tight check valves to a single intermediate <b>settle-out pressure</b>. Because the discharge
 * inventory is at a much higher pressure than the suction casing and suction-side piping/coolers were designed for, the
 * settle-out pressure can exceed the suction-system design pressure and challenge its relief protection.
 * </p>
 *
 * <p>
 * The analysis treats each connected gas volume as a compartment of fixed volume at a known pressure and temperature.
 * The molar inventory of every compartment is summed (conserved), and the common state that fills the combined volume
 * with the total inventory is computed. The settle-out temperature comes from one of these, in this order:
 * </p>
 * <ol>
 * <li>The value given with {@link #setSettleOutTemperature(double, String)}.</li>
 * <li>With a gas from {@link #setGas(SystemInterface)}: the energy balance. The gas has the same internal energy before
 * and after, without heat from the steel. The high-pressure gas expands and becomes colder, which an average of the
 * temperatures does not show.</li>
 * <li>Without a gas: the mole-weighted average of the start temperatures. This is the energy balance of an ideal gas
 * with constant heat capacity.</li>
 * </ol>
 *
 * <p>
 * The energy balance gives the lowest temperature and pressure of the mixed gas. The steel and the surroundings then
 * heat the gas, and the pressure rises. The rating is therefore compared with a second, higher pressure: the same
 * amount of gas at the mole-weighted average of the start temperatures, or at the temperature from
 * {@link #setWarmUpTemperature(double, String)} when that is higher.
 * </p>
 *
 * <p>
 * This is a screening calculation. It assumes rigid, fully connected gas volumes with the same composition, no liquid
 * hold-up at the start, and equilibrium at a single settle-out temperature. It does not model the equalisation
 * transient, heat exchange with the surroundings, or check-valve leak paths. Gas can locally be colder than the
 * settle-out temperature.
 * </p>
 *
 * <p>
 * <b>References:</b>
 * <ul>
 * <li>API STD 521 — Pressure-relieving and Depressuring Systems (settle-out / blocked-in gas)</li>
 * <li>API STD 617 — Axial and Centrifugal Compressors (settle-out pressure basis)</li>
 * <li>GPSA Engineering Data Book — compressor settle-out pressure</li>
 * <li>IEC 61882 — HAZOP "More Pressure" deviation</li>
 * </ul>
 *
 * @author ESOL
 * @version 1.0
 */
public class SettleOutPressureAnalyzer implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final Logger logger = LogManager.getLogger(SettleOutPressureAnalyzer.class);

  /** Universal gas constant in J/(mol·K). */
  private static final double R_GAS = 8.314462618;
  /** NeqSim volume units in one cubic metre. */
  private static final double VOLUME_UNITS_PER_M3 = 1.0e5;
  /** Largest accepted change in pressure between two iterations in bar. */
  private static final double PRESSURE_TOLERANCE_BAR = 1.0e-4;
  /** Largest number of pressure iterations at a given temperature. */
  private static final int MAX_PRESSURE_ITERATIONS = 100;

  private final List<Compartment> compartments = new ArrayList<Compartment>();
  private SystemInterface gas;
  private double settleOutTemperatureK = Double.NaN;
  private double warmUpTemperatureK = Double.NaN;
  private double protectedRatingBara = 0.0;
  private boolean ratingProvided = false;

  /**
   * Adds a connected gas volume (compartment) to the settle-out balance.
   *
   * @param name compartment label, for example "suction" or "discharge"
   * @param volume internal gas volume value in the supplied unit; must be positive
   * @param volumeUnit volume unit, supported values are "m3" and "litre"
   * @param pressure pressure value in the supplied unit; must be positive
   * @param pressureUnit pressure unit supported by {@link PressureUnit}, for example bara or barg
   * @param temperature temperature value in the supplied unit
   * @param temperatureUnit temperature unit supported by {@link TemperatureUnit}, for example K or C
   * @return this analyzer for chaining
   * @throws IllegalArgumentException if the volume, pressure, or temperature is non-physical
   */
  public SettleOutPressureAnalyzer addVolume(String name, double volume, String volumeUnit, double pressure,
      String pressureUnit, double temperature, String temperatureUnit) {
    double volumeM3 = toCubicMetre(volume, volumeUnit);
    double pressureBara = new PressureUnit(pressure, pressureUnit).getValue("bara");
    double temperatureK = new TemperatureUnit(temperature, temperatureUnit).getValue("K");
    if (!Double.isFinite(volumeM3) || volumeM3 <= 0.0) {
      throw new IllegalArgumentException("compartment volume must be positive");
    }
    if (!Double.isFinite(pressureBara) || !Double.isFinite(temperatureK) || pressureBara <= 0.0
        || temperatureK <= 0.0) {
      throw new IllegalArgumentException("compartment pressure and temperature must be positive absolute values");
    }
    compartments.add(new Compartment(name, volumeM3, pressureBara, temperatureK));
    return this;
  }

  /**
   * Sets an optional real-gas {@link SystemInterface} used for the amount of gas in each compartment and for the energy
   * balance that gives the settle-out condition. When not supplied an ideal-gas basis is used.
   *
   * @param gas a NeqSim fluid with components and a mixing rule already configured; may be null for ideal gas
   * @return this analyzer for chaining
   */
  public SettleOutPressureAnalyzer setGas(SystemInterface gas) {
    this.gas = gas;
    return this;
  }

  /**
   * Sets the settle-out temperature. When not supplied, the energy balance gives the temperature if there is a gas from
   * {@link #setGas(SystemInterface)}. Without a gas, the mole-weighted average of the compartment temperatures is used.
   *
   * @param temperature temperature value in the supplied unit
   * @param temperatureUnit temperature unit supported by {@link TemperatureUnit}, for example K or C
   * @return this analyzer for chaining
   * @throws IllegalArgumentException if the temperature is non-physical
   */
  public SettleOutPressureAnalyzer setSettleOutTemperature(double temperature, String temperatureUnit) {
    double temperatureK = new TemperatureUnit(temperature, temperatureUnit).getValue("K");
    if (!Double.isFinite(temperatureK) || temperatureK <= 0.0) {
      throw new IllegalArgumentException("settle-out temperature must be a positive absolute value");
    }
    this.settleOutTemperatureK = temperatureK;
    return this;
  }

  /**
   * Sets a temperature that the gas can reach after the trip, when the steel and the surroundings have heated it. The
   * rating is compared with the pressure at this temperature. A value below the temperature that is used without this
   * call has no effect, so the check never becomes less strict.
   *
   * @param temperature temperature value in the supplied unit
   * @param temperatureUnit temperature unit supported by {@link TemperatureUnit}, for example K or C
   * @return this analyzer for chaining
   * @throws IllegalArgumentException if the temperature is not a positive absolute value
   */
  public SettleOutPressureAnalyzer setWarmUpTemperature(double temperature, String temperatureUnit) {
    double temperatureK = new TemperatureUnit(temperature, temperatureUnit).getValue("K");
    if (!Double.isFinite(temperatureK) || temperatureK <= 0.0) {
      throw new IllegalArgumentException("warm-up temperature must be a positive absolute value");
    }
    this.warmUpTemperatureK = temperatureK;
    return this;
  }

  /**
   * Sets the design / relief set pressure of the protected (low-pressure) system that the settle-out pressure could
   * over-pressure, for the screening verdict.
   *
   * @param pressure protected-system rating value in the supplied unit; must be positive
   * @param pressureUnit pressure unit supported by {@link PressureUnit}
   * @return this analyzer for chaining
   * @throws IllegalArgumentException if the pressure is not finite and positive
   */
  public SettleOutPressureAnalyzer setProtectedPressureRating(double pressure, String pressureUnit) {
    double bara = new PressureUnit(pressure, pressureUnit).getValue("bara");
    if (!Double.isFinite(bara) || bara <= 0.0) {
      throw new IllegalArgumentException("protected-system pressure rating must be positive");
    }
    this.protectedRatingBara = bara;
    this.ratingProvided = true;
    return this;
  }

  /**
   * Runs the settle-out balance and evaluates the screening verdict.
   *
   * @return the settle-out pressure result
   * @throws IllegalStateException if fewer than two compartments were supplied or no valid pressure was found
   */
  public SettleOutPressureResult analyze() {
    if (compartments.size() < 2) {
      throw new IllegalStateException("at least two connected gas volumes are required for a settle-out balance");
    }
    List<String> warnings = new ArrayList<String>();

    double totalMoles = 0.0;
    double moleWeightedT = 0.0;
    double totalVolumeM3 = 0.0;
    for (Compartment c : compartments) {
      c.zFactor = compressibility(c.pressureBara, c.temperatureK, warnings);
      c.moles = c.pressureBara * 1.0e5 * c.volumeM3 / (c.zFactor * R_GAS * c.temperatureK);
      totalMoles += c.moles;
      moleWeightedT += c.moles * c.temperatureK;
      totalVolumeM3 += c.volumeM3;
    }

    double averageT = moleWeightedT / totalMoles;
    CommonState settled;
    SettleOutTemperatureBasis basis;
    double warmT;
    if (!Double.isNaN(settleOutTemperatureK)) {
      settled = stateAtTemperature(settleOutTemperatureK, totalMoles, totalVolumeM3, warnings);
      basis = SettleOutTemperatureBasis.SPECIFIED;
      warmT = settleOutTemperatureK;
    } else {
      settled = energyBalance(averageT, totalMoles, totalVolumeM3, warnings);
      basis = settled != null ? SettleOutTemperatureBasis.ENERGY_BALANCE
          : SettleOutTemperatureBasis.MOLE_WEIGHTED_AVERAGE;
      if (settled == null) {
        settled = stateAtTemperature(averageT, totalMoles, totalVolumeM3, warnings);
      }
      warmT = averageT;
    }
    if (settled.numberOfPhases > 1) {
      warnings.add("There is liquid at the settle-out condition (" + settled.numberOfPhases
          + " phases). Check where it collects, and that the compressor is drained before restart.");
    }

    // At a fixed volume, warmer gas has a higher pressure. The rating check must use the warmest condition.
    if (warmUpTemperatureK > warmT) {
      warmT = warmUpTemperatureK;
    }
    CommonState warm = settled;
    if (warmT > settled.temperatureK) {
      CommonState heated = stateAtTemperature(warmT, totalMoles, totalVolumeM3, warnings);
      if (heated.pressureBara > settled.pressureBara) {
        warm = heated;
      }
    }

    double maxCompartmentPressure = 0.0;
    double minCompartmentPressure = Double.MAX_VALUE;
    for (Compartment c : compartments) {
      maxCompartmentPressure = Math.max(maxCompartmentPressure, c.pressureBara);
      minCompartmentPressure = Math.min(minCompartmentPressure, c.pressureBara);
    }

    if (!ratingProvided) {
      warnings.add("No protected-system pressure rating supplied; provide setProtectedPressureRating for a verdict on "
          + "whether settle-out over-pressures the low-pressure system.");
    }

    double marginToRatingBar = ratingProvided ? protectedRatingBara - warm.pressureBara : Double.NaN;
    boolean exceedsRating = ratingProvided && warm.pressureBara > protectedRatingBara;
    SettleOutVerdict verdict;
    if (!ratingProvided) {
      verdict = SettleOutVerdict.NO_RATING;
    } else if (exceedsRating) {
      verdict = SettleOutVerdict.EXCEEDS_RATING;
    } else {
      verdict = SettleOutVerdict.WITHIN_RATING;
    }

    if (verdict == SettleOutVerdict.EXCEEDS_RATING) {
      warnings.add("Settle-out pressure exceeds the protected-system rating; confirm suction-side relief is sized for "
          + "the settle-out (blocked-in) case or provide an automatic blowdown.");
    }

    List<SettleOutPressureResult.CompartmentResult> breakdown = new ArrayList<SettleOutPressureResult.CompartmentResult>();
    for (Compartment c : compartments) {
      breakdown.add(new SettleOutPressureResult.CompartmentResult(c.name, c.volumeM3, c.pressureBara, c.temperatureK,
          c.zFactor, c.moles));
    }

    return new SettleOutPressureResult(settled.pressureBara, settled.temperatureK, settled.zFactor, totalMoles,
        totalVolumeM3, maxCompartmentPressure, minCompartmentPressure, protectedRatingBara, ratingProvided,
        marginToRatingBar, exceedsRating, verdict, breakdown, warnings, warm.pressureBara, warm.temperatureK, basis,
        settled.numberOfPhases);
  }

  /**
   * Finds the common state with the same amount of gas, the same volume and the same internal energy as the
   * compartments had before they were connected.
   *
   * <p>
   * The volume and the internal energy of the mixed gas are known, so a flash at constant volume and internal energy
   * gives its temperature and pressure directly, also when liquid is formed.
   * </p>
   *
   * @param guessTemperatureK start temperature for the flash in K
   * @param totalMoles total moles in mol
   * @param totalVolumeM3 total volume in m3
   * @param warnings gets a message when the energy balance can not be solved
   * @return the common state, or null when there is no gas or the energy balance can not be solved
   */
  private CommonState energyBalance(double guessTemperatureK, double totalMoles, double totalVolumeM3,
      List<String> warnings) {
    if (gas == null) {
      return null;
    }
    try {
      double totalEnergyJ = 0.0;
      for (Compartment c : compartments) {
        SystemInterface state = flash(c.pressureBara, c.temperatureK);
        state.init(2);
        totalEnergyJ += c.moles * state.getInternalEnergy() / state.getTotalNumberOfMoles();
      }

      SystemInterface mixed = flash(ideal(totalMoles, 1.0, guessTemperatureK, totalVolumeM3), guessTemperatureK);
      double scale = mixed.getTotalNumberOfMoles() / totalMoles;
      double volume = totalVolumeM3 * scale;
      double energy = totalEnergyJ * scale;
      new ThermodynamicOperations(mixed).VUflash(volume, energy, "m3", "J");
      mixed.init(2);
      checkClosure(mixed, volume, energy);
      double z = mixed.getPressure() * 1.0e5 * totalVolumeM3 / (totalMoles * R_GAS * mixed.getTemperature());
      return new CommonState(mixed.getPressure(), mixed.getTemperature(), z, mixed.getNumberOfPhases());
    } catch (RuntimeException ex) {
      warnings.add("The settle-out energy balance could not be solved (" + ex.getMessage()
          + "). The average of the start temperatures is used. It can be tens of degrees too high when the pressure "
          + "ratio is large, so do not use it as lowest temperature.");
      logger.warn("Settle-out energy balance failed", ex);
      return null;
    }
  }

  /**
   * Checks that a flash at constant volume and internal energy returned the asked state.
   *
   * @param state fluid after the flash
   * @param volumeM3 asked volume in m3
   * @param energyJ asked internal energy in J
   * @throws IllegalStateException if the volume or the energy is not the asked one
   */
  private static void checkClosure(SystemInterface state, double volumeM3, double energyJ) {
    double volumeError = Math.abs(state.getVolume() / VOLUME_UNITS_PER_M3 / volumeM3 - 1.0);
    // An error of 1 J/mol is less than 0.05 K for a gas.
    double energyErrorPerMole = Math.abs(state.getInternalEnergy() - energyJ) / state.getTotalNumberOfMoles();
    if (!(volumeError < 1.0e-4) || !(energyErrorPerMole < 1.0)) {
      throw new IllegalStateException(
          "volume is off by the fraction " + volumeError + " and energy by " + energyErrorPerMole + " J/mol");
    }
  }

  /**
   * Finds the pressure of the total amount of gas in the total volume at a known temperature.
   *
   * @param temperatureK temperature in K
   * @param totalMoles total moles in mol
   * @param totalVolumeM3 total volume in m3
   * @param warnings gets a message when the compressibility factor is not available
   * @return the common state
   * @throws IllegalStateException if the pressure does not converge
   */
  private CommonState stateAtTemperature(double temperatureK, double totalMoles, double totalVolumeM3,
      List<String> warnings) {
    double z = 1.0;
    double pressureBara = ideal(totalMoles, z, temperatureK, totalVolumeM3);
    boolean converged = false;
    for (int iteration = 0; iteration < MAX_PRESSURE_ITERATIONS && !converged; iteration++) {
      z = compressibility(pressureBara, temperatureK, warnings);
      double newPressureBara = ideal(totalMoles, z, temperatureK, totalVolumeM3);
      converged = Math.abs(newPressureBara - pressureBara) < PRESSURE_TOLERANCE_BAR;
      pressureBara = newPressureBara;
    }
    if (!converged) {
      throw new IllegalStateException(
          String.format("The settle-out pressure at %.1f K did not converge.", temperatureK));
    }
    int numberOfPhases = gas == null ? 1 : flash(pressureBara, temperatureK).getNumberOfPhases();
    return new CommonState(pressureBara, temperatureK, z, numberOfPhases);
  }

  /**
   * Flashes a copy of the gas.
   *
   * @param pressureBara pressure in bara
   * @param temperatureK temperature in K
   * @return a new fluid at equilibrium
   */
  private SystemInterface flash(double pressureBara, double temperatureK) {
    SystemInterface state = gas.clone();
    state.setPressure(pressureBara, "bara");
    state.setTemperature(temperatureK);
    new ThermodynamicOperations(state).TPflash();
    return state;
  }

  /**
   * Computes the ideal real-gas pressure that fills a volume with a fixed molar inventory at a temperature.
   *
   * @param moles total moles in mol
   * @param z compressibility factor (dimensionless)
   * @param temperatureK temperature in K
   * @param volumeM3 total volume in m3
   * @return pressure in bara
   */
  private double ideal(double moles, double z, double temperatureK, double volumeM3) {
    return moles * z * R_GAS * temperatureK / volumeM3 / 1.0e5;
  }

  /**
   * Returns the compressibility factor {@code Z} at a state, using the optional NeqSim gas when available and falling
   * back to ideal gas otherwise.
   *
   * @param pressureBara pressure in bara
   * @param temperatureK temperature in K
   * @param warnings warning sink for flash failures
   * @return compressibility factor; 1.0 when no gas is supplied or the flash fails
   */
  private double compressibility(double pressureBara, double temperatureK, List<String> warnings) {
    if (gas == null) {
      return 1.0;
    }
    try {
      SystemInterface state = flash(pressureBara, temperatureK);
      state.init(1);
      double z = state.getZ();
      if (z <= 0.0 || !Double.isFinite(z)) {
        warnings.add("Z is not valid at " + String.format("%.2f", pressureBara) + " bara; ideal gas assumed.");
        return 1.0;
      }
      return z;
    } catch (Exception ex) {
      warnings.add("Z evaluation failed at " + String.format("%.2f", pressureBara) + " bara; ideal gas assumed ("
          + ex.getMessage() + ").");
      logger.warn("Z evaluation failed during settle-out at {} bara: {}", pressureBara, ex.getMessage());
      return 1.0;
    }
  }

  /**
   * Converts a volume to cubic metres.
   *
   * @param value volume value
   * @param unit volume unit, supported values are "m3" and "litre"
   * @return volume in m3
   * @throws IllegalArgumentException if the unit is unsupported
   */
  private double toCubicMetre(double value, String unit) {
    if (unit == null) {
      throw new IllegalArgumentException("volume unit must not be null");
    }
    String u = unit.trim().toLowerCase();
    if (u.equals("m3") || u.equals("m^3") || u.equals("m3a")) {
      return value;
    }
    if (u.equals("litre") || u.equals("liter") || u.equals("l")) {
      return value / 1000.0;
    }
    throw new IllegalArgumentException("unsupported volume unit: " + unit);
  }

  /**
   * Verdict of a settle-out pressure screening.
   */
  public enum SettleOutVerdict {
    /** No protected-system rating supplied; verdict not determined. */
    NO_RATING,
    /** Settle-out pressure stays at or below the protected-system rating, also after warming. */
    WITHIN_RATING,
    /** Settle-out pressure exceeds the protected-system rating, right after the trip or after warming. */
    EXCEEDS_RATING
  }

  /**
   * Where the settle-out temperature comes from.
   */
  public enum SettleOutTemperatureBasis {
    /** Same internal energy before and after, without heat from the steel. */
    ENERGY_BALANCE,
    /** Mole-weighted average of the start temperatures. Used without a gas, or when the energy balance fails. */
    MOLE_WEIGHTED_AVERAGE,
    /** Given by the user. */
    SPECIFIED
  }

  /**
   * Common state of the connected volumes.
   */
  private static final class CommonState {
    private final double pressureBara;
    private final double temperatureK;
    private final double zFactor;
    private final int numberOfPhases;

    /**
     * Creates a state.
     *
     * @param pressureBara pressure in bara
     * @param temperatureK temperature in K
     * @param zFactor compressibility factor
     * @param numberOfPhases number of phases
     */
    private CommonState(double pressureBara, double temperatureK, double zFactor, int numberOfPhases) {
      if (!Double.isFinite(pressureBara) || pressureBara <= 0.0 || !Double.isFinite(temperatureK) || temperatureK <= 0.0
          || !Double.isFinite(zFactor) || zFactor <= 0.0) {
        throw new IllegalStateException(
            "Settle-out pressure, temperature and compressibility must be finite and positive");
      }
      this.pressureBara = pressureBara;
      this.temperatureK = temperatureK;
      this.zFactor = zFactor;
      this.numberOfPhases = numberOfPhases;
    }
  }

  /**
   * Mutable working record for one connected gas volume.
   */
  private static final class Compartment implements Serializable {
    private static final long serialVersionUID = 1L;
    private final String name;
    private final double volumeM3;
    private final double pressureBara;
    private final double temperatureK;
    private double zFactor = 1.0;
    private double moles = 0.0;

    private Compartment(String name, double volumeM3, double pressureBara, double temperatureK) {
      this.name = name;
      this.volumeM3 = volumeM3;
      this.pressureBara = pressureBara;
      this.temperatureK = temperatureK;
    }
  }
}

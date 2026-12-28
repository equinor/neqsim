package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.google.gson.JsonObject;
import neqsim.process.equipment.reservoir.SimpleReservoir;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Reads how much gas, oil and water a reservoir tank holds from the runReservoir input.
 *
 * <p>
 * The tank needs the volume of each phase in the reservoir. The user can give that volume, or the volume in place at
 * standard conditions, which is the number that a field study normally has. For a volume in place, a small trial tank
 * with only that phase shows how much one m3 in the reservoir holds. The amount is proportional to the volume, so one
 * trial is enough.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class ReservoirVolumes {
  /** Gas volume in m3 when the input has no volume at all. */
  static final double DEFAULT_GAS_VOLUME_M3 = 1.0e9;

  /** Volume of the trial tank in m3. The size does not change the result. */
  private static final double TRIAL_VOLUME_M3 = 1.0e6;

  /** The fields that can give the volume of one phase. */
  private enum Phase {
    /** Gas in the reservoir. */
    GAS("gas", "gasVolume_m3", "gasVolume_Sm3", "gasInPlace_GSm3", "GSm3"),
    /** Oil in the reservoir. */
    OIL("oil", "oilVolume_m3", "oilVolume_Sm3", "oilInPlace_MSm3", "MSm3"),
    /** Water in the reservoir. It has no field at standard conditions. */
    WATER("aqueous", "waterVolume_m3", "waterVolume_Sm3", null, null);

    /** Phase name in the tank. */
    private final String tankName;
    /** Field for the volume in the reservoir. */
    private final String reservoirField;
    /** Old field for the volume in the reservoir. Its name wrongly says standard m3. */
    private final String legacyField;
    /** Field for the volume at standard conditions, or null. */
    private final String inPlaceField;
    /** Unit of the volume at standard conditions, or null. */
    private final String inPlaceUnit;

    /**
     * Creates a phase.
     *
     * @param tankName phase name in the tank
     * @param reservoirField field for the volume in the reservoir
     * @param legacyField old field for the volume in the reservoir
     * @param inPlaceField field for the volume at standard conditions, or null
     * @param inPlaceUnit unit of that volume, or null
     */
    Phase(String tankName, String reservoirField, String legacyField, String inPlaceField, String inPlaceUnit) {
      this.tankName = tankName;
      this.reservoirField = reservoirField;
      this.legacyField = legacyField;
      this.inPlaceField = inPlaceField;
      this.inPlaceUnit = inPlaceUnit;
    }

    /**
     * Finds the field that the input uses for this phase.
     *
     * @param input the reservoir input
     * @return name of the field, or null when the input has no volume for this phase
     * @throws IllegalArgumentException if the input has more than one
     */
    private String fieldIn(JsonObject input) {
      List<String> given = new ArrayList<>();
      for (String field : new String[] {reservoirField, legacyField, inPlaceField}) {
        if (field != null && input.has(field)) {
          given.add(field);
        }
      }
      if (given.size() > 1) {
        throw new IllegalArgumentException("Give only one of " + String.join(" and ", given));
      }
      return given.isEmpty() ? null : given.get(0);
    }

    /**
     * Reads the volume in place at standard conditions.
     *
     * @param tank reservoir tank
     * @return volume in the unit of the field for this phase, NaN when the tank gives no such phase
     */
    private double inPlace(SimpleReservoir tank) {
      return this == GAS ? tank.getGasInPlace(inPlaceUnit) : tank.getOilInPlace(inPlaceUnit);
    }
  }

  /** Name of the input field for each phase in the input. */
  private final Map<Phase, String> fields = new LinkedHashMap<>();
  /** Volume in the reservoir for each phase in the input, m3. */
  private final Map<Phase, Double> volumes = new LinkedHashMap<>();

  /**
   * Reads the volumes.
   *
   * @param input the reservoir input
   * @param fluid reservoir fluid at the initial temperature and pressure. It is not changed
   * @param correctedVolume true when the tank uses mass divided by density
   * @throws IllegalArgumentException if a value can not be used, or a phase has more than one value
   */
  ReservoirVolumes(JsonObject input, SystemInterface fluid, boolean correctedVolume) {
    for (Phase phase : Phase.values()) {
      String field = phase.fieldIn(input);
      if (field != null) {
        double value = readNumber(input, field);
        fields.put(phase, field);
        volumes.put(phase,
            field.equals(phase.inPlaceField) ? toReservoirVolume(phase, value, fluid, correctedVolume) : value);
      }
    }
  }

  /**
   * Reads one volume.
   *
   * @param input the reservoir input
   * @param field name of the field
   * @return the value
   * @throws IllegalArgumentException if the value is not a finite number of zero or higher
   */
  private static double readNumber(JsonObject input, String field) {
    double value;
    try {
      value = input.get(field).getAsDouble();
    } catch (RuntimeException e) {
      throw new IllegalArgumentException(field + " must be a number, not " + input.get(field), e);
    }
    if (!(value >= 0.0) || Double.isInfinite(value)) {
      throw new IllegalArgumentException(field + " must be a finite number of zero or higher, not " + value);
    }
    return value;
  }

  /**
   * Converts a volume in place at standard conditions to the volume of the phase in the reservoir.
   *
   * @param phase phase in the reservoir
   * @param inPlace volume at standard conditions, in the unit of the field
   * @param fluid reservoir fluid at the initial temperature and pressure
   * @param correctedVolume true when the tank uses mass divided by density
   * @return volume in the reservoir, m3
   * @throws IllegalArgumentException if the reservoir does not have the phase
   */
  private static double toReservoirVolume(Phase phase, double inPlace, SystemInterface fluid, boolean correctedVolume) {
    if (inPlace == 0.0) {
      return 0.0;
    }
    SystemInterface trialFluid = fluid.clone();
    new ThermodynamicOperations(trialFluid).TPflash();
    if (!trialFluid.hasPhaseType(phase.tankName)) {
      throw new IllegalArgumentException(String.format(Locale.ROOT,
          "%s can not be used, because the fluid has no %s phase at %.1f bara and %.1f C. %s", phase.inPlaceField,
          phase.tankName, fluid.getPressure("bara"), fluid.getTemperature("C"),
          phase == Phase.GAS ? "Gas that is dissolved in the oil comes with oilInPlace_MSm3"
              : "Condensate in the gas comes with gasInPlace_GSm3"));
    }
    SimpleReservoir trial = new SimpleReservoir("Trial tank");
    trial.setUseCorrectedVolume(correctedVolume);
    trial.setReservoirFluid(trialFluid, phase == Phase.GAS ? TRIAL_VOLUME_M3 : 0.0,
        phase == Phase.OIL ? TRIAL_VOLUME_M3 : 0.0, 0.0);
    double trialInPlace = phase.inPlace(trial);
    if (!(trialInPlace > 0.0) || Double.isInfinite(trialInPlace)) {
      throw new IllegalArgumentException(phase.inPlaceField + " can not be used, because the " + phase.tankName
          + " in the reservoir gives no " + phase.tankName + " at 15 C and 1.01325 bara");
    }
    return TRIAL_VOLUME_M3 * inPlace / trialInPlace;
  }

  /**
   * Tells if the input has no volume at all. The tank then gets a default gas volume.
   *
   * @return true when no field is given
   */
  boolean isDefault() {
    return fields.isEmpty();
  }

  /**
   * Gets the gas volume for the tank.
   *
   * @return volume in the reservoir, m3
   */
  double getGas() {
    return isDefault() ? DEFAULT_GAS_VOLUME_M3 : volumes.getOrDefault(Phase.GAS, 0.0);
  }

  /**
   * Gets the oil volume for the tank.
   *
   * @return volume in the reservoir, m3
   */
  double getOil() {
    return volumes.getOrDefault(Phase.OIL, 0.0);
  }

  /**
   * Gets the water volume for the tank.
   *
   * @return volume in the reservoir, m3
   */
  double getWater() {
    return volumes.getOrDefault(Phase.WATER, 0.0);
  }

  /**
   * Explains the volumes in the reply.
   *
   * @return one or two sentences
   */
  String describeBasis() {
    boolean inPlace = false;
    for (Map.Entry<Phase, String> field : fields.entrySet()) {
      inPlace |= field.getValue().equals(field.getKey().inPlaceField);
    }
    String basis = "Volumes in m3, also in the old *_Sm3 fields, are phase volumes at reservoir conditions.";
    if (inPlace) {
      basis += " gasInPlace_GSm3 in the input is the reservoir gas phase and oilInPlace_MSm3 the reservoir oil phase,"
          + " at 15 C and 1.01325 bara. The reply also counts gas dissolved in the oil and condensate in the gas.";
    }
    return basis;
  }

  /**
   * Tells the user where the tank differs from the input, or can differ from what the user meant.
   *
   * @param reservoir reservoir with its initial fluid
   * @return warnings, empty when there is nothing to check
   */
  List<String> createWarnings(SimpleReservoir reservoir) {
    List<String> warnings = new ArrayList<>();
    if (isDefault()) {
      warnings.add("No volume is given, so the default of " + DEFAULT_GAS_VOLUME_M3 + " m3 gas in the reservoir is"
          + " used. Give gasInPlace_GSm3 or oilInPlace_MSm3 at standard conditions, or gasVolume_m3, oilVolume_m3 or"
          + " waterVolume_m3 in the reservoir.");
    }
    Map<String, Double> unusedVolumes = reservoir.getUnusedInitialVolumes();
    SystemInterface fluid = reservoir.getReservoirFluid();
    for (Map.Entry<Phase, String> entry : fields.entrySet()) {
      Phase phase = entry.getKey();
      String field = entry.getValue();
      double volume = volumes.get(phase);
      if (unusedVolumes.containsKey(phase.tankName)) {
        warnings.add(String.format(Locale.ROOT,
            "%s of %.4g m3 is not used, because the fluid has no %s phase at %.1f bara and %.1f C", field, volume,
            phase.tankName, fluid.getPressure("bara"), fluid.getTemperature("C")));
      } else if (volume > 0.0 && field.equals(phase.legacyField) && phase.inPlaceField != null) {
        warnings.add(String.format(Locale.ROOT,
            "%s is read as m3 in the reservoir, not as standard m3. With %.4g m3 the reservoir holds %.4g %s of %s."
                + " Use %s to give the volume at standard conditions, or %s for m3 in the reservoir",
            field, volume, zeroIfAbsent(phase.inPlace(reservoir)), phase.inPlaceUnit, phase.tankName,
            phase.inPlaceField, phase.reservoirField));
      }
    }
    return warnings;
  }

  /**
   * Gives zero for a phase that the fluid does not have at standard conditions. {@link SimpleReservoir} gives NaN then.
   *
   * @param inPlace volume in place
   * @return the same value, or zero for NaN
   */
  static double zeroIfAbsent(double inPlace) {
    return Double.isNaN(inPlace) ? 0.0 : inPlace;
  }
}

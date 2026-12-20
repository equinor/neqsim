package neqsim.process.equipment.stream;

import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.StateOfMatter;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.tracer.AqueousTracerState;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Immutable aqueous-tracer concentrations with explicit carrier and reference-volume bases.
 *
 * <p>
 * The molecular EOS carrier excludes passive tracer mass. Aqueous concentration is mg tracer per kg of free aqueous EOS
 * carrier, not a new electrolyte or density model. Dry residue is retained when free water disappears; its aqueous
 * concentration is undefined. PTB means lb tracer per 1000 US petroleum barrels of non-aqueous liquid at the caller's
 * stated reference temperature/pressure. No reference state or stock-tank stabilization model is silently assumed.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class AqueousTracerReport implements Serializable {
  private static final long serialVersionUID = 1000L;
  private static final double KG_PER_POUND = 0.45359237;
  private static final double M3_PER_BARREL = 0.158987294928;
  private final String streamName;
  private final AqueousTracerState tracers;
  private final double carrierKgPerSecond;
  private final double aqueousKgPerSecond;
  private final double nonAqueousLiquidKgPerSecond;
  private final Double referenceTemperatureK;
  private final Double referencePressurePa;
  private final Double referenceLiquidM3PerSecond;

  /**
   * Samples the actual stream and an optional independently flashed reference-liquid volume.
   *
   * @param stream solved stream
   * @param temperatureK optional caller-selected reference temperature
   * @param pressurePa optional caller-selected reference pressure
   */
  private AqueousTracerReport(StreamInterface stream, Double temperatureK, Double pressurePa) {
    if (stream == null || stream.getFluid() == null) {
      throw new IllegalArgumentException("A solved stream with a fluid is required");
    }
    SystemInterface fluid = stream.getFluid();
    streamName = stream.getName();
    tracers = fluid.getAqueousTracerState();
    carrierKgPerSecond = validMass(fluid.getFlowRate("kg/sec"));
    double aqueous = 0.0;
    double otherLiquid = 0.0;
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      PhaseInterface material = fluid.getPhase(phase);
      if (material.getType() == PhaseType.AQUEOUS) {
        aqueous += validMass(material.getMass());
      } else if (StateOfMatter.isLiquid(material.getType())) {
        otherLiquid += validMass(material.getMass());
      }
    }
    aqueousKgPerSecond = validMass(aqueous);
    nonAqueousLiquidKgPerSecond = validMass(otherLiquid);
    referenceTemperatureK = temperatureK;
    referencePressurePa = pressurePa;
    if (temperatureK == null) {
      referenceLiquidM3PerSecond = null;
    } else {
      if (!Double.isFinite(temperatureK) || temperatureK <= 0.0 || pressurePa == null || !Double.isFinite(pressurePa)
          || pressurePa <= 0.0) {
        throw new IllegalArgumentException("PTB requires explicit positive finite reference K and Pa");
      }
      SystemInterface reference = fluid.clone();
      reference.setTemperature(temperatureK);
      reference.setPressure(pressurePa, "Pa");
      if (reference.getTotalNumberOfMoles() > 0.0) {
        new ThermodynamicOperations(reference).TPflashForModel();
        reference.initPhysicalProperties();
      }
      double volume = 0.0;
      for (int phase = 0; phase < reference.getNumberOfPhases(); phase++) {
        PhaseInterface material = reference.getPhase(phase);
        if (StateOfMatter.isLiquid(material.getType()) && material.getType() != PhaseType.AQUEOUS
            && material.getMass() > 0.0) {
          double density = material.getPhysicalProperties().getDensity();
          if (!Double.isFinite(density) || density <= 0.0) {
            throw new IllegalStateException("PTB reference liquid requires positive finite density");
          }
          volume += material.getMass() / density;
        }
      }
      referenceLiquidM3PerSecond = validMass(volume);
    }
  }

  /**
   * Captures carrier mass concentrations without assuming a reference state for PTB.
   *
   * @param stream solved native stream
   * @return immutable concentrations; PTB is undefined
   */
  public static AqueousTracerReport capture(StreamInterface stream) {
    return new AqueousTracerReport(stream, null, null);
  }

  /**
   * Captures concentrations and PTB using a clone flashed at an explicit reference state.
   *
   * @param stream solved native stream, never mutated
   * @param temperatureK reference-liquid temperature in K
   * @param pressurePa reference-liquid pressure in Pa
   * @return immutable explicitly based concentrations
   */
  public static AqueousTracerReport capture(StreamInterface stream, double temperatureK, double pressurePa) {
    return new AqueousTracerReport(stream, temperatureK, pressurePa);
  }

  /** @return immutable extensive tracer material on the kg/s stream basis */
  public AqueousTracerState getTracers() {
    return tracers;
  }

  /** @return actual free aqueous EOS carrier flow in kg/s */
  public double getAqueousCarrierKgPerSecond() {
    return aqueousKgPerSecond;
  }

  /** @return FREE_AQUEOUS, DRY_LIQUID_RESIDUE or NO_FREE_LIQUID_RESIDUE */
  public String getDisposition() {
    return aqueousKgPerSecond > 0.0 ? "FREE_AQUEOUS"
        : nonAqueousLiquidKgPerSecond > 0.0 ? "DRY_LIQUID_RESIDUE" : "NO_FREE_LIQUID_RESIDUE";
  }

  /**
   * Reads mg tracer per kg of whole-stream molecular EOS carrier.
   *
   * @param name tracer identity
   * @return concentration, or null at zero carrier flow
   */
  public Double getMgPerKgWholeCarrier(String name) {
    return concentration(tracers.getMassKg(name), carrierKgPerSecond);
  }

  /**
   * Reads salinity on an explicit free aqueous molecular carrier basis.
   *
   * @param name tracer identity
   * @return mg tracer per kg free aqueous carrier, or null when dry
   */
  public Double getMgPerKgAqueousCarrier(String name) {
    return concentration(tracers.getMassKg(name), aqueousKgPerSecond);
  }

  /**
   * Reads dry-product contamination relative to non-aqueous liquid EOS carrier.
   *
   * @param name tracer identity
   * @return mg tracer per kg non-aqueous liquid carrier, or null if no such carrier exists
   */
  public Double getMgPerKgNonAqueousLiquidCarrier(String name) {
    return concentration(tracers.getMassKg(name), nonAqueousLiquidKgPerSecond);
  }

  /**
   * Computes lb tracer per 1000 US petroleum barrels at the explicit reference state.
   *
   * @param name tracer identity
   * @return PTB, or null when no reference was requested or no reference liquid exists
   */
  public Double getPtb(String name) {
    if (referenceLiquidM3PerSecond == null || referenceLiquidM3PerSecond <= 0.0) {
      return null;
    }
    return finiteRatio(tracers.getMassKg(name), referenceLiquidM3PerSecond, 1000.0 * M3_PER_BARREL / KG_PER_POUND);
  }

  /**
   * Returns detached primitive data, including explicit denominator and reference-state labels.
   *
   * @return immutable top-level report; nested values are detached snapshots
   */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("stream", streamName);
    result.put("disposition", getDisposition());
    result.put("model", "PASSIVE_CONSERVATIVE_NONVOLATILE_NO_DENSITY_COUPLING");
    result.put("concentrationBasis", "MG_TRACER_PER_KG_MOLECULAR_EOS_CARRIER_EXCLUDING_TRACER");
    result.put("wholeCarrierKgPerHour", carrierKgPerSecond * 3600.0);
    result.put("aqueousCarrierKgPerHour", aqueousKgPerSecond * 3600.0);
    result.put("nonAqueousLiquidCarrierKgPerHour", nonAqueousLiquidKgPerSecond * 3600.0);
    result.put("ptbBasis", "LB_TRACER_PER_1000_US_PETROLEUM_BARRELS_NON_AQUEOUS_REFERENCE_LIQUID");
    result.put("referenceTemperatureK", referenceTemperatureK);
    result.put("referencePressurePa", referencePressurePa);
    result.put("referenceLiquidM3PerSecond", referenceLiquidM3PerSecond);
    Map<String, Object> rows = new LinkedHashMap<String, Object>();
    for (Map.Entry<String, AqueousTracerState.Amount> entry : tracers.getTracers().entrySet()) {
      Map<String, Object> row = new LinkedHashMap<String, Object>();
      row.put("massFlowKgPerHour", entry.getValue().getMassKg() * 3600.0);
      row.put("sources", entry.getValue().getSources());
      row.put("mgPerKgWholeCarrier", getMgPerKgWholeCarrier(entry.getKey()));
      row.put("mgPerKgAqueousCarrier", getMgPerKgAqueousCarrier(entry.getKey()));
      row.put("mgPerKgNonAqueousLiquidCarrier", getMgPerKgNonAqueousLiquidCarrier(entry.getKey()));
      row.put("ptb", getPtb(entry.getKey()));
      rows.put(entry.getKey(), row);
    }
    result.put("tracers", rows);
    return Collections.unmodifiableMap(result);
  }

  /**
   * Converts explicitly supported mass-flow units to the process fluid's kg/s basis.
   *
   * @param value nonnegative finite mass flow
   * @param unit kg/s, kg/sec, kg/h, kg/hr, g/s, g/hr, mg/s, mg/hr or lb/hr
   * @return mass flow in kg/s
   */
  static double toKgPerSecond(double value, String unit) {
    validMass(value);
    return validMass(value * unitFactor(unit));
  }

  /**
   * Converts native kg/s to an explicitly supported mass-flow unit.
   *
   * @param value nonnegative native mass flow
   * @param unit output mass-flow unit
   * @return finite mass flow in the requested unit
   */
  static double fromKgPerSecond(double value, String unit) {
    return validMass(value / unitFactor(unit));
  }

  /**
   * Resolves mass units without accepting molar or volumetric tracer amounts.
   *
   * @param unit exact supported mass-flow unit
   * @return kg/s represented by one unit
   */
  private static double unitFactor(String unit) {
    if (unit == null) {
      throw new IllegalArgumentException("Tracer mass-flow unit is required");
    }
    switch (unit) {
    case "kg/s":
    case "kg/sec":
      return 1.0;
    case "kg/h":
    case "kg/hr":
      return 1.0 / 3600.0;
    case "g/s":
      return 1e-3;
    case "g/hr":
      return 1e-3 / 3600.0;
    case "mg/s":
      return 1e-6;
    case "mg/hr":
      return 1e-6 / 3600.0;
    case "lb/hr":
      return KG_PER_POUND / 3600.0;
    default:
      throw new IllegalArgumentException("Unsupported aqueous tracer mass-flow unit: " + unit);
    }
  }

  /**
   * Computes concentration only for a defined nonzero carrier denominator.
   *
   * @param mass tracer mass flow
   * @param carrier explicitly named carrier mass flow
   * @return mg/kg, or null at zero carrier
   */
  private static Double concentration(double mass, double carrier) {
    return carrier > 0.0 ? finiteRatio(mass, carrier, 1e6) : null;
  }

  /**
   * Checks the result of a physically defined mass or volume ratio.
   *
   * @param numerator numerator quantity
   * @param denominator positive denominator quantity
   * @param scale reporting-unit conversion
   * @return finite ratio
   */
  private static double finiteRatio(double numerator, double denominator, double scale) {
    return validMass(numerator / denominator * scale);
  }

  /**
   * Rejects invalid physical or reporting quantities instead of emitting NaN or infinity.
   *
   * @param value nonnegative finite quantity
   * @return validated quantity
   */
  private static double validMass(double value) {
    if (!Double.isFinite(value) || value < 0.0) {
      throw new IllegalArgumentException("Tracer quantities must be finite and nonnegative");
    }
    return value;
  }
}

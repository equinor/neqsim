package neqsim.process.fielddevelopment.screening;

import java.util.Locale;
import neqsim.process.fielddevelopment.concept.FieldConcept;
import neqsim.process.fielddevelopment.concept.OilEquivalent;
import neqsim.process.fielddevelopment.concept.ReservoirInput;
import neqsim.process.fielddevelopment.concept.WellsInput;

/**
 * Plateau gas and oil rates of a field concept, on a common basis for screening and for the field development workflow.
 *
 * <p>
 * A concept has one rate per well. It is a gas rate for a gas reservoir and an oil rate for an oil reservoir, although
 * both are given in Sm3/d. This class keeps the two apart: the rate of an oil concept is oil, and its associated gas
 * follows from the gas-oil ratio of the reservoir. Condensate from a gas concept is not included.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class ConceptProduction {
  /** Gas rate assumed for a concept without wells, in Sm3/d. */
  private static final double DEFAULT_GAS_SM3_PER_DAY = 1.0e6;

  /** Gas-oil ratio assumed for an oil concept without a reservoir, in Sm3/Sm3. */
  private static final double DEFAULT_GAS_OIL_RATIO = 100.0;

  /** Volume of one standard cubic foot in Sm3. */
  private static final double SM3_PER_SCF = 0.0283168466;

  /** Produced gas, including associated gas from oil, in Sm3/d. */
  private final double gasSm3PerDay;

  /** Produced oil in Sm3/d. */
  private final double oilSm3PerDay;

  /** True when the well rate is an oil rate, also when that rate is zero. */
  private final boolean oilConcept;

  /**
   * Creates a set of rates.
   *
   * @param gasSm3PerDay gas rate in Sm3/d
   * @param oilSm3PerDay oil rate in Sm3/d
   * @param oilConcept true when the well rate is an oil rate
   */
  private ConceptProduction(double gasSm3PerDay, double oilSm3PerDay, boolean oilConcept) {
    this.gasSm3PerDay = gasSm3PerDay;
    this.oilSm3PerDay = oilSm3PerDay;
    this.oilConcept = oilConcept;
  }

  /**
   * Finds the plateau rates of a concept.
   *
   * @param concept field concept
   * @return gas and oil rates from all producers
   * @throws IllegalArgumentException if the unit of the gas-oil ratio of an oil concept is not known
   */
  public static ConceptProduction of(FieldConcept concept) {
    WellsInput wells = concept.getWells();
    if (wells == null) {
      return new ConceptProduction(DEFAULT_GAS_SM3_PER_DAY, 0.0, false);
    }
    double totalSm3PerDay = wells.getRatePerWellSm3d() * wells.getProducerCount();
    if (hasOilRate(concept.getReservoir(), wells.getRateUnit())) {
      return new ConceptProduction(totalSm3PerDay * getGasOilRatio(concept.getReservoir()), totalSm3PerDay,
          true);
    }
    return new ConceptProduction(totalSm3PerDay, 0.0, false);
  }

  /**
   * Decides if the well rate of a concept is an oil rate.
   *
   * <p>
   * The fluid type decides. A fluid given only by its composition does not say if it is gas or oil, so the unit of the
   * rate decides: a rate in barrels is oil, and any other unit is gas.
   * </p>
   *
   * @param reservoir reservoir input, or null for a gas concept
   * @param rateUnit unit of the well rate, or null
   * @return true if the rate is an oil rate
   */
  private static boolean hasOilRate(ReservoirInput reservoir, String rateUnit) {
    if (reservoir == null) {
      return false;
    }
    switch (reservoir.getFluidType()) {
    case VOLATILE_OIL:
    case BLACK_OIL:
    case HEAVY_OIL:
      return true;
    case CUSTOM:
      return "bbl/d".equals(rateUnit) || "bopd".equals(rateUnit);
    default:
      return false;
    }
  }

  /**
   * Gets the gas-oil ratio of a reservoir in Sm3 gas per Sm3 oil.
   *
   * @param reservoir reservoir input, or null to use a default
   * @return gas-oil ratio in Sm3/Sm3
   * @throws IllegalArgumentException if the unit of the gas-oil ratio is not known
   */
  static double getGasOilRatio(ReservoirInput reservoir) {
    if (reservoir == null) {
      return DEFAULT_GAS_OIL_RATIO;
    }
    String unit = reservoir.getGorUnit() == null ? "sm3/sm3" : reservoir.getGorUnit().trim().toLowerCase(Locale.ROOT);
    switch (unit) {
    case "sm3/sm3":
    case "sm3/m3":
    case "m3/m3":
      return reservoir.getGor();
    case "scf/bbl":
    case "scf/stb":
      return reservoir.getGor() * SM3_PER_SCF / OilEquivalent.SM3_PER_BARREL;
    default:
      throw new IllegalArgumentException(
          "Unknown gas-oil ratio unit '" + reservoir.getGorUnit() + "'. Use Sm3/Sm3, Sm3/m3, scf/bbl or scf/stb.");
    }
  }

  /**
   * Gets the produced gas, including associated gas from oil.
   *
   * @return gas rate in Sm3/d
   */
  public double getGasSm3PerDay() {
    return gasSm3PerDay;
  }

  /**
   * Gets the produced oil.
   *
   * @return oil rate in Sm3/d, zero for a gas concept
   */
  public double getOilSm3PerDay() {
    return oilSm3PerDay;
  }

  /**
   * Tells if the well rate of the concept is an oil rate.
   *
   * @return true for an oil concept, false for a gas concept
   */
  public boolean isOilConcept() {
    return oilConcept;
  }

  /**
   * Gets the total production per year.
   *
   * @return production in barrels of oil equivalent per year
   */
  public double getBoePerYear() {
    double boePerDay = OilEquivalent.oilSm3ToBarrels(oilSm3PerDay) + OilEquivalent.gasSm3ToBoe(gasSm3PerDay);
    return boePerDay * 365.0;
  }
}

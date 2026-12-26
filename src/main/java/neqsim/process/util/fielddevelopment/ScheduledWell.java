package neqsim.process.util.fielddevelopment;

import java.time.LocalDate;
import java.util.UUID;
import neqsim.process.equipment.reservoir.Well;
import neqsim.process.equipment.stream.StreamInterface;

/**
 * One producer of a {@link FieldProductionScheduler} run, with its potential rate and its planned rate.
 *
 * <p>
 * The reservoir, the facility and the reported profile must all see the same rate. The rate is therefore always set on
 * the producer stream itself. The potential is kept here, so that each step starts from what the well can deliver and
 * not from the reduced rate of the step before.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class ScheduledWell {
  /**
   * Share of the potential that a closed well keeps. A stream without any flow loses its composition, and the well
   * could then not be opened again. The remaining production is far below what can be seen in a profile.
   */
  private static final double CLOSED_WELL_SHARE = 1.0e-9;

  /** Unit of the molar rates that are stored between the steps. */
  private static final String MOLAR_UNIT = "mol/sec";

  /** Seconds per day, for the conversion of standard volumes. */
  private static final double SECONDS_PER_DAY = 86400.0;

  /** Main product of a producer. */
  enum Product {
    /** Gas producer. */
    GAS("gas"),
    /** Oil producer. */
    OIL("oil"),
    /** Water producer. It follows its own rate and is not reduced to reach a gas target. */
    WATER("aqueous");

    private final String phase;

    /**
     * Creates a product.
     *
     * @param phase name of the phase at standard conditions
     */
    Product(String phase) {
      this.phase = phase;
    }
  }

  private final String key;
  private final Well well;
  private final Product product;
  private final FieldProductionScheduler.ReservoirRecord reservoir;
  private final WellScheduler.WellRecord record;
  private final double originalFlow;

  private double potentialFlow;
  private double potentialGas;
  private double potentialOil;
  private double potentialWater;
  private double producingShare = 1.0;
  private double averageMultiplier = 1.0;
  private double appliedMultiplier = 1.0;

  /**
   * Creates a scheduled well.
   *
   * @param key name of the well in the results
   * @param well producer of the reservoir
   * @param product main product of the well
   * @param reservoir reservoir that the well drains
   * @param record potential, status and interventions of the well, or null when no well schedule is used
   */
  ScheduledWell(String key, Well well, Product product, FieldProductionScheduler.ReservoirRecord reservoir,
      WellScheduler.WellRecord record) {
    this.key = key;
    this.well = well;
    this.product = product;
    this.reservoir = reservoir;
    this.record = record;
    this.originalFlow = getStream().getFlowRate(MOLAR_UNIT);
    this.potentialFlow = originalFlow;
  }

  /**
   * Prepares the well for a time step.
   *
   * <p>
   * The potential rate is set on the stream and flashed to standard conditions once. All later rates in the step are
   * proportional to it, because the composition is constant within a step.
   * </p>
   *
   * @param firstDay first day of the step
   * @param nextStep first day of the next step
   * @param depleted true when the reservoir has reached its low pressure limit and the well is closed
   */
  void prepareStep(LocalDate firstDay, LocalDate nextStep, boolean depleted) {
    producingShare = 1.0;
    averageMultiplier = 1.0;
    if (depleted) {
      producingShare = 0.0;
      averageMultiplier = 0.0;
    } else if (record != null) {
      averageWellSchedule(firstDay, nextStep);
    }
    if (averageMultiplier == 0.0 || !(originalFlow > 0.0 || record != null)) {
      potentialGas = 0.0;
      potentialOil = 0.0;
      potentialWater = 0.0;
      return;
    }
    boolean changed = setFlow(potentialFlow);
    if (record != null) {
      setPotentialFromRecord();
      potentialFlow = getStream().getFlowRate(MOLAR_UNIT);
      changed = true;
    }
    // NaN is different from every share, so the stream is flashed again when the rate is applied.
    appliedMultiplier = changed ? Double.NaN : 1.0;
    potentialGas = well.getStdGasProduction() * SECONDS_PER_DAY;
    potentialOil = well.getStdOilProduction() * SECONDS_PER_DAY;
    potentialWater = well.getStdWaterProduction() * SECONDS_PER_DAY;
  }

  /**
   * Averages status and intervention gains over the days of a step.
   *
   * <p>
   * A day counts when the well produces on that day. It then counts with the gains of all interventions that ended
   * before it. The average is what the well delivers over the step, as a share of its potential.
   * </p>
   *
   * @param firstDay first day of the step
   * @param nextStep first day of the next step
   */
  private void averageWellSchedule(LocalDate firstDay, LocalDate nextStep) {
    int days = 0;
    int producingDays = 0;
    double sum = 0.0;
    LocalDate day = firstDay;
    do {
      days++;
      if (record.getStatusOn(day).isProducing()) {
        producingDays++;
        sum += gainOn(day);
      }
      day = day.plusDays(1);
    } while (day.isBefore(nextStep));
    producingShare = (double) producingDays / days;
    averageMultiplier = record.getCurrentPotential() > 0.0 ? sum / days : 0.0;
  }

  /**
   * Multiplies the gains of all interventions that ended before a day.
   *
   * @param day day to check
   * @return factor on the potential of the well
   */
  private double gainOn(LocalDate day) {
    double gain = 1.0;
    for (WellScheduler.Intervention intervention : record.getScheduledInterventions()) {
      if (intervention.getEndDate().isBefore(day)) {
        gain *= 1.0 + intervention.getExpectedProductionGain();
      }
    }
    return gain;
  }

  /**
   * Sets the potential of the well record on the stream. A rate in Sm3/day is the main product of the well after a
   * flash to standard conditions. Other units are used as in {@link StreamInterface#setFlowRate(double, String)}.
   */
  private void setPotentialFromRecord() {
    if ("Sm3/day".equals(record.getRateUnit())) {
      well.setStandardPhaseRate(product.phase, record.getCurrentPotential());
    } else {
      getStream().setFlowRate(record.getCurrentPotential(), record.getRateUnit());
    }
  }

  /**
   * Sets the planned rate on the producer stream.
   *
   * @param commonFactor common reduction of all gas and oil producers, from 0 to 1
   * @param id calculation identifier
   */
  void apply(double commonFactor, UUID id) {
    double multiplier = getPlannedShare(commonFactor);
    if (multiplier == appliedMultiplier || !(potentialFlow > 0.0)) {
      return;
    }
    setFlow(potentialFlow * Math.max(multiplier, CLOSED_WELL_SHARE));
    getStream().run(id);
    appliedMultiplier = multiplier;
  }

  /**
   * Sets the rate that the producer had before the forecast.
   *
   * @param id calculation identifier
   */
  void restore(UUID id) {
    if (originalFlow > 0.0) {
      setFlow(originalFlow);
      getStream().run(id);
    }
  }

  /**
   * Sets a molar flow, unless the stream already has it.
   *
   * @param flow molar flow in mol/sec
   * @return true if the flow was changed
   */
  private boolean setFlow(double flow) {
    if (!(flow > 0.0) || Math.abs(getStream().getFlowRate(MOLAR_UNIT) - flow) <= 1.0e-12 * flow) {
      return false;
    }
    getStream().setFlowRate(flow, MOLAR_UNIT);
    return true;
  }

  /**
   * Gets the planned rate as a share of the potential.
   *
   * @param commonFactor common reduction of all gas and oil producers
   * @return share of the potential
   */
  private double getPlannedShare(double commonFactor) {
    return product == Product.WATER ? averageMultiplier : averageMultiplier * commonFactor;
  }

  /**
   * Gets the planned gas rate.
   *
   * @param commonFactor common reduction of all gas and oil producers
   * @return gas rate in Sm3/day
   */
  double getGasRate(double commonFactor) {
    return potentialGas * getPlannedShare(commonFactor);
  }

  /**
   * Gets the planned oil rate.
   *
   * @param commonFactor common reduction of all gas and oil producers
   * @return oil rate in Sm3/day
   */
  double getOilRate(double commonFactor) {
    return potentialOil * getPlannedShare(commonFactor);
  }

  /**
   * Gets the planned water rate.
   *
   * @param commonFactor common reduction of all gas and oil producers
   * @return water rate in Sm3/day
   */
  double getWaterRate(double commonFactor) {
    return potentialWater * getPlannedShare(commonFactor);
  }

  /**
   * Gets the planned rate of the main product.
   *
   * @param commonFactor common reduction of all gas and oil producers
   * @return rate in Sm3/day of gas, oil or water
   */
  double getMainRate(double commonFactor) {
    switch (product) {
    case GAS:
      return getGasRate(commonFactor);
    case OIL:
      return getOilRate(commonFactor);
    default:
      return getWaterRate(commonFactor);
    }
  }

  /**
   * Gets the share of the step in which the well produces.
   *
   * @return share from 0 to 1
   */
  double getProducingShare() {
    return producingShare;
  }

  /**
   * Gets the name of the well in the results.
   *
   * @return well name
   */
  String getKey() {
    return key;
  }

  /**
   * Gets the main product.
   *
   * @return main product of the well
   */
  Product getProduct() {
    return product;
  }

  /**
   * Gets the reservoir of the well.
   *
   * @return reservoir record
   */
  FieldProductionScheduler.ReservoirRecord getReservoir() {
    return reservoir;
  }

  /**
   * Gets the producer stream. It is read from the well each time, because the reservoir owns it.
   *
   * @return producer stream
   */
  StreamInterface getStream() {
    return well.getStream();
  }
}

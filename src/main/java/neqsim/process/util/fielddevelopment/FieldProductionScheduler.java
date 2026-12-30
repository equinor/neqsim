package neqsim.process.util.fielddevelopment;

import java.io.Serializable;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.ToDoubleBiFunction;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.reservoir.SimpleReservoir;
import neqsim.process.equipment.reservoir.Well;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.optimizer.ProductionOptimizer;

/**
 * Orchestrates field-level production scheduling and forecasting.
 *
 * <p>
 * The {@code FieldProductionScheduler} integrates multiple reservoirs, wells, and surface facilities to create
 * production schedules that respect:
 * </p>
 * <ul>
 * <li>Reservoir pressure depletion, with the rates that are set on the producers as well potential</li>
 * <li>Well potential, status and interventions from a {@link WellScheduler}</li>
 * <li>Capacity limits of the equipment in the facility</li>
 * <li>Gas plateau target and minimum gas rate</li>
 * </ul>
 *
 * <h2>How a time step is calculated</h2>
 * <ol>
 * <li>Each well gets its potential: the rate on its producer stream, or the potential of the well with the same name in
 * the {@link WellScheduler}. Days without production are averaged over the step, and the gain of an intervention counts
 * from the day after it ends.</li>
 * <li>During the plateau period all gas and oil producers are reduced by one common factor, so that the gas rate is not
 * above the target.</li>
 * <li>The facility is run with these rates. If a unit is above its capacity, the common factor is lowered until the
 * highest utilization is 1.</li>
 * <li>The reservoirs are emptied with the same rates that are reported.</li>
 * </ol>
 *
 * <p>
 * Water producers and injectors keep their own rates. The well potential does not fall with the reservoir pressure; use
 * a well or network model when that matters. The forecast changes the reservoirs, so use new reservoir objects for each
 * case. The rates on the producer streams are set back when it is finished.
 * </p>
 *
 * <h2>Architecture Overview</h2>
 *
 * <pre>
 * ┌─────────────────────────────────────────────────────────────────────────────┐
 * │                      FieldProductionScheduler                                │
 * ├─────────────────────────────────────────────────────────────────────────────┤
 * │                                                                              │
 * │   ┌──────────────┐   ┌──────────────┐   ┌──────────────┐                   │
 * │   │ Reservoir 1  │   │ Reservoir 2  │   │ Reservoir N  │  (SimpleReservoir) │
 * │   └──────┬───────┘   └──────┬───────┘   └──────┬───────┘                   │
 * │          │                  │                  │                            │
 * │          ▼                  ▼                  ▼                            │
 * │   ┌──────────────────────────────────────────────────────┐                 │
 * │   │                   Well Manager                        │                 │
 * │   │   ┌────┐ ┌────┐ ┌────┐ ┌────┐ ┌────┐ ┌────┐        │  (WellScheduler)  │
 * │   │   │ W1 │ │ W2 │ │ W3 │ │ W4 │ │ I1 │ │ I2 │        │                   │
 * │   │   └────┘ └────┘ └────┘ └────┘ └────┘ └────┘        │                   │
 * │   └──────────────────────────┬───────────────────────────┘                 │
 * │                              │                                              │
 * │                              ▼                                              │
 * │   ┌──────────────────────────────────────────────────────┐                 │
 * │   │              Surface Facility (ProcessSystem)         │                 │
 * │   │   Separator → Compressor → Dehydration → Export      │  (FacilityCapacity)
 * │   └──────────────────────────┬───────────────────────────┘                 │
 * │                              │                                              │
 * │                              ▼                                              │
 * │   ┌──────────────────────────────────────────────────────┐                 │
 * │   │                 Production Schedule                   │                 │
 * │   │   Time → Rates → Volumes → Pressures → Economics     │                 │
 * │   └──────────────────────────────────────────────────────┘                 │
 * │                                                                              │
 * └─────────────────────────────────────────────────────────────────────────────┘
 * </pre>
 *
 * <h2>Example Usage - Basic Field Scheduling</h2>
 *
 * <pre>{@code
 * // Create reservoirs and facility
 * SimpleReservoir gasField = new SimpleReservoir("Gas Field");
 * gasField.setReservoirFluid(gasFluid, 5.0e9, 1.0, 1.0e7);
 * gasField.addGasProducer("GP-1");
 * gasField.addGasProducer("GP-2");
 *
 * // The facility must be built on the streams from addGasProducer or addOilProducer
 * ProcessSystem facility = createFacilityModel();
 *
 * // Create scheduler
 * FieldProductionScheduler scheduler = new FieldProductionScheduler("Offshore Field");
 * scheduler.addReservoir(gasField);
 * scheduler.setFacility(facility);
 *
 * // Set production targets
 * scheduler.setPlateauRate(10.0, "MSm3/day");
 * scheduler.setPlateauDuration(5.0, "years");
 * scheduler.setMinimumRate(1.0, "MSm3/day");
 *
 * // Run forecast
 * ProductionSchedule schedule = scheduler.generateSchedule(LocalDate.of(2025, 1, 1), 20.0, // years
 *     30.0 // days per step
 * );
 *
 * // Review results
 * System.out.println(schedule.toMarkdownTable());
 * System.out.println("Cumulative gas: " + schedule.getCumulativeGas("GSm3") + " GSm3");
 * System.out.println("Field life: " + schedule.getFieldLife("years") + " years");
 * }</pre>
 *
 * <h2>Example Usage - With Economics</h2>
 *
 * <pre>{@code
 * // Add economic parameters
 * scheduler.setGasPrice(8.0, "USD/MMBtu");
 * scheduler.setOilPrice(70.0, "USD/bbl");
 * scheduler.setDiscountRate(0.10);  // 10% per year
 * scheduler.setOperatingCost(5.0e6, "USD/year");
 *
 * ProductionSchedule schedule = scheduler.generateSchedule(...);
 *
 * System.out.println("Gross revenue: $" + schedule.getGrossRevenue() / 1e9 + "B");
 * System.out.println("Discounted cash flow: $" + schedule.getDiscountedOperatingCashFlow() / 1e6 + "M");
 * }</pre>
 *
 * <p>
 * The cash flow has no investment and no tax. Use {@link neqsim.process.fielddevelopment.economics.CashFlowEngine} with
 * the yearly production for a net present value.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 * @see SimpleReservoir
 * @see WellScheduler
 * @see ProductionProfile
 * @see FacilityCapacity
 * @see ProductionOptimizer
 */
public class FieldProductionScheduler implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(FieldProductionScheduler.class);

  /** Days per year for calculations. */
  private static final double DAYS_PER_YEAR = 365.25;

  /** Scheduler name. */
  private final String name;

  /** List of reservoirs in the field. */
  private final List<ReservoirRecord> reservoirs;

  /** Surface facility process system. */
  private ProcessSystem facility;

  /** Well scheduler for intervention tracking. */
  private WellScheduler wellScheduler;

  // Production targets
  private double plateauRate = Double.NaN;
  private String plateauRateUnit = "MSm3/day";
  private double plateauDuration = 0.0;
  private double minimumRate = 0.0;
  private String minimumRateUnit = "MSm3/day";

  // Economic parameters
  private double gasPrice = 0.0;
  private String gasPriceUnit = "USD/MMBtu";
  private double oilPrice = 0.0;
  private String oilPriceUnit = "USD/bbl";
  private double discountRate = 0.10;
  private double operatingCostPerYear = 0.0;

  // Scheduling parameters
  private boolean respectFacilityConstraints = true;
  private boolean trackReservoirDepletion = true;
  private double lowPressureLimit = 50.0; // bara

  /**
   * Reservoir record containing reservoir reference and metadata.
   */
  public static final class ReservoirRecord implements Serializable {
    private static final long serialVersionUID = 1000L;

    private final SimpleReservoir reservoir;
    private final String fluidType;
    private double initialPressure;
    private double currentPressure;

    /**
     * Creates a reservoir record.
     *
     * @param reservoir the SimpleReservoir instance
     * @param fluidType "gas", "oil", or "condensate"
     */
    public ReservoirRecord(SimpleReservoir reservoir, String fluidType) {
      this.reservoir = Objects.requireNonNull(reservoir, "Reservoir is required");
      this.fluidType = Objects.requireNonNull(fluidType, "Fluid type is required");
      if (reservoir.getReservoirFluid() != null) {
        this.initialPressure = reservoir.getReservoirFluid().getPressure("bara");
        this.currentPressure = this.initialPressure;
      }
    }

    public SimpleReservoir getReservoir() {
      return reservoir;
    }

    public String getFluidType() {
      return fluidType;
    }

    public double getInitialPressure() {
      return initialPressure;
    }

    public double getCurrentPressure() {
      return currentPressure;
    }

    void updateCurrentPressure() {
      if (reservoir.getReservoirFluid() != null) {
        this.currentPressure = reservoir.getReservoirFluid().getPressure("bara");
      }
    }
  }

  /**
   * Single time step in a production schedule.
   */
  public static final class ScheduleStep implements Serializable {
    private static final long serialVersionUID = 1000L;

    private final LocalDate date;
    private final double timeYears;
    private final double gasRate;
    private final double oilRate;
    private final double waterRate;
    private final double cumulativeGas;
    private final double cumulativeOil;
    private final double cumulativeWater;
    private final double reservoirPressure;
    private final double facilityUtilization;
    private final String limitingFactor;
    private final double revenue;
    private final double discountedRevenue;
    private final Map<String, Double> wellRates;

    /**
     * Creates a schedule step.
     *
     * @param date step date
     * @param timeYears time from start in years
     * @param gasRate gas production rate (Sm3/day)
     * @param oilRate oil production rate (Sm3/day)
     * @param waterRate water production rate (Sm3/day)
     * @param cumulativeGas cumulative gas produced (Sm3)
     * @param cumulativeOil cumulative oil produced (Sm3)
     * @param cumulativeWater cumulative water produced (Sm3)
     * @param reservoirPressure average reservoir pressure (bara)
     * @param facilityUtilization highest utilization in the facility as a fraction, 0 without a facility
     * @param limitingFactor what limits production
     * @param revenue sales minus operating cost in the period (currency)
     * @param discountedRevenue discounted sales minus operating cost (currency)
     * @param wellRates map of well name to rate of its main product (Sm3/day of gas, oil or water)
     */
    public ScheduleStep(LocalDate date, double timeYears, double gasRate, double oilRate, double waterRate,
        double cumulativeGas, double cumulativeOil, double cumulativeWater, double reservoirPressure,
        double facilityUtilization, String limitingFactor, double revenue, double discountedRevenue,
        Map<String, Double> wellRates) {
      this.date = date;
      this.timeYears = timeYears;
      this.gasRate = gasRate;
      this.oilRate = oilRate;
      this.waterRate = waterRate;
      this.cumulativeGas = cumulativeGas;
      this.cumulativeOil = cumulativeOil;
      this.cumulativeWater = cumulativeWater;
      this.reservoirPressure = reservoirPressure;
      this.facilityUtilization = facilityUtilization;
      this.limitingFactor = limitingFactor;
      this.revenue = revenue;
      this.discountedRevenue = discountedRevenue;
      this.wellRates = wellRates != null ? new LinkedHashMap<>(wellRates) : new LinkedHashMap<>();
    }

    public LocalDate getDate() {
      return date;
    }

    public double getTimeYears() {
      return timeYears;
    }

    public double getGasRate() {
      return gasRate;
    }

    public double getOilRate() {
      return oilRate;
    }

    public double getWaterRate() {
      return waterRate;
    }

    public double getCumulativeGas() {
      return cumulativeGas;
    }

    public double getCumulativeOil() {
      return cumulativeOil;
    }

    public double getCumulativeWater() {
      return cumulativeWater;
    }

    public double getReservoirPressure() {
      return reservoirPressure;
    }

    public double getFacilityUtilization() {
      return facilityUtilization;
    }

    public String getLimitingFactor() {
      return limitingFactor;
    }

    public double getRevenue() {
      return revenue;
    }

    public double getDiscountedRevenue() {
      return discountedRevenue;
    }

    /**
     * Gets the rate of each producer.
     *
     * @return well name and rate in Sm3/day of its main product: gas, oil or water
     */
    public Map<String, Double> getWellRates() {
      return Collections.unmodifiableMap(wellRates);
    }
  }

  /**
   * Complete production schedule result.
   */
  public static final class ProductionSchedule implements Serializable {
    private static final long serialVersionUID = 1000L;

    private final String fieldName;
    private final LocalDate startDate;
    private final List<ScheduleStep> steps;
    private final String rateUnit;
    private double totalGrossRevenue;
    private double totalNPV;
    private double fieldLifeYears;
    private double discountRate = Double.NaN;
    private String endReason = "";

    /**
     * Creates a production schedule.
     *
     * @param fieldName field name
     * @param startDate schedule start date
     * @param rateUnit rate unit for display
     */
    public ProductionSchedule(String fieldName, LocalDate startDate, String rateUnit) {
      this.fieldName = fieldName;
      this.startDate = startDate;
      this.steps = new ArrayList<>();
      this.rateUnit = rateUnit;
    }

    void addStep(ScheduleStep step) {
      steps.add(step);
    }

    void setTotalGrossRevenue(double value) {
      this.totalGrossRevenue = value;
    }

    void setTotalNPV(double value) {
      this.totalNPV = value;
    }

    void setFieldLifeYears(double value) {
      this.fieldLifeYears = value;
    }

    /**
     * Sets the discount rate that was used.
     *
     * @param value annual discount rate as a fraction
     */
    void setDiscountRate(double value) {
      this.discountRate = value;
    }

    /**
     * Sets why the schedule ended.
     *
     * @param value reason in plain words
     */
    void setEndReason(String value) {
      this.endReason = value;
    }

    public String getFieldName() {
      return fieldName;
    }

    public LocalDate getStartDate() {
      return startDate;
    }

    public List<ScheduleStep> getSteps() {
      return Collections.unmodifiableList(steps);
    }

    public String getRateUnit() {
      return rateUnit;
    }

    /**
     * Gets cumulative gas production.
     *
     * @param unit "Sm3", "MSm3", "GSm3", or "Bcf"
     * @return cumulative gas in requested unit
     */
    public double getCumulativeGas(String unit) {
      if (steps.isEmpty()) {
        return 0.0;
      }
      double sm3 = steps.get(steps.size() - 1).getCumulativeGas();
      switch (unit) {
      case "MSm3":
        return sm3 / 1.0e6;
      case "GSm3":
        return sm3 / 1.0e9;
      case "Bcf":
        return sm3 / 1.0e9 * 35.3147; // 1 GSm3 ≈ 35.3 Bcf
      default:
        return sm3;
      }
    }

    /**
     * Gets cumulative oil production.
     *
     * @param unit "Sm3", "MSm3", "Mbbl", or "MMbbl"
     * @return cumulative oil in requested unit
     */
    public double getCumulativeOil(String unit) {
      if (steps.isEmpty()) {
        return 0.0;
      }
      double sm3 = steps.get(steps.size() - 1).getCumulativeOil();
      switch (unit) {
      case "MSm3":
        return sm3 / 1.0e6;
      case "Mbbl":
        return sm3 * 6.2898 / 1000.0; // 1 m3 ≈ 6.29 bbl
      case "MMbbl":
        return sm3 * 6.2898 / 1.0e6;
      default:
        return sm3;
      }
    }

    /**
     * Gets field life (time to economic limit).
     *
     * @param unit "years", "months", or "days"
     * @return field life in requested unit
     */
    public double getFieldLife(String unit) {
      switch (unit) {
      case "months":
        return fieldLifeYears * 12.0;
      case "days":
        return fieldLifeYears * DAYS_PER_YEAR;
      default:
        return fieldLifeYears;
      }
    }

    /**
     * Gets the sales of gas and oil. Operating cost is not subtracted.
     *
     * @return undiscounted sales in currency units
     */
    public double getGrossRevenue() {
      return totalGrossRevenue;
    }

    /**
     * Gets the discounted operating cash flow: sales minus operating cost, before investment and tax.
     *
     * @return discounted operating cash flow in currency units
     */
    public double getDiscountedOperatingCashFlow() {
      return totalNPV;
    }

    /**
     * Gets the same value as {@link #getDiscountedOperatingCashFlow()}. It is not a full net present value, because it
     * has no investment and no tax. Use {@link neqsim.process.fielddevelopment.economics.CashFlowEngine} for that.
     *
     * @return discounted operating cash flow in currency units
     */
    public double getNPV() {
      return getDiscountedOperatingCashFlow();
    }

    /**
     * Tells why the schedule ended.
     *
     * @return reason in plain words, for example that the low pressure limit was reached
     */
    public String getEndReason() {
      return endReason;
    }

    /**
     * Generates a markdown table of the schedule.
     *
     * @return markdown formatted table
     */
    public String toMarkdownTable() {
      StringBuilder sb = new StringBuilder();
      sb.append("# Production Schedule: ").append(fieldName).append("\n\n");
      sb.append("| Date | Years | Gas Rate | Oil Rate | Cum Gas | Cum Oil | Pressure | Limit |\n");
      sb.append("|------|-------|----------|----------|---------|---------|----------|-------|\n");

      for (ScheduleStep step : steps) {
        sb.append(String.format(Locale.ROOT, "| %s | %.1f | %.2f | %.2f | %.2f | %.2f | %.1f | %s |\n", step.getDate(),
            step.getTimeYears(), step.getGasRate() / 1.0e6, step.getOilRate() / 1000.0, step.getCumulativeGas() / 1.0e9,
            step.getCumulativeOil() / 1.0e6, step.getReservoirPressure(), step.getLimitingFactor()));
      }

      sb.append("\n**Summary:**\n");
      sb.append(String.format(Locale.ROOT, "- Cumulative Gas: %.2f GSm3\n", getCumulativeGas("GSm3")));
      sb.append(String.format(Locale.ROOT, "- Cumulative Oil: %.2f MSm3\n", getCumulativeOil("MSm3")));
      sb.append(String.format(Locale.ROOT, "- Field Life: %.1f years\n", fieldLifeYears));
      sb.append("- End: ").append(endReason).append("\n");
      if (totalGrossRevenue > 0) {
        sb.append(String.format(Locale.ROOT, "- Gross Revenue: $%.1f B\n", totalGrossRevenue / 1.0e9));
        sb.append(String.format(Locale.ROOT,
            "- Discounted operating cash flow (%.1f%%, before investment and tax): $%.1f M\n", discountRate * 100.0,
            totalNPV / 1.0e6));
      }

      return sb.toString();
    }

    /**
     * Exports schedule to CSV format.
     *
     * @return CSV formatted string
     */
    public String toCsv() {
      StringBuilder sb = new StringBuilder();
      sb.append("Date,Years,GasRate_MSm3d,OilRate_Sm3d,WaterRate_Sm3d,");
      sb.append("CumGas_GSm3,CumOil_MSm3,Pressure_bara,Utilization,LimitingFactor,Revenue\n");

      for (ScheduleStep step : steps) {
        sb.append(String.format(Locale.ROOT, "%s,%.3f,%.4f,%.2f,%.2f,%.6f,%.6f,%.2f,%.3f,%s,%.0f\n", step.getDate(),
            step.getTimeYears(), step.getGasRate() / 1.0e6, step.getOilRate(), step.getWaterRate(),
            step.getCumulativeGas() / 1.0e9, step.getCumulativeOil() / 1.0e6, step.getReservoirPressure(),
            step.getFacilityUtilization(), step.getLimitingFactor(), step.getRevenue()));
      }

      return sb.toString();
    }
  }

  /**
   * Creates a field production scheduler.
   *
   * @param name field name
   */
  public FieldProductionScheduler(String name) {
    this.name = Objects.requireNonNull(name, "Field name is required");
    this.reservoirs = new ArrayList<>();
  }

  /**
   * Adds a reservoir to the field.
   *
   * @param reservoir SimpleReservoir instance
   * @return this scheduler for chaining
   */
  public FieldProductionScheduler addReservoir(SimpleReservoir reservoir) {
    return addReservoir(reservoir, "gas");
  }

  /**
   * Adds a reservoir to the field with specified fluid type.
   *
   * @param reservoir SimpleReservoir instance
   * @param fluidType "gas", "oil", or "condensate"
   * @return this scheduler for chaining
   */
  public FieldProductionScheduler addReservoir(SimpleReservoir reservoir, String fluidType) {
    reservoirs.add(new ReservoirRecord(reservoir, fluidType));
    return this;
  }

  /**
   * Sets the surface facility process system.
   *
   * <p>
   * The facility must receive the producer streams of all reservoirs. Its limits are the enabled capacity constraints
   * of the equipment, for example the design power of a compressor.
   * </p>
   *
   * @param facility ProcessSystem representing the facility, or null for no facility
   * @return this scheduler for chaining
   */
  public FieldProductionScheduler setFacility(ProcessSystem facility) {
    this.facility = facility;
    return this;
  }

  /**
   * Sets the well scheduler for potentials, status and interventions.
   *
   * <p>
   * Its wells are matched with the producers by name. The current potential of a well replaces the rate on the producer
   * stream. A potential in Sm3/day is gas for a gas producer and oil at standard conditions for an oil producer.
   * Producers that are not in the well scheduler keep the rate of their stream.
   * </p>
   *
   * @param scheduler WellScheduler instance, or null for no well schedule
   * @return this scheduler for chaining
   */
  public FieldProductionScheduler setWellScheduler(WellScheduler scheduler) {
    this.wellScheduler = scheduler;
    return this;
  }

  /**
   * Sets the plateau production rate target for gas. It is used together with
   * {@link #setPlateauDuration(double, String)}.
   *
   * @param rate plateau rate
   * @param unit "Sm3/day", "MSm3/day" or "kg/hr" (converted with 0.8 kg/Sm3)
   * @return this scheduler for chaining
   * @throws IllegalArgumentException if the rate is negative or the unit is not known
   */
  public FieldProductionScheduler setPlateauRate(double rate, String unit) {
    checkRate(rate, unit);
    this.plateauRate = rate;
    this.plateauRateUnit = unit;
    return this;
  }

  /**
   * Sets the plateau duration.
   *
   * @param duration duration value
   * @param unit "years", "months", or "days"
   * @return this scheduler for chaining
   */
  public FieldProductionScheduler setPlateauDuration(double duration, String unit) {
    switch (unit.toLowerCase()) {
    case "months":
      this.plateauDuration = duration / 12.0;
      break;
    case "days":
      this.plateauDuration = duration / DAYS_PER_YEAR;
      break;
    default:
      this.plateauDuration = duration;
    }
    return this;
  }

  /**
   * Sets the minimum economic gas rate (production stops below this). Days where a well is closed for an intervention
   * do not count as low rate.
   *
   * @param rate minimum rate
   * @param unit "Sm3/day", "MSm3/day" or "kg/hr" (converted with 0.8 kg/Sm3)
   * @return this scheduler for chaining
   * @throws IllegalArgumentException if the rate is negative or the unit is not known
   */
  public FieldProductionScheduler setMinimumRate(double rate, String unit) {
    checkRate(rate, unit);
    this.minimumRate = rate;
    this.minimumRateUnit = unit;
    return this;
  }

  /**
   * Sets the gas price for economic calculations.
   *
   * @param price gas price
   * @param unit price unit (e.g., "USD/MMBtu", "USD/Sm3")
   * @return this scheduler for chaining
   */
  public FieldProductionScheduler setGasPrice(double price, String unit) {
    this.gasPrice = price;
    this.gasPriceUnit = unit;
    return this;
  }

  /**
   * Sets the oil price for economic calculations.
   *
   * @param price oil price
   * @param unit price unit (e.g., "USD/bbl", "USD/Sm3")
   * @return this scheduler for chaining
   */
  public FieldProductionScheduler setOilPrice(double price, String unit) {
    this.oilPrice = price;
    this.oilPriceUnit = unit;
    return this;
  }

  /**
   * Sets the discount rate for the discounted operating cash flow.
   *
   * @param rate annual discount rate (e.g., 0.10 for 10%)
   * @return this scheduler for chaining
   */
  public FieldProductionScheduler setDiscountRate(double rate) {
    this.discountRate = rate;
    return this;
  }

  /**
   * Sets the annual operating cost.
   *
   * @param cost annual operating cost
   * @param unit currency unit (for documentation)
   * @return this scheduler for chaining
   */
  public FieldProductionScheduler setOperatingCost(double cost, String unit) {
    this.operatingCostPerYear = cost;
    return this;
  }

  /**
   * Sets whether to respect facility constraints during scheduling.
   *
   * @param respect true to reduce the rate when the facility is full (default), false to leave the facility out
   * @return this scheduler for chaining
   */
  public FieldProductionScheduler setRespectFacilityConstraints(boolean respect) {
    this.respectFacilityConstraints = respect;
    return this;
  }

  /**
   * Sets whether to track reservoir depletion dynamically.
   *
   * @param track true to run reservoir transient simulation
   * @return this scheduler for chaining
   */
  public FieldProductionScheduler setTrackReservoirDepletion(boolean track) {
    this.trackReservoirDepletion = track;
    return this;
  }

  /**
   * Sets the low pressure limit for reservoir abandonment.
   *
   * @param pressure minimum reservoir pressure (bara)
   * @return this scheduler for chaining
   */
  public FieldProductionScheduler setLowPressureLimit(double pressure) {
    this.lowPressureLimit = pressure;
    return this;
  }

  /**
   * Generates a production schedule for the field.
   *
   * <p>
   * The class description tells how a time step is calculated. The schedule ends when the forecast period is over, when
   * all reservoirs are at the low pressure limit, when the gas rate is below the minimum rate, or when the facility
   * cannot handle any rate. {@link ProductionSchedule#getEndReason()} tells which of them it was.
   * </p>
   *
   * @param startDate schedule start date
   * @param durationYears forecast duration in years
   * @param timeStepDays time step in days
   * @return production schedule
   * @throws IllegalArgumentException if the duration or the time step is not a positive number, or if the well
   * scheduler has a well that is not a producer of the reservoirs
   * @throws IllegalStateException if there is no reservoir, if a producer does not enter the facility, or if the
   * facility cannot be calculated at any rate
   */
  public ProductionSchedule generateSchedule(LocalDate startDate, double durationYears, double timeStepDays) {
    if (reservoirs.isEmpty()) {
      throw new IllegalStateException("Add a reservoir with addReservoir before a schedule is generated");
    }
    if (!(durationYears > 0.0) || !(timeStepDays > 0.0) || Double.isInfinite(durationYears / timeStepDays)) {
      throw new IllegalArgumentException("Duration and time step must be positive numbers");
    }
    if (!Double.isNaN(plateauRate) && !(plateauDuration > 0.0)) {
      logger.warn("{}: the plateau rate is not used, because setPlateauDuration was not called", name);
    }
    UUID calcId = UUID.randomUUID();
    for (ReservoirRecord record : reservoirs) {
      record.getReservoir().setLowPressureLimit(lowPressureLimit, "bara");
      record.getReservoir().run(calcId);
    }

    List<ScheduledWell> wells = collectWells();
    FacilityRateLimiter limiter = facility == null || !respectFacilityConstraints ? null
        : new FacilityRateLimiter(facility, wells, factor -> applyFactor(wells, factor));
    try {
      return runForecast(startDate, durationYears, timeStepDays, wells, limiter);
    } finally {
      for (ScheduledWell well : wells) {
        well.restore(calcId);
      }
    }
  }

  /**
   * Runs all time steps.
   *
   * @param startDate schedule start date
   * @param durationYears forecast duration in years
   * @param timeStepDays time step in days
   * @param wells all producers
   * @param limiter facility limits, or null when no facility is used
   * @return production schedule
   */
  private ProductionSchedule runForecast(LocalDate startDate, double durationYears, double timeStepDays,
      List<ScheduledWell> wells, FacilityRateLimiter limiter) {
    ProductionSchedule schedule = new ProductionSchedule(name, startDate, plateauRateUnit);
    schedule.setDiscountRate(discountRate);
    schedule.setEndReason("Forecast period completed");

    double cumulativeGas = 0.0;
    double cumulativeOil = 0.0;
    double cumulativeWater = 0.0;
    double totalSales = 0.0;
    double totalDiscountedCashFlow = 0.0;

    int totalSteps = (int) Math.ceil(durationYears * DAYS_PER_YEAR / timeStepDays);
    double timeStepSeconds = timeStepDays * 24.0 * 60.0 * 60.0;
    UUID calcId = UUID.randomUUID();

    for (int step = 0; step < totalSteps; step++) {
      double timeYears = step * timeStepDays / DAYS_PER_YEAR;
      LocalDate stepDate = startDate.plusDays((long) (step * timeStepDays));
      LocalDate nextDate = startDate.plusDays((long) ((step + 1) * timeStepDays));

      double pressureSum = 0.0;
      boolean allDepleted = true;
      for (ReservoirRecord record : reservoirs) {
        record.updateCurrentPressure();
        pressureSum += record.getCurrentPressure();
        allDepleted = allDepleted && isDepleted(record);
      }
      if (allDepleted) {
        schedule.setEndReason("Low pressure limit reached");
        break;
      }

      for (ScheduledWell well : wells) {
        well.prepareStep(stepDate, nextDate, isDepleted(well.getReservoir()));
      }
      StepPlan plan = planStep(wells, timeYears, limiter);
      if (plan.endReason != null) {
        schedule.setEndReason(plan.endReason);
        break;
      }
      double factor = plan.factor;

      double gasRate = sum(wells, factor, ScheduledWell::getGasRate);
      double oilRate = sum(wells, factor, ScheduledWell::getOilRate);
      double waterRate = sum(wells, factor, ScheduledWell::getWaterRate);
      applyFactor(wells, factor);

      cumulativeGas += gasRate * timeStepDays;
      cumulativeOil += oilRate * timeStepDays;
      cumulativeWater += waterRate * timeStepDays;

      double sales = calculateRevenue(gasRate, oilRate, timeStepDays);
      double cashFlow = sales - operatingCostPerYear * timeStepDays / DAYS_PER_YEAR;
      double discountedCashFlow = cashFlow * Math.pow(1.0 + discountRate, -timeYears);
      totalSales += sales;
      totalDiscountedCashFlow += discountedCashFlow;

      Map<String, Double> wellRates = new LinkedHashMap<>();
      for (ScheduledWell well : wells) {
        wellRates.put(well.getKey(), well.getMainRate(factor));
      }
      schedule.addStep(new ScheduleStep(stepDate, timeYears, gasRate, oilRate, waterRate, cumulativeGas, cumulativeOil,
          cumulativeWater, pressureSum / reservoirs.size(), plan.facilityUtilization, plan.limitingFactor, cashFlow,
          discountedCashFlow, wellRates));

      if (trackReservoirDepletion) {
        for (ReservoirRecord record : reservoirs) {
          record.getReservoir().runTransient(timeStepSeconds, calcId);
        }
      }
    }

    schedule.setTotalGrossRevenue(totalSales);
    schedule.setTotalNPV(totalDiscountedCashFlow);
    if (!schedule.getSteps().isEmpty()) {
      schedule.setFieldLifeYears(schedule.getSteps().get(schedule.getSteps().size() - 1).getTimeYears());
    }
    return schedule;
  }

  /** Common reduction of the producers in one step, and what decides it. */
  private static final class StepPlan {
    private double factor = 1.0;
    private double facilityUtilization = 0.0;
    private String limitingFactor = "Reservoir";
    private String endReason;
  }

  /**
   * Finds the common reduction of all gas and oil producers for one step.
   *
   * @param wells producers that are prepared for the step
   * @param timeYears time from the start in years
   * @param limiter facility limits, or null when no facility is used
   * @return factor with its reason, or a plan with an end reason when the field stops before this step
   * @throws IllegalStateException if the facility cannot be calculated at any rate in the first step
   */
  private StepPlan planStep(List<ScheduledWell> wells, double timeYears, FacilityRateLimiter limiter) {
    StepPlan plan = new StepPlan();
    if (hasClosedDays(wells)) {
      plan.limitingFactor = "Well availability";
    }
    double potentialGas = sum(wells, 1.0, ScheduledWell::getGasRate);
    double targetRate = convertRate(plateauRate, plateauRateUnit, "Sm3/day");
    if (timeYears < plateauDuration && potentialGas > targetRate) {
      plan.factor = targetRate / potentialGas;
      plan.limitingFactor = "Plateau";
    }
    if (limiter != null && plan.factor > 0.0 && hasOpenProducer(wells)) {
      applyFacilityLimit(plan, timeYears, limiter);
    }
    double minimumGas = convertRate(minimumRate, minimumRateUnit, "Sm3/day");
    double gasRate = gasRateOnProducingDays(wells, plan.factor);
    if (plan.endReason == null && gasRate > 0.0 && gasRate < minimumGas) {
      plan.endReason = "Gas rate below the minimum rate";
    }
    return plan;
  }

  /**
   * Lowers the factor of a step until the facility has room for the production.
   *
   * <p>
   * A facility that cannot be calculated in the first step is an error in the model. Later it is a result: the pressure
   * is then too low for the facility, and the schedule up to that time is still right.
   * </p>
   *
   * @param plan plan with the factor from the wells and the plateau, which is updated
   * @param timeYears time from the start in years
   * @param limiter facility limits
   * @throws IllegalStateException if the facility cannot be calculated at any rate in the first step
   */
  private void applyFacilityLimit(StepPlan plan, double timeYears, FacilityRateLimiter limiter) {
    FacilityRateLimiter.Limit limit;
    try {
      limit = limiter.findLimit(plan.factor);
    } catch (IllegalStateException ex) {
      if (timeYears == 0.0) {
        throw ex;
      }
      plan.endReason = ex.getMessage();
      logger.warn("{}: the schedule ends after {} years. {}", name, timeYears, plan.endReason);
      return;
    }
    plan.facilityUtilization = limit.getUtilization();
    if (timeYears == 0.0 && plan.facilityUtilization == 0.0) {
      logger.warn("{}: the facility has no enabled capacity constraint, so it does not limit the production", name);
    }
    if (limit.getFactor() < plan.factor) {
      plan.factor = limit.getFactor();
      plan.limitingFactor = "Facility: " + limit.getEquipment();
    }
    if (plan.factor == 0.0) {
      plan.endReason = String.format(Locale.ROOT, "%s is overloaded at all rates (utilization %.2f)",
          plan.limitingFactor, plan.facilityUtilization);
      logger.warn("{}: the schedule ends after {} years. {}", name, timeYears, plan.endReason);
    }
  }

  /**
   * Collects all producers and connects them with the wells of the well scheduler.
   *
   * @return producers of all reservoirs
   * @throws IllegalArgumentException if the well scheduler has a well that is not a producer
   */
  private List<ScheduledWell> collectWells() {
    Map<String, ScheduledWell> wells = new LinkedHashMap<>();
    for (ReservoirRecord record : reservoirs) {
      SimpleReservoir reservoir = record.getReservoir();
      addWells(wells, record, reservoir.getGasProducers(), ScheduledWell.Product.GAS);
      addWells(wells, record, reservoir.getOilProducers(), ScheduledWell.Product.OIL);
      addWells(wells, record, reservoir.getWaterProducers(), ScheduledWell.Product.WATER);
    }
    if (wellScheduler != null) {
      for (WellScheduler.WellRecord record : wellScheduler.getAllWells()) {
        if (!wells.containsKey(record.getWellName())) {
          throw new IllegalArgumentException("Well " + record.getWellName()
              + " in the well scheduler is not a producer of the reservoirs. The producers are " + wells.keySet());
        }
      }
    }
    return new ArrayList<>(wells.values());
  }

  /**
   * Adds the producers of one type. A name that is already used gets the name of the reservoir in front.
   *
   * @param wells producers so far, with the name used in the results
   * @param record reservoir of the producers
   * @param producers producers to add
   * @param product main product of the producers
   * @throws IllegalArgumentException if a reservoir has two producers with the same name
   */
  private void addWells(Map<String, ScheduledWell> wells, ReservoirRecord record, List<Well> producers,
      ScheduledWell.Product product) {
    for (Well producer : producers) {
      String key = producer.getName();
      if (wells.containsKey(key)) {
        key = record.getReservoir().getName() + "/" + key;
      }
      if (wells.containsKey(key)) {
        throw new IllegalArgumentException("Two producers have the name " + key);
      }
      WellScheduler.WellRecord wellRecord = wellScheduler == null ? null : wellScheduler.getWell(key);
      wells.put(key, new ScheduledWell(key, producer, product, record, wellRecord));
    }
  }

  /**
   * Sets the planned rates on all producer streams.
   *
   * @param wells producers
   * @param factor common factor on the gas and oil producers
   */
  private static void applyFactor(List<ScheduledWell> wells, double factor) {
    UUID id = UUID.randomUUID();
    for (ScheduledWell well : wells) {
      well.apply(factor, id);
    }
  }

  /**
   * Adds up a rate over all producers.
   *
   * @param wells producers
   * @param factor common factor on the gas and oil producers
   * @param rate gas, oil or water rate of a producer
   * @return total rate in Sm3/day
   */
  private static double sum(List<ScheduledWell> wells, double factor, ToDoubleBiFunction<ScheduledWell, Double> rate) {
    double total = 0.0;
    for (ScheduledWell well : wells) {
      total += rate.applyAsDouble(well, factor);
    }
    return total;
  }

  /**
   * Calculates the gas rate on days where the wells produce. A well that is closed for a part of the step counts with
   * its full rate, and a well that is closed for the whole step does not count.
   *
   * @param wells producers
   * @param factor common factor on the gas and oil producers
   * @return gas rate in Sm3/day
   */
  private static double gasRateOnProducingDays(List<ScheduledWell> wells, double factor) {
    double total = 0.0;
    for (ScheduledWell well : wells) {
      if (well.getProducingShare() > 0.0) {
        total += well.getGasRate(factor) / well.getProducingShare();
      }
    }
    return total;
  }

  /**
   * Checks whether a well schedule closes a well on some days of the step. Wells of a depleted reservoir do not count.
   *
   * @param wells producers
   * @return true if a well is closed on at least one day
   */
  private boolean hasClosedDays(List<ScheduledWell> wells) {
    for (ScheduledWell well : wells) {
      if (well.getProducingShare() < 1.0 && !isDepleted(well.getReservoir())) {
        return true;
      }
    }
    return false;
  }

  /**
   * Checks whether at least one gas or oil producer delivers something in the step.
   *
   * @param wells producers
   * @return true if the facility gets production
   */
  private static boolean hasOpenProducer(List<ScheduledWell> wells) {
    for (ScheduledWell well : wells) {
      if (well.getProduct() != ScheduledWell.Product.WATER && well.getMainRate(1.0) > 0.0) {
        return true;
      }
    }
    return false;
  }

  /**
   * Checks whether a reservoir has reached the low pressure limit. Its wells are then closed.
   *
   * @param record reservoir
   * @return true if the reservoir does not produce any more
   */
  private boolean isDepleted(ReservoirRecord record) {
    return record.getCurrentPressure() <= lowPressureLimit;
  }

  /**
   * Checks a rate and its unit.
   *
   * @param rate rate to check
   * @param unit unit to check
   * @throws IllegalArgumentException if the rate is negative or not a number, or if the unit is not known
   */
  private static void checkRate(double rate, String unit) {
    if (!(rate >= 0.0) || Double.isInfinite(rate)) {
      throw new IllegalArgumentException("The rate must be zero or a positive number, but is " + rate);
    }
    if (!"Sm3/day".equalsIgnoreCase(unit) && !"MSm3/day".equalsIgnoreCase(unit) && !"kg/hr".equalsIgnoreCase(unit)) {
      throw new IllegalArgumentException("Unknown rate unit " + unit + ". Use Sm3/day, MSm3/day or kg/hr");
    }
  }

  /**
   * Converts rate between units.
   *
   * @param value rate value
   * @param fromUnit source unit
   * @param toUnit target unit
   * @return converted rate
   */
  private double convertRate(double value, String fromUnit, String toUnit) {
    // Convert to Sm3/day as base unit
    double sm3PerDay = value;

    if (fromUnit.equalsIgnoreCase("MSm3/day")) {
      sm3PerDay = value * 1.0e6;
    } else if (fromUnit.equalsIgnoreCase("kg/hr")) {
      // Approximate conversion for gas (depends on density)
      sm3PerDay = value * 24.0 / 0.8; // Approximate
    }

    // Convert from Sm3/day to target
    if (toUnit.equalsIgnoreCase("MSm3/day")) {
      return sm3PerDay / 1.0e6;
    } else if (toUnit.equalsIgnoreCase("kg/hr")) {
      return sm3PerDay * 0.8 / 24.0;
    }

    return sm3PerDay;
  }

  /**
   * Calculates the sales in a period. Operating cost is not subtracted.
   *
   * @param gasRate gas rate (Sm3/day)
   * @param oilRate oil rate (Sm3/day)
   * @param days period duration in days
   * @return revenue in currency units
   */
  private double calculateRevenue(double gasRate, double oilRate, double days) {
    double revenue = 0.0;

    // Gas revenue
    if (gasPrice > 0 && gasRate > 0) {
      double gasVolume = gasRate * days;
      if (gasPriceUnit.contains("MMBtu")) {
        revenue += gasVolume * gasPrice * 0.0353147;
      } else {
        revenue += gasVolume * gasPrice;
      }
    }

    // Oil revenue
    if (oilPrice > 0 && oilRate > 0) {
      double oilVolume = oilRate * days;
      double bbl = oilVolume * 6.2898; // m3 to bbl
      if (oilPriceUnit.contains("bbl")) {
        revenue += bbl * oilPrice;
      } else {
        revenue += oilVolume * oilPrice;
      }
    }

    return revenue;
  }

  /**
   * Gets the field name.
   *
   * @return field name
   */
  public String getName() {
    return name;
  }

  /**
   * Gets the list of reservoirs.
   *
   * @return unmodifiable list of reservoir records
   */
  public List<ReservoirRecord> getReservoirs() {
    return Collections.unmodifiableList(reservoirs);
  }

  /**
   * Gets the facility process system.
   *
   * @return facility or null if not set
   */
  public ProcessSystem getFacility() {
    return facility;
  }

  /**
   * Gets the well scheduler.
   *
   * @return well scheduler or null if not set
   */
  public WellScheduler getWellScheduler() {
    return wellScheduler;
  }
}

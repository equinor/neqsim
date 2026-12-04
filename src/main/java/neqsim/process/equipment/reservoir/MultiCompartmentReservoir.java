package neqsim.process.equipment.reservoir;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Multi-compartment reservoir model for tracking pressure evolution across connected zones.
 *
 * <p>
 * Models multiple reservoir compartments connected by inter-zone transmissibilities. Each compartment has its own fluid
 * (SystemInterface), pore volume, and pressure. Injectors and producers can be placed in specific compartments.
 * </p>
 *
 * <p>
 * The material balance equation for each compartment per timestep is:
 * </p>
 * <p>
 * V_i * ct_i * dP_i/dt = q_inj,i - q_prod,i + SUM_j(T_ij * (P_j - P_i))
 * </p>
 * <p>
 * where ct_i is total compressibility, T_ij is the transmissibility between compartments i and j. All terms are
 * reservoir volumes per day (rm3/day).
 * </p>
 *
 * <h2>Rate inputs</h2>
 * <ul>
 * <li>Legacy rates ({@link #addInjectionRate(String, String, double)},
 * {@link #addProductionRate(String, String, double)}, {@link #setInjectionRate(String, double)},
 * {@link #setProductionRate(String, double)}) are <b>reservoir-volume-equivalent rates</b>: they enter the material
 * balance unchanged, without any formation-volume-factor conversion.</li>
 * <li>Phase-aware rates ({@link #addProductionRate(String, String, double, String)},
 * {@link #addInjectionRate(String, String, double, String)} and
 * {@link #addInjectionRate(String, String, double, SystemInterface)}) are surface rates in Sm3/day of stock-tank oil,
 * standard gas or water. They are converted to reservoir m3/day at the compartment pressure and temperature at the
 * start of every timestep: oil with Bo (reservoir volume of the compartment fluid per stock-tank oil volume), gas with
 * Bg (reservoir volume per standard volume of the gas liberated from the compartment fluid at standard conditions, or
 * of the supplied injection fluid) and water with Bw (default 1.0). Standard conditions are 15 C and 1.01325 bara.</li>
 * <li>{@link #setFormationVolumeFactor(String, String, double)} fixes a factor and bypasses the flash. Flash results
 * are cached per pressure band ({@link #setFvfPressureBand(double)}).</li>
 * </ul>
 *
 * <h2>Usage Example</h2>
 *
 * <pre>{@code
 * MultiCompartmentReservoir reservoir = new MultiCompartmentReservoir("Field");
 *
 * // Add zones
 * reservoir.addCompartment("Target Sand", targetFluid, 1.0e7, 250.0);
 * reservoir.addCompartment("Thief Zone", thiefFluid, 5.0e6, 230.0);
 * reservoir.addCompartment("Aquifer", aquiferFluid, 1.0e9, 260.0);
 *
 * // Set inter-zone transmissibilities
 * reservoir.setTransmissibility("Target Sand", "Thief Zone", 0.5);
 * reservoir.setTransmissibility("Target Sand", "Aquifer", 0.1);
 *
 * // Add wells: legacy reservoir-volume-equivalent rates (rm3/day)
 * reservoir.addInjectionRate("INJ-1", "Target Sand", 5000.0);
 * reservoir.addProductionRate("PROD-1", "Target Sand", 3000.0);
 * // or phase-aware surface rates converted with Bo/Bg/Bw
 * reservoir.addProductionRate("PROD-2", "Target Sand", 2000.0, "oil"); // Sm3/day stock-tank oil
 * reservoir.addInjectionRate("GI-1", "Target Sand", 5.0e5, injectionGas); // Sm3/day of injection gas
 *
 * // Time-step the reservoir
 * for (int step = 0; step &lt; 365; step++) {
 *   reservoir.runTimeStep(86400.0); // 1 day
 *   double p = reservoir.getCompartmentPressure("Target Sand", "bara");
 *   double flow = reservoir.getInterZoneFlowRate("Target Sand", "Thief Zone", "Sm3/day");
 * }
 * }</pre>
 *
 * @author ESOL
 * @version 1.0
 */
public class MultiCompartmentReservoir extends ProcessEquipmentBaseClass {
  private static final long serialVersionUID = 1000L;
  private static final Logger logger = LogManager.getLogger(MultiCompartmentReservoir.class);

  /**
   * Represents a single reservoir compartment.
   */
  public static class Compartment implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Compartment name. */
    public String name;
    /** Fluid in this compartment. */
    public transient SystemInterface fluid;
    /** Pore volume (m³). */
    public double poreVolume;
    /** Current pressure (bara). */
    public double pressure;
    /** Initial pressure (bara). */
    public double initialPressure;
    /** Total compressibility (1/bar). */
    public double totalCompressibility;
    /** Net injection rate into compartment, reservoir-volume-equivalent (rm3/day). */
    public double netInjectionRate;
    /** Net production rate from compartment, reservoir-volume-equivalent (rm3/day). */
    public double netProductionRate;
    /** Phase-aware production surface rates (Sm3/day) indexed oil=0, gas=1, water=2. */
    public double[] phaseProductionRates = new double[3];
    /** Phase-aware injection surface rates (Sm3/day) indexed oil=0, gas=1, water=2. */
    public double[] phaseInjectionRates = new double[3];
    /** Injection rates with their own injection fluid composition. */
    public List<FluidInjectionRate> fluidInjectionRates = new ArrayList<>();
    /** User-fixed formation volume factors (rm3/Sm3) indexed oil=0, gas=1, water=2; NaN means not fixed. */
    public double[] fixedFormationVolumeFactors = {Double.NaN, Double.NaN, Double.NaN};
    /** Water formation volume factor used when not fixed (rm3/Sm3). */
    public double waterFormationVolumeFactor = 1.0;
    /** Cached flash results per pressure band: {Bo, Bg}. */
    public Map<Long, double[]> fvfCache = new HashMap<>();
    /** Production reservoir-volume rate in the last timestep (rm3/day). */
    public double lastProductionReservoirRate;
    /** Injection reservoir-volume rate in the last timestep (rm3/day). */
    public double lastInjectionReservoirRate;

    /**
     * Creates a reservoir compartment.
     *
     * @param name compartment name
     * @param fluid fluid system
     * @param poreVolume pore volume (m³)
     * @param pressure initial pressure (bara)
     */
    public Compartment(String name, SystemInterface fluid, double poreVolume, double pressure) {
      this.name = name;
      this.fluid = fluid;
      this.poreVolume = poreVolume;
      this.pressure = pressure;
      this.initialPressure = pressure;
      this.totalCompressibility = 1e-4; // Default: 1e-4 1/bar (typical oil reservoir)
    }

    /**
     * Restore the FVF defaults missing from serialized pre-FVF compartments.
     *
     * @param in serialized object stream
     * @throws IOException if the stream cannot be read
     * @throws ClassNotFoundException if a serialized class cannot be resolved
     */
    private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
      in.defaultReadObject();
      if (phaseProductionRates == null) {
        phaseProductionRates = new double[3];
      }
      if (phaseInjectionRates == null) {
        phaseInjectionRates = new double[3];
      }
      if (fluidInjectionRates == null) {
        fluidInjectionRates = new ArrayList<>();
      }
      if (fixedFormationVolumeFactors == null) {
        fixedFormationVolumeFactors = new double[] {Double.NaN, Double.NaN, Double.NaN};
      }
      if (waterFormationVolumeFactor == 0.0) {
        waterFormationVolumeFactor = 1.0;
      }
      if (fvfCache == null) {
        fvfCache = new HashMap<>();
      }
    }
  }

  /**
   * Represents a transmissibility connection between two compartments.
   */
  public static class TransmissibilityConnection implements Serializable {
    private static final long serialVersionUID = 1L;

    /** First compartment name. */
    public String compartment1;
    /** Second compartment name. */
    public String compartment2;
    /** Transmissibility (Sm3/day/bar). */
    public double transmissibility;
    /** Current inter-zone flow rate (Sm3/day), positive = from comp1 to comp2. */
    public double currentFlowRate;

    /**
     * Creates a transmissibility connection.
     *
     * @param comp1 first compartment name
     * @param comp2 second compartment name
     * @param transmissibility transmissibility value (Sm3/day/bar)
     */
    public TransmissibilityConnection(String comp1, String comp2, double transmissibility) {
      this.compartment1 = comp1;
      this.compartment2 = comp2;
      this.transmissibility = transmissibility;
    }
  }

  /**
   * An injection rate with its own injection fluid (for example injected gas whose composition differs from the
   * compartment fluid).
   */
  public static class FluidInjectionRate implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Injector well name. */
    public String wellName;
    /** Injection rate at standard conditions (Sm3/day). */
    public double rateSm3day;
    /** Injection fluid. */
    public SystemInterface fluid;
    /** Cached formation volume factor per pressure band (rm3/Sm3). */
    public Map<Long, Double> fvfCache = new HashMap<>();

    /**
     * Creates an injection rate with an injection fluid.
     *
     * @param wellName injector well name
     * @param rateSm3day injection rate at standard conditions (Sm3/day)
     * @param fluid injection fluid
     */
    public FluidInjectionRate(String wellName, double rateSm3day, SystemInterface fluid) {
      this.wellName = wellName;
      this.rateSm3day = rateSm3day;
      this.fluid = fluid;
    }
  }

  /** Standard temperature for surface volumes (K). */
  private static final double STANDARD_TEMPERATURE = ThermodynamicConstantsInterface.standardStateTemperature;
  /** Standard pressure for surface volumes (bara). */
  private static final double STANDARD_PRESSURE = ThermodynamicConstantsInterface.referencePressure;

  private List<Compartment> compartments = new ArrayList<>();
  private List<TransmissibilityConnection> connections = new ArrayList<>();
  private Map<String, Integer> compartmentIndex = new HashMap<>();
  private double simulationTime = 0.0; // Cumulative time (seconds)
  private volatile double fvfPressureBand = 1.0; // bar

  /**
   * Restore the default cache band when reading a serialized pre-FVF reservoir.
   *
   * @param in serialized object stream
   * @throws IOException if the stream cannot be read
   * @throws ClassNotFoundException if a serialized class cannot be resolved
   */
  private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
    in.defaultReadObject();
    if (fvfPressureBand == 0.0) {
      fvfPressureBand = 1.0;
    }
  }

  /**
   * Creates a multi-compartment reservoir model.
   *
   * @param name reservoir name
   */
  public MultiCompartmentReservoir(String name) {
    super(name);
  }

  /**
   * Add a reservoir compartment.
   *
   * @param name compartment identifier
   * @param fluid NeqSim fluid system for this compartment
   * @param poreVolume pore volume (m³)
   * @param pressure initial pressure (bara)
   */
  public void addCompartment(String name, SystemInterface fluid, double poreVolume, double pressure) {
    compartmentIndex.put(name, compartments.size());
    compartments.add(new Compartment(name, fluid, poreVolume, pressure));
  }

  /**
   * Set total compressibility for a compartment.
   *
   * @param compartmentName compartment name
   * @param compressibility total compressibility (1/bar)
   */
  public void setCompressibility(String compartmentName, double compressibility) {
    Compartment comp = getCompartment(compartmentName);
    if (comp != null) {
      comp.totalCompressibility = compressibility;
    }
  }

  /**
   * Set transmissibility between two compartments.
   *
   * @param name1 first compartment name
   * @param name2 second compartment name
   * @param transmissibility inter-zone transmissibility (Sm3/day/bar)
   */
  public void setTransmissibility(String name1, String name2, double transmissibility) {
    // Check if connection already exists and update
    for (TransmissibilityConnection conn : connections) {
      if ((conn.compartment1.equals(name1) && conn.compartment2.equals(name2))
          || (conn.compartment1.equals(name2) && conn.compartment2.equals(name1))) {
        conn.transmissibility = transmissibility;
        return;
      }
    }
    connections.add(new TransmissibilityConnection(name1, name2, transmissibility));
  }

  /**
   * Add a reservoir-volume-equivalent injection rate to a compartment.
   *
   * <p>
   * The rate enters the material balance unchanged (no formation-volume-factor conversion). Use
   * {@link #addInjectionRate(String, String, double, String)} for surface rates.
   * </p>
   *
   * @param wellName injector well name (for tracking)
   * @param compartmentName compartment receiving injection
   * @param rateSm3day reservoir-volume-equivalent injection rate (treated as rm3/day)
   */
  public void addInjectionRate(String wellName, String compartmentName, double rateSm3day) {
    Compartment comp = getCompartment(compartmentName);
    if (comp != null) {
      comp.netInjectionRate += rateSm3day;
    }
  }

  /**
   * Add a reservoir-volume-equivalent production rate from a compartment.
   *
   * <p>
   * The rate enters the material balance unchanged (no formation-volume-factor conversion). Use
   * {@link #addProductionRate(String, String, double, String)} for surface rates.
   * </p>
   *
   * @param wellName producer well name (for tracking)
   * @param compartmentName compartment being produced
   * @param rateSm3day reservoir-volume-equivalent production rate (treated as rm3/day)
   */
  public void addProductionRate(String wellName, String compartmentName, double rateSm3day) {
    Compartment comp = getCompartment(compartmentName);
    if (comp != null) {
      comp.netProductionRate += rateSm3day;
    }
  }

  /**
   * Set the reservoir-volume-equivalent injection rate for a compartment (replaces any previous legacy rate;
   * phase-aware rates are not affected).
   *
   * @param compartmentName compartment name
   * @param rateSm3day reservoir-volume-equivalent injection rate (treated as rm3/day)
   */
  public void setInjectionRate(String compartmentName, double rateSm3day) {
    Compartment comp = getCompartment(compartmentName);
    if (comp != null) {
      comp.netInjectionRate = rateSm3day;
    }
  }

  /**
   * Set the reservoir-volume-equivalent production rate for a compartment (replaces any previous legacy rate;
   * phase-aware rates are not affected).
   *
   * @param compartmentName compartment name
   * @param rateSm3day reservoir-volume-equivalent production rate (treated as rm3/day)
   */
  public void setProductionRate(String compartmentName, double rateSm3day) {
    Compartment comp = getCompartment(compartmentName);
    if (comp != null) {
      comp.netProductionRate = rateSm3day;
    }
  }

  /**
   * Add a phase-aware production surface rate from a compartment.
   *
   * <p>
   * The surface rate is converted to reservoir m3/day at the compartment pressure and temperature in every timestep:
   * oil with Bo, gas with Bg and water with Bw.
   * </p>
   *
   * @param wellName producer well name (for tracking)
   * @param compartmentName compartment being produced
   * @param rateSm3day production rate at standard conditions (Sm3/day of stock-tank oil, standard gas or water)
   * @param phase produced phase: "oil", "gas" or "water"
   * @throws IllegalArgumentException if the phase is not "oil", "gas" or "water"
   */
  public void addProductionRate(String wellName, String compartmentName, double rateSm3day, String phase) {
    int idx = phaseIndex(phase);
    Compartment comp = getCompartment(compartmentName);
    if (comp != null) {
      comp.phaseProductionRates[idx] += rateSm3day;
    }
  }

  /**
   * Add a phase-aware injection surface rate to a compartment.
   *
   * <p>
   * Injected gas uses the Bg of the gas liberated from the compartment fluid at standard conditions. Use
   * {@link #addInjectionRate(String, String, double, SystemInterface)} when the injection gas composition differs.
   * </p>
   *
   * @param wellName injector well name (for tracking)
   * @param compartmentName compartment receiving injection
   * @param rateSm3day injection rate at standard conditions (Sm3/day)
   * @param phase injected phase: "oil", "gas" or "water"
   * @throws IllegalArgumentException if the phase is not "oil", "gas" or "water"
   */
  public void addInjectionRate(String wellName, String compartmentName, double rateSm3day, String phase) {
    int idx = phaseIndex(phase);
    Compartment comp = getCompartment(compartmentName);
    if (comp != null) {
      comp.phaseInjectionRates[idx] += rateSm3day;
    }
  }

  /**
   * Add an injection surface rate of a given injection fluid to a compartment.
   *
   * <p>
   * The reservoir volume rate is the standard rate times the ratio of the molar volume of the injection fluid at the
   * compartment pressure and temperature to its molar volume at standard conditions (15 C, 1.01325 bara). A fixed gas
   * factor set with {@link #setFormationVolumeFactor(String, String, double)} overrides this flash. The fluid is cloned
   * and is not modified.
   * </p>
   *
   * @param wellName injector well name (for tracking)
   * @param compartmentName compartment receiving injection
   * @param rateSm3day injection rate at standard conditions (Sm3/day)
   * @param injectionFluid injection fluid with mixing rule set
   * @throws IllegalArgumentException if the injection fluid is null
   */
  public void addInjectionRate(String wellName, String compartmentName, double rateSm3day,
      SystemInterface injectionFluid) {
    if (injectionFluid == null) {
      throw new IllegalArgumentException("Injection fluid must not be null for well " + wellName);
    }
    Compartment comp = getCompartment(compartmentName);
    if (comp != null) {
      comp.fluidInjectionRates.add(new FluidInjectionRate(wellName, rateSm3day, injectionFluid.clone()));
    }
  }

  /**
   * Remove all legacy and phase-aware production and injection rates from a compartment.
   *
   * @param compartmentName compartment name
   */
  public void clearRates(String compartmentName) {
    Compartment comp = getCompartment(compartmentName);
    if (comp != null) {
      comp.netInjectionRate = 0.0;
      comp.netProductionRate = 0.0;
      comp.phaseProductionRates = new double[3];
      comp.phaseInjectionRates = new double[3];
      comp.fluidInjectionRates.clear();
    }
  }

  /**
   * Fix the formation volume factor of a phase in a compartment, bypassing the flash calculation.
   *
   * @param compartmentName compartment name
   * @param phase phase: "oil", "gas" or "water"
   * @param value formation volume factor (rm3/Sm3); Double.NaN removes the override
   * @throws IllegalArgumentException if the phase is unknown or the value is neither finite positive nor NaN
   */
  public void setFormationVolumeFactor(String compartmentName, String phase, double value) {
    int idx = phaseIndex(phase);
    if (!Double.isNaN(value) && (!Double.isFinite(value) || !(value > 0.0))) {
      throw new IllegalArgumentException("Formation volume factor must be finite and positive, got " + value);
    }
    Compartment comp = getCompartment(compartmentName);
    if (comp != null) {
      comp.fixedFormationVolumeFactors[idx] = value;
    }
  }

  /**
   * Set the pressure band used to cache flash-based formation volume factors.
   *
   * <p>
   * Factors are recomputed when the compartment pressure moves into a new band. Smaller bands are more accurate and
   * slower.
   * </p>
   *
   * @param bandBar pressure band width (bar)
   * @throws IllegalArgumentException if the band is not finite and positive
   */
  public void setFvfPressureBand(double bandBar) {
    if (!Double.isFinite(bandBar) || !(bandBar > 0.0)) {
      throw new IllegalArgumentException("Pressure band must be finite and positive, got " + bandBar);
    }
    fvfPressureBand = bandBar;
    for (Compartment comp : compartments) {
      comp.fvfCache.clear();
      for (FluidInjectionRate inj : comp.fluidInjectionRates) {
        inj.fvfCache.clear();
      }
    }
  }

  /**
   * Get the formation volume factor of a phase in a compartment at its current pressure and temperature.
   *
   * @param compartmentName compartment name
   * @param phase phase: "oil", "gas" or "water"
   * @return formation volume factor (rm3/Sm3), or NaN if the compartment is not found
   * @throws IllegalArgumentException if the phase is unknown
   */
  public double getFormationVolumeFactor(String compartmentName, String phase) {
    int idx = phaseIndex(phase);
    Compartment comp = getCompartment(compartmentName);
    if (comp == null) {
      return Double.NaN;
    }
    return getFvf(comp, idx);
  }

  /**
   * Get the total production reservoir-volume rate (voidage) of a compartment in the last timestep, including legacy
   * reservoir-volume-equivalent rates.
   *
   * @param compartmentName compartment name
   * @param unit rate unit: "rm3/day" (default) or "rm3/s"
   * @return voidage rate
   */
  public double getVoidageRate(String compartmentName, String unit) {
    Compartment comp = getCompartment(compartmentName);
    if (comp == null) {
      return 0.0;
    }
    return convertReservoirRate(comp.lastProductionReservoirRate, unit);
  }

  /**
   * Get the total injection reservoir-volume rate of a compartment in the last timestep, including legacy
   * reservoir-volume-equivalent rates.
   *
   * @param compartmentName compartment name
   * @param unit rate unit: "rm3/day" (default) or "rm3/s"
   * @return injection reservoir-volume rate
   */
  public double getInjectionReservoirRate(String compartmentName, String unit) {
    Compartment comp = getCompartment(compartmentName);
    if (comp == null) {
      return 0.0;
    }
    return convertReservoirRate(comp.lastInjectionReservoirRate, unit);
  }

  /**
   * Get the voidage replacement ratio (injection reservoir volume over production reservoir volume) of a compartment in
   * the last timestep.
   *
   * @param compartmentName compartment name
   * @return voidage replacement ratio, or NaN if there was no production in the last timestep
   */
  public double getVoidageReplacementRatio(String compartmentName) {
    Compartment comp = getCompartment(compartmentName);
    if (comp == null || comp.lastProductionReservoirRate <= 0.0) {
      return Double.NaN;
    }
    return comp.lastInjectionReservoirRate / comp.lastProductionReservoirRate;
  }

  /**
   * Convert a reservoir volume rate from rm3/day to the requested unit.
   *
   * @param rateRm3day rate in rm3/day
   * @param unit requested unit: "rm3/day" or "rm3/s"
   * @return converted rate
   */
  private static double convertReservoirRate(double rateRm3day, String unit) {
    if ("rm3/s".equalsIgnoreCase(unit)) {
      return rateRm3day / 86400.0;
    }
    return rateRm3day;
  }

  /**
   * Map a phase name to its rate index.
   *
   * @param phase phase name: "oil", "gas" or "water"
   * @return index oil=0, gas=1, water=2
   * @throws IllegalArgumentException if the phase is unknown
   */
  private static int phaseIndex(String phase) {
    String p = phase == null ? "" : phase.trim().toLowerCase();
    if ("oil".equals(p)) {
      return 0;
    } else if ("gas".equals(p)) {
      return 1;
    } else if ("water".equals(p)) {
      return 2;
    }
    throw new IllegalArgumentException("Phase must be \"oil\", \"gas\" or \"water\", got " + phase);
  }

  /**
   * Sum the phase-aware production rates of a compartment as reservoir volume.
   *
   * @param comp compartment
   * @return production reservoir-volume rate (rm3/day)
   */
  private double getPhaseProductionReservoirRate(Compartment comp) {
    double total = 0.0;
    for (int i = 0; i < 3; i++) {
      if (comp.phaseProductionRates[i] != 0.0) {
        total += comp.phaseProductionRates[i] * getFvf(comp, i);
      }
    }
    return total;
  }

  /**
   * Sum the phase-aware and fluid-specific injection rates of a compartment as reservoir volume.
   *
   * @param comp compartment
   * @return injection reservoir-volume rate (rm3/day)
   */
  private double getPhaseInjectionReservoirRate(Compartment comp) {
    double total = 0.0;
    for (int i = 0; i < 3; i++) {
      if (comp.phaseInjectionRates[i] != 0.0) {
        total += comp.phaseInjectionRates[i] * getFvf(comp, i);
      }
    }
    for (FluidInjectionRate inj : comp.fluidInjectionRates) {
      if (inj.rateSm3day != 0.0) {
        total += inj.rateSm3day * getInjectionFluidFvf(comp, inj);
      }
    }
    return total;
  }

  /**
   * Get the formation volume factor of a phase for a compartment at its current pressure.
   *
   * @param comp compartment
   * @param idx phase index oil=0, gas=1, water=2
   * @return formation volume factor (rm3/Sm3)
   */
  private double getFvf(Compartment comp, int idx) {
    double fixed = comp.fixedFormationVolumeFactors[idx];
    if (!Double.isNaN(fixed)) {
      return fixed;
    }
    if (idx == 2) {
      return comp.waterFormationVolumeFactor;
    }
    long band = Math.round(comp.pressure / fvfPressureBand);
    double[] factors = comp.fvfCache.get(band);
    if (factors == null) {
      factors = flashCompartmentFvf(comp);
      comp.fvfCache.put(band, factors);
    }
    return factors[idx];
  }

  /**
   * Get the formation volume factor of an injection fluid at the compartment pressure and temperature.
   *
   * @param comp compartment
   * @param inj injection rate with fluid
   * @return formation volume factor (rm3/Sm3)
   */
  private double getInjectionFluidFvf(Compartment comp, FluidInjectionRate inj) {
    double fixed = comp.fixedFormationVolumeFactors[1];
    if (!Double.isNaN(fixed)) {
      return fixed;
    }
    long band = Math.round(comp.pressure / fvfPressureBand);
    Double value = inj.fvfCache.get(band);
    if (value == null) {
      double temperature = comp.fluid != null ? comp.fluid.getTemperature() : inj.fluid.getTemperature();
      value = molarVolumeRatio(inj.fluid, temperature, comp.pressure);
      inj.fvfCache.put(band, value);
    }
    return value;
  }

  /**
   * Flash the compartment fluid at reservoir and standard conditions to obtain Bo and Bg.
   *
   * @param comp compartment
   * @return array {Bo, Bg} (rm3/Sm3)
   */
  private double[] flashCompartmentFvf(Compartment comp) {
    double bgIdeal = idealGasFvf(comp.fluid != null ? comp.fluid.getTemperature() : STANDARD_TEMPERATURE,
        comp.pressure);
    if (comp.fluid == null) {
      logger.warn("Compartment {} has no fluid; using Bo=1.0 and ideal-gas Bg", comp.name);
      return new double[] {1.0, bgIdeal};
    }
    double temperature = comp.fluid.getTemperature();
    double bo = 1.0;
    double bg = bgIdeal;
    try {
      SystemInterface reservoirFluid = comp.fluid.clone();
      reservoirFluid.setTemperature(temperature);
      reservoirFluid.setPressure(comp.pressure);
      new ThermodynamicOperations(reservoirFluid).TPflash();
      double reservoirVolume = reservoirFluid.getVolume("m3");

      SystemInterface standardFluid = comp.fluid.clone();
      standardFluid.setTemperature(STANDARD_TEMPERATURE);
      standardFluid.setPressure(STANDARD_PRESSURE);
      new ThermodynamicOperations(standardFluid).TPflash();

      if (standardFluid.hasPhaseType("oil")) {
        double stockTankOilVolume = standardFluid.getPhaseOfType("oil").getVolume("m3");
        if (stockTankOilVolume > 0.0) {
          bo = reservoirVolume / stockTankOilVolume;
        }
      } else {
        logger.warn("Compartment {} fluid has no stock-tank oil; using Bo=1.0", comp.name);
      }

      for (int k = 0; k < standardFluid.getNumberOfPhases(); k++) {
        if (standardFluid.getPhase(k).getType() == PhaseType.GAS) {
          SystemInterface separatorGas = standardFluid.phaseToSystem(k);
          bg = molarVolumeRatio(separatorGas, temperature, comp.pressure);
          break;
        }
      }
    } catch (Exception ex) {
      logger.error("Formation volume factor flash failed for compartment {}: {}", comp.name, ex.getMessage());
    }
    return new double[] {bo, bg};
  }

  /**
   * Ratio of the molar volume of a fluid at given conditions to its molar volume at standard conditions.
   *
   * @param fluid fluid (cloned, not modified)
   * @param temperature temperature (K)
   * @param pressure pressure (bara)
   * @return volume ratio (rm3/Sm3)
   */
  private static double molarVolumeRatio(SystemInterface fluid, double temperature, double pressure) {
    SystemInterface atReservoir = fluid.clone();
    atReservoir.setTemperature(temperature);
    atReservoir.setPressure(pressure);
    new ThermodynamicOperations(atReservoir).TPflash();
    double vReservoir = atReservoir.getVolume("m3/mol");

    SystemInterface atStandard = fluid.clone();
    atStandard.setTemperature(STANDARD_TEMPERATURE);
    atStandard.setPressure(STANDARD_PRESSURE);
    new ThermodynamicOperations(atStandard).TPflash();
    double vStandard = atStandard.getVolume("m3/mol");
    if (!(vStandard > 0.0)) {
      return idealGasFvf(temperature, pressure);
    }
    return vReservoir / vStandard;
  }

  /**
   * Ideal-gas formation volume factor relative to standard conditions.
   *
   * @param temperature temperature (K)
   * @param pressure pressure (bara)
   * @return ideal-gas Bg (rm3/Sm3)
   */
  private static double idealGasFvf(double temperature, double pressure) {
    return temperature * STANDARD_PRESSURE / (STANDARD_TEMPERATURE * pressure);
  }

  /**
   * Advance the reservoir state by one timestep using explicit Euler integration.
   *
   * <p>
   * For each compartment the pressure update is: dP_i = dt / (V_i * ct_i) * (q_inj,i - q_prod,i + SUM(T_ij * (P_j -
   * P_i)))
   * </p>
   *
   * @param dtSeconds timestep size (seconds)
   */
  public void runTimeStep(double dtSeconds) {
    double dtDays = dtSeconds / 86400.0;
    int n = compartments.size();

    // Calculate inter-zone flows
    for (TransmissibilityConnection conn : connections) {
      Integer idx1 = compartmentIndex.get(conn.compartment1);
      Integer idx2 = compartmentIndex.get(conn.compartment2);
      if (idx1 != null && idx2 != null) {
        double p1 = compartments.get(idx1).pressure;
        double p2 = compartments.get(idx2).pressure;
        conn.currentFlowRate = conn.transmissibility * (p1 - p2); // Sm3/day
      }
    }

    // Compute pressure changes for each compartment
    double[] dpdt = new double[n];
    for (int i = 0; i < n; i++) {
      Compartment comp = compartments.get(i);
      double injectionReservoirRate = comp.netInjectionRate + getPhaseInjectionReservoirRate(comp);
      double productionReservoirRate = comp.netProductionRate + getPhaseProductionReservoirRate(comp);
      comp.lastInjectionReservoirRate = injectionReservoirRate;
      comp.lastProductionReservoirRate = productionReservoirRate;
      double netFlow = injectionReservoirRate - productionReservoirRate; // rm3/day

      // Add inter-zone flows
      for (TransmissibilityConnection conn : connections) {
        Integer idx1 = compartmentIndex.get(conn.compartment1);
        Integer idx2 = compartmentIndex.get(conn.compartment2);
        if (idx1 != null && idx2 != null) {
          if (idx1 == i) {
            // Flow leaving compartment1 into compartment2 (positive reduces
            // pressure)
            netFlow -= conn.currentFlowRate;
          } else if (idx2 == i) {
            // Flow entering compartment2 from compartment1 (positive increases
            // pressure)
            netFlow += conn.currentFlowRate;
          }
        }
      }

      // dP/dt = netFlow / (V * ct) [bar/day]
      if (comp.poreVolume > 0 && comp.totalCompressibility > 0) {
        dpdt[i] = netFlow / (comp.poreVolume * comp.totalCompressibility);
      }
    }

    // Update pressures (explicit Euler)
    for (int i = 0; i < n; i++) {
      compartments.get(i).pressure += dpdt[i] * dtDays;
    }

    simulationTime += dtSeconds;
  }

  /**
   * Get the current pressure of a compartment.
   *
   * @param name compartment name
   * @param unit pressure unit ("bara", "psia")
   * @return current pressure
   */
  public double getCompartmentPressure(String name, String unit) {
    Compartment comp = getCompartment(name);
    if (comp == null) {
      return 0.0;
    }
    if ("psia".equalsIgnoreCase(unit)) {
      return comp.pressure / 0.0689476;
    }
    return comp.pressure;
  }

  /**
   * Get the inter-zone flow rate between two compartments.
   *
   * @param name1 first compartment name
   * @param name2 second compartment name
   * @param unit flow rate unit ("Sm3/day")
   * @return flow rate (positive = from name1 to name2)
   */
  public double getInterZoneFlowRate(String name1, String name2, String unit) {
    for (TransmissibilityConnection conn : connections) {
      if (conn.compartment1.equals(name1) && conn.compartment2.equals(name2)) {
        return conn.currentFlowRate;
      } else if (conn.compartment1.equals(name2) && conn.compartment2.equals(name1)) {
        return -conn.currentFlowRate;
      }
    }
    return 0.0;
  }

  /**
   * Get the number of compartments.
   *
   * @return number of compartments
   */
  public int getNumberOfCompartments() {
    return compartments.size();
  }

  /**
   * Get the cumulative simulation time.
   *
   * @param unit time unit ("s", "days", "years")
   * @return cumulative simulation time
   */
  public double getSimulationTime(String unit) {
    if ("days".equalsIgnoreCase(unit)) {
      return simulationTime / 86400.0;
    } else if ("years".equalsIgnoreCase(unit)) {
      return simulationTime / (86400.0 * 365.25);
    }
    return simulationTime; // seconds
  }

  /**
   * Get the fluid in a compartment.
   *
   * @param name compartment name
   * @return SystemInterface for the compartment, or null
   */
  public SystemInterface getCompartmentFluid(String name) {
    Compartment comp = getCompartment(name);
    return comp != null ? comp.fluid : null;
  }

  /**
   * Get a compartment by name.
   *
   * @param name compartment name
   * @return Compartment or null if not found
   */
  private Compartment getCompartment(String name) {
    Integer idx = compartmentIndex.get(name);
    if (idx != null) {
      return compartments.get(idx);
    }
    logger.warn("Compartment not found: {}", name);
    return null;
  }

  /**
   * Reset all compartment pressures to initial values.
   */
  public void reset() {
    for (Compartment comp : compartments) {
      comp.pressure = comp.initialPressure;
      comp.lastInjectionReservoirRate = 0.0;
      comp.lastProductionReservoirRate = 0.0;
    }
    for (TransmissibilityConnection conn : connections) {
      conn.currentFlowRate = 0.0;
    }
    simulationTime = 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    // Single steady-state run: just compute inter-zone flows at current pressures
    for (TransmissibilityConnection conn : connections) {
      Integer idx1 = compartmentIndex.get(conn.compartment1);
      Integer idx2 = compartmentIndex.get(conn.compartment2);
      if (idx1 != null && idx2 != null) {
        double p1 = compartments.get(idx1).pressure;
        double p2 = compartments.get(idx2).pressure;
        conn.currentFlowRate = conn.transmissibility * (p1 - p2);
      }
    }
  }
}

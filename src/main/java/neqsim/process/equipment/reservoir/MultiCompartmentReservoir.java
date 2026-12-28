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
 * <h2>Total compressibility</h2>
 * <p>
 * The total compressibility is taken from the compartment fluid at the current pressure and updated as the pressure
 * changes, plus the pore (rock) compressibility ({@link #setRockCompressibility(String, double)}, default 4e-5 1/bar).
 * A value given with {@link #setCompressibility(String, double)} is used instead and is held constant. Typical values
 * are 1e-4 1/bar for oil and about 1/p for gas (0.0033 1/bar at 250 bara). SRK gives liquid water a compressibility of
 * about half the right value, so use a CPA fluid for an aquifer or give the total value (about 9e-5 1/bar with rock).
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
 *   double flow = reservoir.getInterZoneFlowRate("Target Sand", "Thief Zone", "rm3/day");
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
    /** Total compressibility (1/bar). Updated from the fluid in every step unless the user has fixed it. */
    public double totalCompressibility;
    /** True when the user has fixed the total compressibility, so that it is not taken from the fluid. */
    public boolean compressibilityFixed = false;
    /** Pore (rock) compressibility added to the fluid compressibility when the total is not fixed (1/bar). */
    public double rockCompressibility = DEFAULT_ROCK_COMPRESSIBILITY;
    /** Cached pressure-volume relation of the fluid per pressure band. */
    private transient Map<Long, LocalVolumeLaw> volumeLawCache = new HashMap<>();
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
    /** Cached flash results per pressure band: {Bo, Bg times pressure (bar)}. */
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
      this.totalCompressibility = OIL_TOTAL_COMPRESSIBILITY; // Used only when there is no fluid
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
      volumeLawCache = new HashMap<>();
    }
  }

  /**
   * Pressure-volume relation of a fluid close to one pressure, written as the power law V = V0 * (p / p0)^(-n).
   *
   * <p>
   * The exponent n equals the fluid compressibility times the pressure. It is close to 1 for a gas and close to 0 for a
   * liquid, and it changes slowly with pressure. One flash result can therefore serve a whole pressure band, also at
   * low pressure where the gas compressibility itself (about 1/p) changes much within the band.
   * </p>
   */
  private static final class LocalVolumeLaw {
    private final double referencePressure;
    private final double referenceMolarVolume;
    private final double exponent;

    /**
     * Creates the relation.
     *
     * @param referencePressure pressure p0 (bara)
     * @param referenceMolarVolume molar volume at p0 (m3/mol)
     * @param exponent exponent n (-)
     */
    private LocalVolumeLaw(double referencePressure, double referenceMolarVolume, double exponent) {
      this.referencePressure = referencePressure;
      this.referenceMolarVolume = referenceMolarVolume;
      this.exponent = exponent;
    }

    /**
     * Get the fluid compressibility -(1/V) dV/dp.
     *
     * @param pressure pressure (bara)
     * @return fluid compressibility (1/bar)
     */
    private double compressibilityAt(double pressure) {
      return exponent / pressure;
    }

    /**
     * Get the molar volume.
     *
     * @param pressure pressure (bara)
     * @return molar volume (m3/mol)
     */
    private double molarVolumeAt(double pressure) {
      return referenceMolarVolume * Math.pow(pressure / referencePressure, -exponent);
    }
  }

  /** Rates and pressure derivatives of the whole model at one point in time. */
  private static final class Rates {
    private final double[] injection;
    private final double[] production;
    private final double[] interZone;
    private final double[] pressureDerivative;
    /** Relaxation rate of each compartment towards its neighbours (1/day). It limits the stable step. */
    private final double[] relaxationRate;

    /**
     * Creates empty rates.
     *
     * @param numberOfCompartments number of compartments
     * @param numberOfConnections number of connections
     */
    private Rates(int numberOfCompartments, int numberOfConnections) {
      injection = new double[numberOfCompartments];
      production = new double[numberOfCompartments];
      interZone = new double[numberOfConnections];
      pressureDerivative = new double[numberOfCompartments];
      relaxationRate = new double[numberOfCompartments];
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
    /** Transmissibility (rm3/day/bar). */
    public double transmissibility;
    /** Mean inter-zone flow in the last timestep (rm3/day at the upstream pressure), positive = comp1 to comp2. */
    public double currentFlowRate;

    /**
     * Creates a transmissibility connection.
     *
     * @param comp1 first compartment name
     * @param comp2 second compartment name
     * @param transmissibility transmissibility value (rm3/day/bar)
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
    /** Cached formation volume factor times pressure (bar rm3/Sm3) per pressure band. */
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

  /** Total compressibility used for a compartment without fluid (1/bar), typical for an oil reservoir. */
  private static final double OIL_TOTAL_COMPRESSIBILITY = 1.0e-4;
  /** Default pore compressibility (1/bar), typical for a consolidated sandstone. */
  private static final double DEFAULT_ROCK_COMPRESSIBILITY = 4.0e-5;
  /** Relative pressure offsets tried when the fluid compressibility is taken from two flashes. */
  private static final double[] COMPRESSIBILITY_PRESSURE_OFFSETS = {0.01, 0.03};
  /** Largest relative pressure change of a compartment in one internal step. */
  private static final double MAX_RELATIVE_PRESSURE_CHANGE = 0.01;
  /** Largest product of internal step and relaxation rate. At 0.5 or less explicit Euler cannot oscillate. */
  private static final double MAX_RELAXATION_PER_STEP = 0.5;
  /** Lowest pressure that production can take a compartment to (bara). */
  private static final double MINIMUM_PRESSURE = 1.0;
  /** Largest number of internal steps in one call of runTimeStep. */
  private static final int MAX_INTERNAL_STEPS = 1000000;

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
   * Fix the total compressibility (fluid plus rock) of a compartment.
   *
   * <p>
   * The value is held constant through the run. Without this call it is taken from the compartment fluid and follows
   * the pressure. Typical values are 1e-4 1/bar for oil and about 1/p for gas. The gas value roughly doubles when the
   * pressure halves, so do not fix it for a gas compartment that is depleted.
   * </p>
   *
   * @param compartmentName compartment name
   * @param compressibility total compressibility (1/bar); Double.NaN goes back to the value from the fluid
   * @throws IllegalArgumentException if the value is neither finite positive nor NaN
   */
  public void setCompressibility(String compartmentName, double compressibility) {
    if (!Double.isNaN(compressibility) && (!Double.isFinite(compressibility) || !(compressibility > 0.0))) {
      throw new IllegalArgumentException("Total compressibility must be finite and positive, got " + compressibility);
    }
    Compartment comp = getCompartment(compartmentName);
    if (comp != null) {
      comp.compressibilityFixed = !Double.isNaN(compressibility);
      comp.totalCompressibility = comp.compressibilityFixed ? compressibility : OIL_TOTAL_COMPRESSIBILITY;
    }
  }

  /**
   * Set the pore (rock) compressibility that is added to the compressibility of the compartment fluid.
   *
   * <p>
   * Not used when the total compressibility is fixed with {@link #setCompressibility(String, double)}.
   * </p>
   *
   * @param compartmentName compartment name
   * @param compressibility pore compressibility (1/bar), 0 for a rigid rock
   * @throws IllegalArgumentException if the value is negative or not finite
   */
  public void setRockCompressibility(String compartmentName, double compressibility) {
    if (!Double.isFinite(compressibility) || compressibility < 0.0) {
      throw new IllegalArgumentException(
          "Rock compressibility must be finite and not negative, got " + compressibility);
    }
    Compartment comp = getCompartment(compartmentName);
    if (comp != null) {
      comp.rockCompressibility = compressibility;
    }
  }

  /**
   * Get the total compressibility of a compartment at its current pressure.
   *
   * @param compartmentName compartment name
   * @return total compressibility (1/bar), or NaN if the compartment is not found
   * @throws IllegalStateException if it cannot be calculated from the compartment fluid
   */
  public double getTotalCompressibility(String compartmentName) {
    Compartment comp = getCompartment(compartmentName);
    return comp == null ? Double.NaN : updateTotalCompressibility(comp);
  }

  /**
   * Set transmissibility between two compartments.
   *
   * @param name1 first compartment name
   * @param name2 second compartment name
   * @param transmissibility inter-zone transmissibility (rm3/day/bar)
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
      comp.volumeLawCache.clear();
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
    // Bg is close to proportional to 1/p, so Bg times pressure is what stays constant within a band.
    return idx == 1 ? factors[1] / comp.pressure : factors[idx];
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
    Double factorTimesPressure = inj.fvfCache.get(band);
    if (factorTimesPressure == null) {
      double temperature = comp.fluid != null ? comp.fluid.getTemperature() : inj.fluid.getTemperature();
      factorTimesPressure = molarVolumeRatio(inj.fluid, temperature, comp.pressure) * comp.pressure;
      inj.fvfCache.put(band, factorTimesPressure);
    }
    return factorTimesPressure / comp.pressure;
  }

  /**
   * Flash the compartment fluid at reservoir and standard conditions to obtain Bo and Bg.
   *
   * @param comp compartment
   * @return array {Bo (rm3/Sm3), Bg times pressure (bar rm3/Sm3)}
   */
  private double[] flashCompartmentFvf(Compartment comp) {
    double bgIdeal = idealGasFvf(comp.fluid != null ? comp.fluid.getTemperature() : STANDARD_TEMPERATURE,
        comp.pressure);
    if (comp.fluid == null) {
      logger.warn("Compartment {} has no fluid; using Bo=1.0 and ideal-gas Bg", comp.name);
      return new double[] {1.0, bgIdeal * comp.pressure};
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
    return new double[] {bo, bg * comp.pressure};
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
   * Update the total compressibility of a compartment from its fluid, unless the user has fixed it.
   *
   * <p>
   * A compartment without fluid (also one read from a file, because the fluid is not stored) keeps its last value.
   * </p>
   *
   * @param comp compartment
   * @return total compressibility (1/bar)
   */
  private double updateTotalCompressibility(Compartment comp) {
    if (!comp.compressibilityFixed && comp.fluid != null) {
      comp.totalCompressibility = getVolumeLaw(comp, comp.pressure).compressibilityAt(comp.pressure)
          + comp.rockCompressibility;
    }
    return comp.totalCompressibility;
  }

  /**
   * Get the cached pressure-volume relation of a compartment fluid for the band that holds a pressure.
   *
   * @param comp compartment with fluid
   * @param pressure pressure (bara)
   * @return pressure-volume relation
   */
  private LocalVolumeLaw getVolumeLaw(Compartment comp, double pressure) {
    long band = Math.round(pressure / fvfPressureBand);
    LocalVolumeLaw law = comp.volumeLawCache.get(band);
    if (law == null) {
      law = fitVolumeLaw(comp, pressure);
      comp.volumeLawCache.put(band, law);
    }
    return law;
  }

  /**
   * Fit the pressure-volume relation of a compartment fluid through one flash below and one above the pressure.
   *
   * <p>
   * The flashes are at constant composition, so gas that comes out of an oil below its bubble point is included. A
   * wider pressure interval is tried when the volume does not fall with pressure, for example at a phase boundary.
   * </p>
   *
   * @param comp compartment with fluid
   * @param pressure pressure (bara)
   * @return pressure-volume relation
   * @throws IllegalStateException if the flash does not give a volume that falls with pressure
   */
  private static LocalVolumeLaw fitVolumeLaw(Compartment comp, double pressure) {
    RuntimeException cause = null;
    for (double offset : COMPRESSIBILITY_PRESSURE_OFFSETS) {
      try {
        double volumeBelow = flashMolarVolume(comp.fluid, pressure / (1.0 + offset));
        double volumeAbove = flashMolarVolume(comp.fluid, pressure * (1.0 + offset));
        double exponent = Math.log(volumeBelow / volumeAbove) / (2.0 * Math.log1p(offset));
        if (Double.isFinite(exponent) && exponent >= 0.0) {
          // The two pressures lie symmetrically on a log scale, so the geometric mean is the volume at the middle.
          return new LocalVolumeLaw(pressure, Math.sqrt(volumeBelow * volumeAbove), exponent);
        }
      } catch (RuntimeException ex) {
        cause = ex;
      }
    }
    throw new IllegalStateException("Total compressibility of compartment " + comp.name
        + " cannot be calculated from its fluid at " + pressure + " bara; give it with setCompressibility", cause);
  }

  /**
   * Flash a fluid at its own temperature and a given pressure and return the molar volume.
   *
   * @param fluid fluid (cloned, not modified)
   * @param pressure pressure (bara)
   * @return molar volume (m3/mol)
   */
  private static double flashMolarVolume(SystemInterface fluid, double pressure) {
    SystemInterface flashed = fluid.clone();
    flashed.setPressure(pressure);
    new ThermodynamicOperations(flashed).TPflash();
    return flashed.getVolume("m3/mol");
  }

  /**
   * Advance the reservoir state by one timestep using explicit Euler integration with internal steps.
   *
   * <p>
   * For each compartment the pressure update is: dP_i = dt / (V_i * ct_i) * (q_inj,i - q_prod,i + SUM(T_ij * (P_j -
   * P_i)))
   * </p>
   * <p>
   * The timestep is divided so that no compartment pressure changes by more than 1 % in an internal step and so that
   * connected compartments cannot oscillate. Rates, formation volume factors and compressibility are updated in every
   * internal step. If the step fails, all pressures and the simulation time stay as they were before the call.
   * </p>
   *
   * @param dtSeconds timestep size (seconds)
   * @throws IllegalArgumentException if the timestep is negative or not finite
   * @throws IllegalStateException if production would take a compartment below 1 bara, if the compressibility cannot be
   * calculated from the fluid, or if the timestep needs too many internal steps
   */
  public void runTimeStep(double dtSeconds) {
    if (!Double.isFinite(dtSeconds) || dtSeconds < 0.0) {
      throw new IllegalArgumentException("Timestep must be finite and not negative, got " + dtSeconds + " s");
    }
    double[] startPressures = new double[compartments.size()];
    for (int i = 0; i < startPressures.length; i++) {
      startPressures[i] = compartments.get(i).pressure;
    }
    try {
      storeMeanRates(integrate(dtSeconds / 86400.0));
    } catch (RuntimeException ex) {
      for (int i = 0; i < startPressures.length; i++) {
        compartments.get(i).pressure = startPressures[i];
      }
      throw ex;
    }
    simulationTime += dtSeconds;
  }

  /**
   * Integrate the compartment pressures over a timestep.
   *
   * @param dtDays timestep (days)
   * @return time-averaged rates over the timestep
   */
  private Rates integrate(double dtDays) {
    Rates mean = new Rates(compartments.size(), connections.size());
    double remaining = dtDays;
    int steps = 0;
    do {
      if (++steps > MAX_INTERNAL_STEPS) {
        throw new IllegalStateException("Timestep of " + dtDays + " days needs more than " + MAX_INTERNAL_STEPS
            + " internal steps; use a shorter timestep, or join zones with a very high transmissibility");
      }
      Rates rates = calculateRates();
      double step = Math.min(remaining, largestInternalStep(rates));
      // A step that fills the whole timestep has weight 1, also when the timestep is zero.
      double weight = step == dtDays ? 1.0 : step / dtDays;
      addWeighted(mean.injection, rates.injection, weight);
      addWeighted(mean.production, rates.production, weight);
      addWeighted(mean.interZone, rates.interZone, weight);
      updatePressures(rates, step, dtDays - remaining);
      remaining -= step;
    } while (remaining > 0.0);
    return mean;
  }

  /**
   * Add weighted values to a sum.
   *
   * @param sum sum to add to
   * @param values values to add
   * @param weight weight of the values
   */
  private static void addWeighted(double[] sum, double[] values, double weight) {
    for (int i = 0; i < sum.length; i++) {
      sum[i] += weight * values[i];
    }
  }

  /**
   * Calculate well rates, inter-zone flows and pressure derivatives at the current pressures.
   *
   * @return rates (rm3/day) and pressure derivatives (bar/day)
   */
  private Rates calculateRates() {
    Rates rates = new Rates(compartments.size(), connections.size());
    double[] storage = new double[compartments.size()]; // V * ct (rm3/bar)
    double[] netFlow = new double[compartments.size()]; // rm3/day
    for (int i = 0; i < storage.length; i++) {
      Compartment comp = compartments.get(i);
      storage[i] = comp.poreVolume * updateTotalCompressibility(comp);
      rates.injection[i] = comp.netInjectionRate + getPhaseInjectionReservoirRate(comp);
      rates.production[i] = comp.netProductionRate + getPhaseProductionReservoirRate(comp);
      netFlow[i] = rates.injection[i] - rates.production[i];
    }
    addInterZoneFlows(rates, storage, netFlow);
    for (int i = 0; i < storage.length; i++) {
      // dP/dt = netFlow / (V * ct) [bar/day]
      rates.pressureDerivative[i] = storage[i] > 0.0 ? netFlow[i] / storage[i] : 0.0;
      if (!Double.isFinite(rates.pressureDerivative[i])) {
        throw new IllegalStateException("Pressure change of compartment " + compartments.get(i).name
            + " is not finite; check its rates, pore volume and fluid");
      }
    }
    return rates;
  }

  /**
   * Add the flow through each connection to the net flow of the two compartments.
   *
   * @param rates rates that receive the inter-zone flows and the relaxation rates
   * @param storage pore volume times total compressibility of each compartment (rm3/bar)
   * @param netFlow net flow into each compartment (rm3/day), updated here
   */
  private void addInterZoneFlows(Rates rates, double[] storage, double[] netFlow) {
    for (int k = 0; k < connections.size(); k++) {
      TransmissibilityConnection conn = connections.get(k);
      Integer first = compartmentIndex.get(conn.compartment1);
      Integer second = compartmentIndex.get(conn.compartment2);
      if (first == null || second == null) {
        continue;
      }
      double flow = conn.transmissibility * (compartments.get(first).pressure - compartments.get(second).pressure);
      rates.interZone[k] = flow;
      int upstream = flow >= 0.0 ? first : second;
      int downstream = flow >= 0.0 ? second : first;
      double expansion = getExpansionFactor(compartments.get(upstream), compartments.get(downstream));
      netFlow[upstream] -= Math.abs(flow);
      netFlow[downstream] += Math.abs(flow) * expansion;
      if (storage[upstream] > 0.0) {
        rates.relaxationRate[upstream] += conn.transmissibility / storage[upstream];
      }
      if (storage[downstream] > 0.0) {
        rates.relaxationRate[downstream] += conn.transmissibility * expansion / storage[downstream];
      }
    }
  }

  /**
   * Get the volume that one reservoir m3 of upstream fluid fills at the downstream pressure.
   *
   * <p>
   * Gas expands on its way to a compartment with lower pressure. Without this factor a leak between gas compartments
   * loses gas. The factor is 1 when the total compressibility of one of the two compartments is fixed, because the
   * balance is then the plain balance of reservoir volumes that the user asked for.
   * </p>
   *
   * @param upstream compartment that the fluid leaves
   * @param downstream compartment that the fluid enters
   * @return volume ratio (rm3 downstream per rm3 upstream)
   */
  private double getExpansionFactor(Compartment upstream, Compartment downstream) {
    if (upstream.compressibilityFixed || downstream.compressibilityFixed || upstream.fluid == null) {
      return 1.0;
    }
    return getVolumeLaw(upstream, downstream.pressure).molarVolumeAt(downstream.pressure)
        / getVolumeLaw(upstream, upstream.pressure).molarVolumeAt(upstream.pressure);
  }

  /**
   * Get the largest internal step that is accurate and stable for all compartments.
   *
   * @param rates current rates
   * @return largest internal step (days)
   */
  private double largestInternalStep(Rates rates) {
    double step = Double.POSITIVE_INFINITY;
    for (int i = 0; i < compartments.size(); i++) {
      double slope = Math.abs(rates.pressureDerivative[i]);
      if (slope > 0.0) {
        double allowedChange = MAX_RELATIVE_PRESSURE_CHANGE * Math.max(compartments.get(i).pressure, MINIMUM_PRESSURE);
        step = Math.min(step, allowedChange / slope);
      }
      if (rates.relaxationRate[i] > 0.0) {
        step = Math.min(step, MAX_RELAXATION_PER_STEP / rates.relaxationRate[i]);
      }
    }
    return step;
  }

  /**
   * Move all compartment pressures one internal step forward.
   *
   * @param rates current rates
   * @param step internal step (days)
   * @param elapsed time from the start of the timestep (days), used in the error message
   */
  private void updatePressures(Rates rates, double step, double elapsed) {
    for (int i = 0; i < compartments.size(); i++) {
      Compartment comp = compartments.get(i);
      double newPressure = comp.pressure + rates.pressureDerivative[i] * step;
      if (rates.pressureDerivative[i] < 0.0 && newPressure < MINIMUM_PRESSURE) {
        throw new IllegalStateException("Pressure of compartment " + comp.name + " falls below the minimum of "
            + MINIMUM_PRESSURE + " bara " + elapsed + " days into the timestep; reduce the production rate");
      }
      comp.pressure = newPressure;
    }
  }

  /**
   * Store the time-averaged rates of a completed timestep for the rate getters.
   *
   * @param mean time-averaged rates (rm3/day)
   */
  private void storeMeanRates(Rates mean) {
    for (int i = 0; i < compartments.size(); i++) {
      compartments.get(i).lastInjectionReservoirRate = mean.injection[i];
      compartments.get(i).lastProductionReservoirRate = mean.production[i];
    }
    for (int k = 0; k < connections.size(); k++) {
      connections.get(k).currentFlowRate = mean.interZone[k];
    }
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
   * Get the inter-zone flow rate between two compartments: the mean over the last timestep, or the flow at the current
   * pressures after {@link #run(UUID)}.
   *
   * @param name1 first compartment name
   * @param name2 second compartment name
   * @param unit not used; the flow is always in reservoir m3/day at the pressure of the upstream compartment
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

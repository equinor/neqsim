package neqsim.thermo.util;

import java.io.Serializable;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Recombines stock-tank oil, separator gas, lift gas and water into a wellstream at measured surface ratios.
 *
 * <p>
 * The constructor flashes a characterized reservoir fluid at standard conditions (15 C, 1.01325 bara) and keeps the oil
 * and gas compositions of that split. {@link #recombine(double, double, double)} then builds a wellstream with a chosen
 * gas-oil ratio and water cut, so one library fluid can follow the measured production ratios of a well. Lift gas is
 * given the composition of the separator gas, and the water is added as the component named {@code water}. Rates are
 * Sm3 at standard conditions; the molar flow of a wellstream is returned by {@link Wellstream#molarFlowRate(double)}.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class WellstreamRecombiner implements Serializable {
  private static final long serialVersionUID = 1000L;

  /** Standard temperature in K. */
  public static final double STANDARD_TEMPERATURE_K = 288.15;
  /** Standard pressure in bara. */
  public static final double STANDARD_PRESSURE_BARA = 1.01325;
  /** Universal gas constant in J/(mol K). */
  private static final double GAS_CONSTANT = 8.314462618;
  /** Moles of ideal gas per standard cubic metre. */
  public static final double MOL_PER_SM3_GAS = STANDARD_PRESSURE_BARA * 1.0e5 / (GAS_CONSTANT * STANDARD_TEMPERATURE_K);
  /** Molar mass of water in g/mol. */
  private static final double WATER_MOLAR_MASS = 18.01528;

  /** Reservoir fluid used as the template of every recombined wellstream. */
  private final SystemInterface template;
  /** Oil phase mole fractions at standard conditions. */
  private final double[] oilFractions;
  /** Gas phase mole fractions at standard conditions. */
  private final double[] gasFractions;
  /** Moles of stock-tank oil per Sm3. */
  private final double molesPerSm3Oil;
  /** Gas-oil ratio of the library fluid in Sm3/Sm3. */
  private final double libraryGor;
  /** Index of the water component, or -1 when the fluid has none. */
  private final int waterIndex;

  /**
   * Result of a recombination: the wellstream and the molar basis needed to convert rates.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Wellstream implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final SystemInterface fluid;
    private final double molesPerSm3Oil;
    private final double waterCut;
    private final double gasOilRatio;

    /**
     * Create a wellstream result.
     *
     * @param fluid recombined wellstream, composition set and initialised to level 0
     * @param molesPerSm3Oil moles of the whole wellstream per Sm3 of stock-tank oil
     * @param waterCut water volume fraction of the produced liquid
     * @param gasOilRatio total gas-oil ratio in Sm3/Sm3 including lift gas
     */
    Wellstream(SystemInterface fluid, double molesPerSm3Oil, double waterCut, double gasOilRatio) {
      this.fluid = fluid;
      this.molesPerSm3Oil = molesPerSm3Oil;
      this.waterCut = waterCut;
      this.gasOilRatio = gasOilRatio;
    }

    /**
     * Preserve an existing composition and derive its liquid-rate basis from a standard flash.
     *
     * @param wellstream source fluid, not modified
     * @return independent wellstream at the original temperature and pressure
     * @throws IllegalArgumentException when there is no stock-tank oil
     */
    public static Wellstream fromFluid(SystemInterface wellstream) {
      SystemInterface copy = wellstream.clone();
      copy.setMultiPhaseCheck(true);
      copy.init(0);
      double[] basis = surfaceBasis(copy);
      if (!(basis[2] > 0.0) || !Double.isFinite(basis[2])) {
        throw new IllegalArgumentException("wellstream has no oil at standard conditions");
      }
      return new Wellstream(copy, 1.0 / basis[2], basis[1], basis[0]);
    }

    /**
     * Get a copy of the recombined wellstream.
     *
     * @return a clone of the fluid, so changes to it do not affect this result
     */
    public SystemInterface getFluid() {
      return fluid.clone();
    }

    /**
     * Get the number of components of the wellstream.
     *
     * @return number of components
     */
    public int getNumberOfComponents() {
      return fluid.getNumberOfComponents();
    }

    /**
     * Get the moles of wellstream per Sm3 of stock-tank oil.
     *
     * @return moles per Sm3 oil
     */
    public double getMolesPerSm3Oil() {
      return molesPerSm3Oil;
    }

    /**
     * Get the water cut used.
     *
     * @return water volume fraction of the liquid
     */
    public double getWaterCut() {
      return waterCut;
    }

    /**
     * Get the total gas-oil ratio used.
     *
     * @return Sm3 gas per Sm3 oil including lift gas
     */
    public double getGasOilRatio() {
      return gasOilRatio;
    }

    /**
     * Molar flow of the wellstream for a produced liquid rate.
     *
     * @param liquidRateSm3PerDay oil plus water rate in Sm3/day
     * @return molar flow in mol/s
     */
    public double molarFlowRate(double liquidRateSm3PerDay) {
      return liquidRateSm3PerDay * (1.0 - waterCut) * molesPerSm3Oil / 86400.0;
    }
  }

  /**
   * Create a recombiner from a characterized reservoir fluid.
   *
   * @param reservoirFluid fluid with components, mixing rule and EOS set; it is cloned and not changed
   * @throws IllegalArgumentException if the fluid does not split into one gas and one oil phase at standard conditions
   */
  public WellstreamRecombiner(SystemInterface reservoirFluid) {
    this.template = reservoirFluid.clone();
    SystemInterface split = reservoirFluid.clone();
    split.setMultiPhaseCheck(false);
    split.setTemperature(STANDARD_TEMPERATURE_K, "K");
    split.setPressure(STANDARD_PRESSURE_BARA, "bara");
    new ThermodynamicOperations(split).TPflash();
    split.initProperties();
    PhaseInterface oil = null;
    PhaseInterface gas = null;
    for (int i = 0; i < split.getNumberOfPhases(); i++) {
      PhaseType type = split.getPhase(i).getType();
      if (type == PhaseType.GAS && gas == null) {
        gas = split.getPhase(i);
      } else if ((type == PhaseType.OIL || type == PhaseType.LIQUID) && oil == null) {
        oil = split.getPhase(i);
      }
    }
    if (oil == null || gas == null) {
      throw new IllegalArgumentException(
          "reservoir fluid does not split into a gas and an oil phase at standard conditions");
    }
    int n = split.getNumberOfComponents();
    oilFractions = new double[n];
    gasFractions = new double[n];
    int water = -1;
    for (int j = 0; j < n; j++) {
      oilFractions[j] = oil.getComponent(j).getx();
      gasFractions[j] = gas.getComponent(j).getx();
      if ("water".equals(split.getComponent(j).getComponentName())) {
        water = j;
      }
    }
    waterIndex = water;
    double oilMolarMass = oil.getMolarMass() * 1000.0;
    molesPerSm3Oil = oil.getDensity("kg/m3") * 1000.0 / oilMolarMass;
    libraryGor = gas.getBeta() / oil.getBeta() * molesPerSm3Oil / MOL_PER_SM3_GAS;
  }

  /**
   * Gas-oil ratio of the library fluid at standard conditions.
   *
   * @return Sm3 gas per Sm3 stock-tank oil
   */
  public double getLibraryGasOilRatio() {
    return libraryGor;
  }

  /**
   * Recombine stock-tank oil, separator gas and water without lift gas.
   *
   * @param gasOilRatio separator gas-oil ratio in Sm3/Sm3, zero or greater
   * @param waterCut water volume fraction of the produced liquid, from 0 up to but not including 1
   * @return the recombined wellstream
   * @throws IllegalArgumentException if an argument is out of range or water is requested but the fluid has no water
   */
  public Wellstream recombine(double gasOilRatio, double waterCut) {
    return recombine(gasOilRatio, 0.0, waterCut);
  }

  /**
   * Recombine stock-tank oil, separator gas, lift gas and water.
   *
   * @param gasOilRatio formation gas-oil ratio in Sm3/Sm3, zero or greater
   * @param liftGasRatio injected lift gas per Sm3 of oil in Sm3/Sm3, zero or greater; given the composition of the
   * separator gas
   * @param waterCut water volume fraction of the produced liquid, from 0 up to but not including 1
   * @return the recombined wellstream; its fluid has multiphase check on and is initialised to level 0
   * @throws IllegalArgumentException if an argument is out of range or water is requested but the fluid has no water
   */
  public Wellstream recombine(double gasOilRatio, double liftGasRatio, double waterCut) {
    if (gasOilRatio < 0.0 || liftGasRatio < 0.0) {
      throw new IllegalArgumentException("gas-oil ratio and lift gas ratio must not be negative");
    }
    if (!(waterCut >= 0.0 && waterCut < 1.0)) {
      throw new IllegalArgumentException("water cut must be in [0, 1), got " + waterCut);
    }
    if (waterCut > 0.0 && waterIndex < 0) {
      throw new IllegalArgumentException("the reservoir fluid has no component named water");
    }
    int n = oilFractions.length;
    double totalGor = gasOilRatio + liftGasRatio;
    double nOil = molesPerSm3Oil;
    double nGas = totalGor * MOL_PER_SM3_GAS;
    double nWater = waterCut / (1.0 - waterCut) * 1.0e6 / WATER_MOLAR_MASS;
    double[] moles = new double[n];
    double total = 0.0;
    for (int j = 0; j < n; j++) {
      moles[j] = nOil * oilFractions[j] + nGas * gasFractions[j];
      if (j == waterIndex) {
        moles[j] += nWater;
      }
      total += moles[j];
    }
    double[] z = new double[n];
    for (int j = 0; j < n; j++) {
      z[j] = moles[j] / total;
    }
    SystemInterface fluid = template.clone();
    fluid.setMolarComposition(z);
    fluid.setMultiPhaseCheck(true);
    fluid.init(0);
    return new Wellstream(fluid, total, waterCut, totalGor);
  }

  /**
   * Surface gas-oil ratio and water cut of a wellstream, from a flash at standard conditions.
   *
   * <p>
   * A small aqueous phase is not always detected by the standard-condition flash, so the water is taken from the
   * conserved composition and the gas is counted without its water vapour.
   * </p>
   *
   * @param wellstream fluid to check; it is cloned and not changed
   * @return array of the dry-gas gas-oil ratio in Sm3/Sm3 oil and the water volume fraction of the liquid
   */
  public static double[] surfaceGasOilRatioAndWaterCut(SystemInterface wellstream) {
    double[] basis = surfaceBasis(wellstream);
    return new double[] {basis[0], basis[1]};
  }

  /**
   * Flash one mole per second to standard conditions.
   *
   * @param wellstream source fluid
   * @return dry GOR, water cut and cubic metres of oil per mole of feed
   */
  private static double[] surfaceBasis(SystemInterface wellstream) {
    SystemInterface fl = wellstream.clone();
    fl.setTemperature(STANDARD_TEMPERATURE_K, "K");
    fl.setPressure(STANDARD_PRESSURE_BARA, "bara");
    fl.setTotalFlowRate(1.0, "mol/sec");
    new ThermodynamicOperations(fl).TPflash();
    fl.initPhysicalProperties("density");
    double gasMol = 0.0;
    double oilVolume = 0.0;
    for (int i = 0; i < fl.getNumberOfPhases(); i++) {
      PhaseInterface ph = fl.getPhase(i);
      if (ph.getType() == PhaseType.GAS) {
        double waterVapour = ph.hasComponent("water") ? ph.getComponent("water").getx() : 0.0;
        gasMol = ph.getBeta() * (1.0 - waterVapour);
      } else if (ph.getType() == PhaseType.OIL || ph.getType() == PhaseType.LIQUID) {
        oilVolume = ph.getBeta() * ph.getMolarMass() / ph.getDensity("kg/m3");
      }
    }
    double waterVolume = fl.hasComponent("water") ? fl.getComponent("water").getz() * WATER_MOLAR_MASS * 1.0e-3 / 1000.0
        : 0.0;
    double gor = oilVolume > 0.0 ? gasMol / MOL_PER_SM3_GAS / oilVolume : Double.NaN;
    return new double[] {gor, waterVolume / (waterVolume + oilVolume), oilVolume};
  }
}

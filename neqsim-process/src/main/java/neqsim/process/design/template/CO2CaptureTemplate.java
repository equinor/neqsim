package neqsim.process.design.template;

import java.util.Arrays;
import java.util.Locale;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.design.ProcessBasis;
import neqsim.process.design.ProcessTemplate;
import neqsim.process.equipment.absorber.SimpleTEGAbsorber;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Template for creating amine-based CO2 capture systems.
 *
 * <p>
 * This template creates a standard amine-based CO2 absorption unit consisting of an absorber column, solvent
 * regeneration system, and heat integration equipment. Supports various amine solvents including MEA, MDEA, and
 * proprietary blends.
 * </p>
 *
 * <h2>Features</h2>
 * <ul>
 * <li>Amine absorber with configurable stages and amine type</li>
 * <li>Rich amine flash drum for hydrocarbon recovery</li>
 * <li>Lean-rich heat exchanger for heat recovery</li>
 * <li>Regenerator column with reboiler</li>
 * <li>Lean amine cooler and pump</li>
 * <li>CO2 compression option</li>
 * </ul>
 *
 * <h2>Supported Amine Types</h2>
 * <ul>
 * <li>MEA (Monoethanolamine) - 15-30 wt%</li>
 * <li>DEA (Diethanolamine) - 25-35 wt%</li>
 * <li>MDEA (Methyldiethanolamine) - 35-50 wt%</li>
 * <li>MDEA+PZ (Activated MDEA) - Enhanced kinetics</li>
 * </ul>
 *
 * <h2>Usage Example</h2>
 *
 * <pre>{@code
 * ProcessBasis basis = new ProcessBasis();
 * basis.setFeedFluid(flueGasFluid);
 * basis.setParameter("amineType", "MDEA");
 * basis.setParameter("amineConcentration", 0.45); // 45 wt%
 * basis.setParameter("co2RemovalTarget", 0.90); // 90% removal
 *
 * CO2CaptureTemplate template = new CO2CaptureTemplate();
 * ProcessSystem capture = template.create(basis);
 * capture.run();
 * }</pre>
 *
 * <h2>Solvent composition</h2>
 * <p>
 * {@code amineConcentration} is the mass of amine divided by the mass of amine and water (the CO2-free solvent). For
 * MDEA+PZ it is the total of MDEA and piperazine, and piperazine is one eighth of that mass: 35 wt% MDEA and 5 wt%
 * piperazine at the default 40 wt%.
 * </p>
 *
 * <h2>Limitation</h2>
 * <p>
 * The absorber is a {@link SimpleTEGAbsorber}, which has no amine reactions. The process gives a flowsheet and a
 * solvent circulation estimate, but the treated gas stream does not show the CO2 removal in {@code co2RemovalTarget}.
 * </p>
 *
 * <h2>Design Standards</h2>
 * <ul>
 * <li>GPSA Engineering Data Book - Chapter 21</li>
 * <li>API RP 945 - Corrosion in amine units</li>
 * <li>NACE MR0175/ISO 15156 - Materials selection</li>
 * </ul>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public class CO2CaptureTemplate implements ProcessTemplate {

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(CO2CaptureTemplate.class);

  /** Default number of theoretical stages in absorber. */
  private static final int DEFAULT_ABSORBER_STAGES = 20;

  /** Default reboiler temperature in Celsius. */
  private static final double DEFAULT_REBOILER_TEMP_C = 120.0;

  /** Piperazine share of the total amine mass in MDEA+PZ (5 wt% of the solvent at 40 wt% total amine). */
  private static final double PIPERAZINE_SHARE_OF_AMINE_MASS = 0.125;

  /** Moles of CO2 per mole of amine and water, a trace that puts CO2 in the solvent component list. */
  private static final double TRACE_CO2_MOLE_RATIO = 0.001;

  /** CO2 mass fraction assumed for the circulation estimate when the feed gas has no CO2. */
  private static final double FALLBACK_CO2_MASS_FRACTION = 0.15;

  /** Default lean amine temperature in Celsius. */
  private static final double DEFAULT_LEAN_AMINE_TEMP_C = 40.0;

  /** Default CO2 loading in lean amine (mol CO2/mol amine). */
  private static final double DEFAULT_LEAN_LOADING = 0.20;

  /** Default approach temperature for heat exchangers in K. */
  private static final double DEFAULT_APPROACH_TEMP_K = 10.0;

  /**
   * Amine type enumeration.
   *
   * @author NeqSim
   * @version 1.0
   */
  public enum AmineType {
    /** Monoethanolamine. */
    MEA("MEA", 0.30, 118.0, 0.45),
    /** Diethanolamine. */
    DEA("DEA", 0.35, 115.0, 0.50),
    /** Methyldiethanolamine. */
    MDEA("MDEA", 0.45, 120.0, 0.55),
    /** Activated MDEA with piperazine. */
    MDEA_PZ("MDEA+PZ", 0.40, 118.0, 0.60);

    /** Display name of the amine system. */
    private final String name;

    /** Typical amine concentration as a fraction. */
    private final double typicalConcentration;

    /** Typical reboiler operating temperature in degrees Celsius. */
    private final double reboilerTemp;

    /** Maximum rich loading used by the template. */
    private final double maxRichLoading;

    /**
     * Creates an amine type with its typical screening properties.
     *
     * @param name display name
     * @param typicalConcentration typical amine concentration as a fraction
     * @param reboilerTemp typical reboiler temperature in degrees Celsius
     * @param maxRichLoading maximum rich loading
     */
    AmineType(String name, double typicalConcentration, double reboilerTemp, double maxRichLoading) {
      this.name = name;
      this.typicalConcentration = typicalConcentration;
      this.reboilerTemp = reboilerTemp;
      this.maxRichLoading = maxRichLoading;
    }

    /**
     * Gets the amine name.
     *
     * @return amine name
     */
    public String getAmineName() {
      return name;
    }

    /**
     * Gets typical amine concentration (mass fraction).
     *
     * @return typical concentration
     */
    public double getTypicalConcentration() {
      return typicalConcentration;
    }

    /**
     * Gets recommended reboiler temperature in Celsius.
     *
     * @return reboiler temperature
     */
    public double getReboilerTemp() {
      return reboilerTemp;
    }

    /**
     * Gets maximum rich loading (mol CO2/mol amine).
     *
     * @return maximum rich loading
     */
    public double getMaxRichLoading() {
      return maxRichLoading;
    }
  }

  /** Selected amine type. */
  private AmineType amineType = AmineType.MDEA;

  /**
   * Creates a new CO2CaptureTemplate with default MDEA amine.
   */
  public CO2CaptureTemplate() {
    // Default constructor
  }

  /**
   * Creates a new CO2CaptureTemplate with specified amine type.
   *
   * @param amineType the amine type to use
   */
  public CO2CaptureTemplate(AmineType amineType) {
    this.amineType = amineType;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalArgumentException if the feed fluid is missing, the amine type is unknown, or the amine
   * concentration or CO2 removal target is not a fraction
   */
  @Override
  public ProcessSystem create(ProcessBasis basis) {
    ProcessSystem process = new ProcessSystem();

    // Get parameters from basis
    SystemInterface feedFluid = basis.getFeedFluid();
    if (feedFluid == null) {
      throw new IllegalArgumentException("ProcessBasis must have a feed fluid defined");
    }

    double feedPressure = basis.getFeedPressure();
    if (Double.isNaN(feedPressure) || feedPressure <= 0) {
      feedPressure = 1.5; // Default 1.5 bara (near atmospheric for flue gas)
    }

    double feedTemperature = basis.getFeedTemperature();
    if (Double.isNaN(feedTemperature) || feedTemperature <= 0) {
      feedTemperature = 40.0 + 273.15; // Default 40°C
    }

    // Get amine parameters
    String amineTypeStr = basis.getParameterString("amineType", amineType.getAmineName());
    amineType = parseAmineType(amineTypeStr);

    double amineConcentration = basis.getParameter("amineConcentration", amineType.getTypicalConcentration());
    double reboilerTemp = basis.getParameter("reboilerTemperature", amineType.getReboilerTemp());
    double leanAmineTemp = basis.getParameter("leanAmineTemperature", DEFAULT_LEAN_AMINE_TEMP_C);
    double co2RemovalTarget = basis.getParameter("co2RemovalTarget", 0.90);
    requireFraction("amineConcentration", amineConcentration, false);
    requireFraction("co2RemovalTarget", co2RemovalTarget, true);
    int absorberStages = (int) basis.getParameter("absorberStages", DEFAULT_ABSORBER_STAGES);

    // Get flow rate
    double gasFlowRate = basis.getFeedFlowRate();
    if (gasFlowRate <= 0) {
      gasFlowRate = 100000.0; // Default 100000 kg/hr
    }

    // Create feed gas stream
    SystemInterface feedGas = feedFluid.clone();
    feedGas.setPressure(feedPressure, "bara");
    feedGas.setTemperature(feedTemperature, "K");
    Stream feedGasStream = new Stream("Feed Gas", feedGas);
    feedGasStream.setFlowRate(gasFlowRate, "kg/hr");
    process.add(feedGasStream);

    // Create lean amine stream
    SystemInterface leanAmine = createAmineFluid(amineType, amineConcentration, feedPressure);
    leanAmine.setTemperature(leanAmineTemp + 273.15, "K");
    double amineRate = estimateAmineCirculationRate(feedFluid, gasFlowRate, leanAmine, co2RemovalTarget);
    Stream leanAmineStream = new Stream("Lean Amine", leanAmine);
    leanAmineStream.setFlowRate(amineRate, "kg/hr");
    process.add(leanAmineStream);

    // Absorber column (using SimpleTEGAbsorber as base)
    SimpleTEGAbsorber absorber = new SimpleTEGAbsorber("CO2 Absorber");
    absorber.addGasInStream(feedGasStream);
    absorber.addSolventInStream(leanAmineStream);
    absorber.setNumberOfStages(absorberStages);
    process.add(absorber);

    // Rich amine flash drum
    ThrottlingValve richAmineValve = new ThrottlingValve("Rich Amine Valve", absorber.getSolventOutStream());
    richAmineValve.setOutletPressure(3.0); // Flash at 3 bara
    process.add(richAmineValve);

    Separator flashDrum = new Separator("Rich Amine Flash Drum", richAmineValve.getOutletStream());
    process.add(flashDrum);

    // Rich amine heater (simulates heat from lean-rich exchanger)
    // Using separate Heater instead of HeatExchanger for template simplicity
    Heater richAmineHeater = new Heater("Rich Amine Heater", flashDrum.getLiquidOutStream());
    richAmineHeater.setOutletTemperature(reboilerTemp - 15.0 + 273.15);
    process.add(richAmineHeater);

    // Regenerator reboiler (simplified as heater + separator)
    Heater reboiler = new Heater("Regenerator Reboiler", richAmineHeater.getOutletStream());
    reboiler.setOutletTemperature(reboilerTemp + 273.15);
    process.add(reboiler);

    Separator regenerator = new Separator("Regenerator", reboiler.getOutletStream());
    process.add(regenerator);

    // Lean amine pump
    Pump aminePump = new Pump("Lean Amine Pump", regenerator.getLiquidOutStream());
    aminePump.setOutletPressure(feedPressure + 1.0);
    process.add(aminePump);

    // Lean amine cooler
    Cooler amineCooler = new Cooler("Lean Amine Cooler", aminePump.getOutletStream());
    amineCooler.setOutletTemperature(leanAmineTemp + 273.15);
    process.add(amineCooler);

    // CO2 product stream from regenerator overhead
    // Could add condenser and compression here

    return process;
  }

  /**
   * Checks that a design parameter is a fraction, so that a percentage such as 45 is refused.
   *
   * @param name parameter name used in the error message
   * @param value parameter value
   * @param oneAllowed whether exactly 1 is valid
   * @throws IllegalArgumentException if the value is not finite, not positive, or too large
   */
  private static void requireFraction(String name, double value, boolean oneAllowed) {
    boolean belowUpperLimit = oneAllowed ? value <= 1.0 : value < 1.0;
    // Written as a positive test, so that NaN is refused too.
    if (!(value > 0.0 && belowUpperLimit)) {
      throw new IllegalArgumentException(
          name + " must be a fraction above 0 and " + (oneAllowed ? "at most 1" : "below 1") + ", but was " + value);
    }
  }

  /**
   * Creates an amine solvent fluid.
   *
   * @param type amine type
   * @param concentration total amine mass fraction of the CO2-free solvent
   * @param pressure system pressure in bara
   * @return amine fluid system
   */
  private SystemInterface createAmineFluid(AmineType type, double concentration, double pressure) {
    // Use SRK for templates - CPA requires careful initialization and compatible fluids
    // For production use with rigorous amine thermodynamics, use SystemSrkCPAstatoil
    SystemInterface amineFluid = new neqsim.thermo.system.SystemSrkEos(273.15 + 40.0, pressure);
    addAmineComponents(amineFluid, type, concentration);
    amineFluid.setMixingRule("classic");
    amineFluid.setMultiPhaseCheck(true);
    return amineFluid;
  }

  /**
   * Adds amine, water and a trace of CO2 to the fluid.
   *
   * <p>
   * The components are added as masses for 1 kg/sec of CO2-free solvent. NeqSim divides each mass by the molar mass of
   * the component, which gives the mole fractions that match the requested mass fraction.
   * </p>
   *
   * @param fluid fluid system
   * @param type amine type
   * @param concentration total amine mass fraction of the CO2-free solvent
   */
  private void addAmineComponents(SystemInterface fluid, AmineType type, double concentration) {
    if (type == AmineType.MDEA_PZ) {
      fluid.addComponent("MDEA", concentration * (1.0 - PIPERAZINE_SHARE_OF_AMINE_MASS), "kg/sec");
      fluid.addComponent("Piperazine", concentration * PIPERAZINE_SHARE_OF_AMINE_MASS, "kg/sec");
    } else {
      // The other amine names are also the NeqSim component names.
      fluid.addComponent(type.getAmineName(), concentration, "kg/sec");
    }
    fluid.addComponent("water", 1.0 - concentration, "kg/sec");
    fluid.addComponent("CO2", TRACE_CO2_MOLE_RATIO * fluid.getTotalNumberOfMoles());
  }

  /**
   * Parses amine type from string.
   *
   * @param amineStr amine type string, either the amine name ("MDEA+PZ") or the enum constant ("MDEA_PZ")
   * @return AmineType enum value
   * @throws IllegalArgumentException if the amine type is unknown
   */
  private AmineType parseAmineType(String amineStr) {
    if (amineStr == null) {
      return AmineType.MDEA;
    }
    String requested = amineStr.trim();
    for (AmineType type : AmineType.values()) {
      if (type.getAmineName().equalsIgnoreCase(requested) || type.name().equalsIgnoreCase(requested)) {
        return type;
      }
    }
    throw new IllegalArgumentException(
        "Unknown amineType '" + amineStr + "'. Use one of " + Arrays.toString(AmineType.values()));
  }

  /**
   * Estimates amine circulation rate for given CO2 removal.
   *
   * <p>
   * The CO2 to remove is converted to moles and divided by the loading difference between rich and lean amine (mol
   * CO2/mol amine), which gives the moles of amine. The amine content of the actual lean solvent (mol amine/kg) then
   * gives the solvent rate, so the estimate always matches the composition of the lean amine stream.
   * </p>
   *
   * @param feedFluid feed fluid system
   * @param gasFlowRate gas flow rate in kg/hr
   * @param leanAmine lean amine fluid
   * @param removalTarget CO2 removal fraction (0-1)
   * @return estimated amine circulation rate in kg/hr
   */
  private double estimateAmineCirculationRate(SystemInterface feedFluid, double gasFlowRate, SystemInterface leanAmine,
      double removalTarget) {
    double co2Removed = gasFlowRate * getCo2MassFraction(feedFluid) * removalTarget; // kg/hr
    double co2MolesRemoved = co2Removed / leanAmine.getComponent("CO2").getMolarMass(); // mol/hr

    double richLoading = amineType.getMaxRichLoading() * 0.9; // Target 90% of max
    double amineMoles = co2MolesRemoved / (richLoading - DEFAULT_LEAN_LOADING); // mol/hr

    return amineMoles / getAmineMolesPerKilogram(leanAmine);
  }

  /**
   * Calculates the CO2 mass fraction of the feed gas.
   *
   * <p>
   * Component moles are used instead of mole fractions, because the mole fractions are zero until a new fluid is
   * initialized.
   * </p>
   *
   * @param feedFluid feed fluid system
   * @return CO2 mass fraction, or a fallback with a logged warning when the feed has no CO2
   */
  private static double getCo2MassFraction(SystemInterface feedFluid) {
    double co2Mass = 0.0;
    double totalMass = 0.0;
    for (int i = 0; i < feedFluid.getNumberOfComponents(); i++) {
      double mass = getComponentMass(feedFluid.getComponent(i));
      totalMass += mass;
      if (isCo2(feedFluid.getComponent(i))) {
        co2Mass += mass;
      }
    }
    if (!(co2Mass > 0.0)) {
      logger.warn("The feed gas has no CO2. The amine circulation rate is estimated for {} mass fraction CO2.",
          FALLBACK_CO2_MASS_FRACTION);
      return FALLBACK_CO2_MASS_FRACTION;
    }
    return co2Mass / totalMass;
  }

  /**
   * Calculates the moles of amine in one kilogram of solvent.
   *
   * @param solvent solvent of amine, water and CO2
   * @return moles of amine per kg solvent
   */
  private static double getAmineMolesPerKilogram(SystemInterface solvent) {
    double amineMoles = 0.0;
    double totalMass = 0.0;
    for (int i = 0; i < solvent.getNumberOfComponents(); i++) {
      ComponentInterface component = solvent.getComponent(i);
      totalMass += getComponentMass(component);
      if (!isCo2(component) && !"water".equals(component.getName())) {
        amineMoles += component.getNumberOfmoles();
      }
    }
    return amineMoles / totalMass;
  }

  /**
   * Calculates the mass of a component in its fluid.
   *
   * @param component component in the fluid
   * @return component mass in kg
   */
  private static double getComponentMass(ComponentInterface component) {
    return component.getNumberOfmoles() * component.getMolarMass();
  }

  /**
   * Checks whether a component is CO2.
   *
   * @param component component to check
   * @return true if the component is CO2
   */
  private static boolean isCo2(ComponentInterface component) {
    String name = component.getName().toLowerCase(Locale.ROOT);
    return "co2".equals(name) || name.contains("carbon dioxide");
  }

  /** {@inheritDoc} */
  @Override
  public boolean isApplicable(SystemInterface fluid) {
    if (fluid == null) {
      return false;
    }

    // Check if fluid contains CO2
    boolean hasCO2 = false;
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      if (isCo2(fluid.getComponent(i))) {
        hasCO2 = true;
        break;
      }
    }

    return hasCO2;
  }

  /** {@inheritDoc} */
  @Override
  public String[] getRequiredEquipmentTypes() {
    return new String[] {"SimpleTEGAbsorber", "Separator", "Heater", "Pump", "Cooler", "ThrottlingValve"};
  }

  /** {@inheritDoc} */
  @Override
  public String[] getExpectedOutputs() {
    return new String[] {"Treated Gas - CO2-depleted gas stream",
        "CO2 Product - High purity CO2 from regenerator overhead", "Flash Gas - Hydrocarbon-rich gas from flash drum",
        "Heat Duty - Reboiler heat requirement"};
  }

  /** {@inheritDoc} */
  @Override
  public String getName() {
    return "Amine-Based CO2 Capture";
  }

  /** {@inheritDoc} */
  @Override
  public String getDescription() {
    return "Amine-based CO2 capture system with absorber, flash drum, "
        + "lean-rich heat exchanger, and regeneration column. "
        + "Supports MEA, DEA, MDEA, and activated MDEA solvents. "
        + "Suitable for flue gas treatment and natural gas sweetening.";
  }

  /**
   * Calculates specific reboiler duty for amine regeneration.
   *
   * @param amineType type of amine
   * @param richLoading rich amine loading (mol CO2/mol amine)
   * @param leanLoading lean amine loading (mol CO2/mol amine)
   * @return specific reboiler duty in GJ/ton CO2
   */
  public static double calculateSpecificReboilerDuty(AmineType amineType, double richLoading, double leanLoading) {
    // Typical specific duties (GJ/ton CO2):
    // MEA: 3.5-4.0, DEA: 3.0-3.5, MDEA: 2.5-3.0, MDEA+PZ: 2.3-2.8
    double baseduty;
    switch (amineType) {
    case MEA:
      baseduty = 3.8;
      break;
    case DEA:
      baseduty = 3.2;
      break;
    case MDEA:
      baseduty = 2.8;
      break;
    case MDEA_PZ:
      baseduty = 2.5;
      break;
    default:
      baseduty = 3.0;
    }

    // Adjust for loading difference
    double deltaLoading = richLoading - leanLoading;
    double normalDelta = amineType.getMaxRichLoading() - DEFAULT_LEAN_LOADING;
    double loadingFactor = normalDelta / Math.max(deltaLoading, 0.1);

    return baseduty * loadingFactor;
  }

  /**
   * Estimates amine loss rate.
   *
   * @param amineType type of amine
   * @param gasFlowRate gas flow rate in MMscfd
   * @return amine loss rate in kg/MMscf
   */
  public static double estimateAmineLoss(AmineType amineType, double gasFlowRate) {
    // Typical amine losses (kg/MMscf):
    // Mechanical losses: 0.5-2.0
    // Vapor losses: 0.1-0.5 (higher for MEA)
    // Degradation: 0.2-0.5
    double mechanicalLoss = 1.0;
    double vaporLoss;
    double degradationLoss;

    switch (amineType) {
    case MEA:
      vaporLoss = 0.4;
      degradationLoss = 0.4;
      break;
    case DEA:
      vaporLoss = 0.2;
      degradationLoss = 0.3;
      break;
    case MDEA:
    case MDEA_PZ:
      vaporLoss = 0.1;
      degradationLoss = 0.2;
      break;
    default:
      vaporLoss = 0.2;
      degradationLoss = 0.3;
    }

    return mechanicalLoss + vaporLoss + degradationLoss;
  }
}

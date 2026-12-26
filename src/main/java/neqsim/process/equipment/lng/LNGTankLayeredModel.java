package neqsim.process.equipment.lng;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.standards.gasquality.Standard_ISO6578;
import neqsim.standards.gasquality.Standard_ISO6976;
import neqsim.standards.gasquality.Standard_ISO6976_2016;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Multi-layer LNG tank model with stratification support.
 *
 * <p>
 * This model extends the single-layer approach of {@code LNGship.solveTransient()} to support multiple horizontal
 * liquid layers. Each layer has its own composition, temperature, and density. The model tracks how preferential
 * boil-off of lighter components (N2, methane) enriches the residual liquid in heavier components over time.
 * </p>
 *
 * <p>
 * Physics modeled:
 * </p>
 * <ul>
 * <li><b>Heat ingress:</b> Q = U * A * (T_ambient - T_LNG) distributed to layers by wall contact area fraction</li>
 * <li><b>Boil-off:</b> Bubble-point flash at tank pressure determines vapor composition; moles removed proportional to
 * gas-phase mole fractions (following LNGship pattern)</li>
 * <li><b>Quality tracking:</b> ISO 6578 density, ISO 6976 WI/GCV at each time step</li>
 * <li><b>Stratification:</b> Multiple layers with independent compositions and temperatures; layers can be merged when
 * density difference drops below threshold</li>
 * </ul>
 *
 * @author NeqSim
 * @version 1.0
 */
public class LNGTankLayeredModel implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1006L;

  /** Logger object. */
  private static final Logger logger = LogManager.getLogger(LNGTankLayeredModel.class);

  /** List of liquid layers from bottom (index 0) to top. */
  private List<LNGTankLayer> layers;

  /** Tank total volume (m3). */
  private double totalTankVolume = 140000.0;

  /** Tank pressure (bara). */
  private double tankPressure = 1.013;

  /** Overall heat transfer coefficient (W/m2/K). */
  private double overallHeatTransferCoeff = 0.04;

  /** Tank outer surface area (m2). */
  private double tankSurfaceArea = 12000.0;

  /** Ambient temperature (K). */
  private double ambientTemperature = 273.15 + 25.0;

  /** Minimum density difference to maintain separate layers (kg/m3). */
  private double layerMergeDensityThreshold = 0.5;

  /** Reference thermo system (used as template for flash calculations). */
  private transient SystemInterface referenceSystem;

  /** ISO 6976 standard for quality calculations. */
  private transient Standard_ISO6976 standardISO6976;

  /** Current vapor composition from last flash. */
  private Map<String, Double> currentVaporComposition;

  /** Current bulk liquid temperature (K). */
  private double bulkTemperature;

  /** Current bulk liquid density (kg/m3). */
  private double bulkDensity;

  /** Current total liquid moles. */
  private double totalLiquidMoles;

  /** Sloshing mixing enhancement factor (1.0 = no sloshing, &gt;1.0 = enhanced mixing). */
  private double sloshingMixingFactor = 1.0;

  /** Whether to use GERG-2008 EOS for density and quality calculations. */
  private boolean useGERG2008 = false;

  /** Tank geometry model (optional, overrides surface area if set). */
  private TankGeometry tankGeometry;

  /** Multi-zone heat transfer model (optional, overrides simple U*A if set). */
  private TankHeatTransferModel heatTransferModel;

  /** Methane number calculator (optional, overrides simplified correlation if set). */
  private MethaneNumberCalculator methaneNumberCalculator;

  /** Sloshing model (optional, overrides constant sloshing factor if set). */
  private LNGSloshingModel sloshingModel;

  /** Highest temperature for the density from ISO 6578 (K). */
  private static final double ISO_6578_MAX_TEMPERATURE = 130.0;

  /** Largest part of a layer that boils off before the gas composition is calculated again. */
  private static final double MAX_BOIL_OFF_PART = 0.005;

  /** Gas released when layers mixed in the last step (kg). */
  private double rolloverReleaseMass;

  /** Whether a warm lower layer mixed with the layer above it in the last step. */
  private boolean rolloverOccurred;

  /** Whether the warning about the density range is logged. */
  private boolean densityWarningLogged;

  /** Effective diffusion coefficient for inter-layer mass transfer (m2/s). */
  private double effectiveDiffusionCoeff = 1.0e-9;

  /**
   * Constructor for LNGTankLayeredModel.
   *
   * @param referenceSystem template thermodynamic system (defines EOS and components)
   */
  public LNGTankLayeredModel(SystemInterface referenceSystem) {
    this.referenceSystem = referenceSystem;
    this.layers = new ArrayList<LNGTankLayer>();
    this.currentVaporComposition = new LinkedHashMap<String, Double>();
  }

  /**
   * Initialise the tank with a single well-mixed liquid layer.
   *
   * <p>
   * Performs a bubble-point temperature flash at tank pressure to determine equilibrium conditions, then creates a
   * single layer with the full liquid inventory. This follows the same initialisation pattern as
   * {@code LNGship.createSystem()}.
   * </p>
   *
   * @param totalLiquidVolume initial liquid volume in tank (m3)
   */
  public void initialise(double totalLiquidVolume) {
    SystemInterface initSystem = referenceSystem.clone();
    initSystem.setPressure(tankPressure);

    ThermodynamicOperations ops = new ThermodynamicOperations(initSystem);
    try {
      ops.bubblePointTemperatureFlash();
    } catch (Exception ex) {
      logger.error("Failed bubble-point flash during initialisation", ex);
      return;
    }
    initSystem.init(0);

    Map<String, Double> liqComp = new LinkedHashMap<String, Double>();
    for (int i = 0; i < initSystem.getPhase(1).getNumberOfComponents(); i++) {
      String name = initSystem.getPhase(1).getComponent(i).getComponentName();
      liqComp.put(name, initSystem.getPhase(1).getComponent(i).getx());
    }
    layers.clear();
    LNGTankLayer layer = createLayer(liqComp, initSystem.getTemperature(), totalLiquidVolume);
    layer.setThermoSystem(cargoSystem(layer));
    layers.add(layer);

    this.bulkTemperature = layer.getTemperature();
    this.bulkDensity = layer.getDensity();
    this.totalLiquidMoles = layer.getTotalMoles();
    // Initialise ISO 6976 standard
    standardISO6976 = new Standard_ISO6976_2016(initSystem, 0, 25, "volume");

    logger.info(String.format("Tank initialised: V=%.0f m3, T=%.2f K, rho=%.1f kg/m3, n=%.2e mol", totalLiquidVolume,
        bulkTemperature, bulkDensity, totalLiquidMoles));
  }

  /**
   * Add a new liquid layer on top of existing layers (e.g., heel mixing, new cargo parcel).
   *
   * @param layer the new layer to add on top
   */
  public void addLayerOnTop(LNGTankLayer layer) {
    layer.setLayerIndex(layers.size());
    layers.add(layer);
  }

  /**
   * Advance the tank model by one time step.
   *
   * <p>
   * This method:
   * </p>
   * <ol>
   * <li>Calculates heat ingress from ambient</li>
   * <li>Distributes heat to the layers by volume. The layers below the top only get warmer</li>
   * <li>Boils off gas from the top layer: heat = liquid enthalpy after + gas enthalpy - liquid enthalpy before</li>
   * <li>Updates density and volume of all layers</li>
   * <li>Mixes layers when the lower one is no longer heavier, and releases the heat it had stored as gas</li>
   * <li>Updates the quality KPIs</li>
   * </ol>
   *
   * @param timeStepHours time step size (hours)
   * @param currentAmbientTemp current ambient temperature (K)
   * @return ageing result snapshot for this time step
   */
  public LNGAgeingResult step(double timeStepHours, double currentAmbientTemp) {
    this.ambientTemperature = currentAmbientTemp;

    if (layers.isEmpty()) {
      logger.warn("No layers in tank, cannot step");
      return new LNGAgeingResult();
    }

    // 1. Calculate heat ingress
    double heatIngress;
    if (heatTransferModel != null) {
      heatTransferModel.updateBoundaryConditions(currentAmbientTemp, 0, currentAmbientTemp - 5.0);
      heatIngress = heatTransferModel.calculateTotalHeatIngress(bulkTemperature);
    } else {
      heatIngress = overallHeatTransferCoeff * tankSurfaceArea * (ambientTemperature - bulkTemperature);
    }
    if (heatIngress < 0) {
      heatIngress = 0.0;
    }
    double heatIngressJoules = heatIngress * timeStepHours * 3600.0; // W * s = J

    // 2. Each layer gets heat through its part of the wall. Only the top layer can boil, since the layers below have
    // the
    // pressure of the liquid above them.
    double totalVolume = 0.0;
    for (LNGTankLayer layer : layers) {
      totalVolume += layer.getVolume();
    }
    for (int i = 0; i < layers.size() - 1; i++) {
      LNGTankLayer layer = layers.get(i);
      double share = totalVolume > 0.0 ? layer.getVolume() / totalVolume : 1.0 / layers.size();
      layer.addHeat(heatIngressJoules * share, estimateCp(bubblePoint(layer)));
    }
    LNGTankLayer topLayer = layers.get(layers.size() - 1);
    double topShare = totalVolume > 0.0 ? topLayer.getVolume() / totalVolume : 1.0 / layers.size();

    // 3. Boil-off from the enthalpy balance of the top layer
    double effectiveSloshing = sloshingMixingFactor;
    if (sloshingModel != null) {
      effectiveSloshing = sloshingModel.calculateBOGEnhancement(1.0, getCurrentFillFraction());
    }
    double bogMassKg = evaporate(topLayer, heatIngressJoules * topShare, effectiveSloshing);

    // 4. Density of all layers, and mixing of layers that are no longer stable
    if (layers.size() > 1) {
      applyInterLayerDiffusion(timeStepHours);
    }
    for (LNGTankLayer layer : layers) {
      updateDensityAndVolume(layer);
    }
    rolloverReleaseMass = 0.0;
    rolloverOccurred = false;
    if (mergeSimilarLayers()) {
      // The lower layer was warmer than the boiling point at the surface. That heat now gives gas.
      rolloverReleaseMass = evaporate(layers.get(layers.size() - 1), 0.0, 1.0);
      bogMassKg += rolloverReleaseMass;
      for (LNGTankLayer layer : layers) {
        updateDensityAndVolume(layer);
      }
    }
    layers.get(layers.size() - 1).setThermoSystem(cargoSystem(layers.get(layers.size() - 1)));
    updateBulkProperties();
    LNGAgeingResult result = buildResult(heatIngress, bogMassKg / timeStepHours, 0.0);
    result.setRolloverReleaseMass(rolloverReleaseMass);
    return result;
  }

  /**
   * Gives the state of the tank without a time step.
   *
   * @return result with volumes, density, composition and quality, without boil-off
   */
  public LNGAgeingResult snapshot() {
    for (LNGTankLayer layer : layers) {
      if (layer.getThermoSystem() == null) {
        layer.setThermoSystem(cargoSystem(layer));
      }
    }
    updateBulkProperties();
    return buildResult(0.0, 0.0, 0.0);
  }

  /**
   * Boils off gas from the surface layer. The heat is the change of the liquid enthalpy plus the enthalpy of the gas. A
   * layer that is warmer than its boiling point first gives off that heat.
   *
   * @param layer surface layer
   * @param heatJ heat into the layer in J
   * @param enhancement factor on the boil-off from motion in the tank, 1 without
   * @return mass of gas in kg
   */
  private double evaporate(LNGTankLayer layer, double heatJ, double enhancement) {
    SystemInterface state = bubblePoint(layer);
    readVaporComposition(state);
    double boiling = state.getTemperature();
    double cp = estimateCp(state);
    double left = heatJ + layer.getTotalMoles() * cp * (layer.getTemperature() - boiling);
    if (left <= 0.0) {
      layer.setTemperature(boiling + left / (layer.getTotalMoles() * cp));
      return 0.0;
    }
    layer.setTemperature(boiling);
    double mass = 0.0;
    while (left > 0.0) {
      double moles = layer.getTotalMoles();
      double liquid = molarEnthalpy(state, "oil");
      double gas = molarEnthalpy(state, "gas");
      if (!(gas > liquid)) {
        throw new IllegalStateException("No heat of vaporisation for the LNG at " + state.getTemperature() + " K");
      }
      // The composition of the gas follows the liquid, so a large amount is taken in parts.
      double part = Math.min(left, MAX_BOIL_OFF_PART * moles * (gas - liquid));
      double boiled = part / (gas - liquid);
      SystemInterface next = null;
      LNGTankLayer trial = null;
      for (int i = 0; i < 2; i++) {
        trial = new LNGTankLayer(layer.getLayerIndex(), moles, layer.getTemperature(), layer.getPressure());
        trial.setComposition(new LinkedHashMap<String, Double>(layer.getComposition()));
        checkInventory(trial, boiled);
        trial.removeVapor(boiled, currentVaporComposition);
        next = bubblePoint(trial);
        // Nitrogen leaves first, so the boiling point of the rest rises, and that takes heat too.
        double used = (moles - boiled) * molarEnthalpy(next, "oil") + boiled * gas - moles * liquid;
        if (i == 0 && used > 0.0) {
          boiled *= part / used;
        }
      }
      double gasMolarMass = state.getPhase("gas").getMolarMass();
      double removed = boiled * enhancement;
      checkInventory(layer, removed);
      layer.removeVapor(removed, currentVaporComposition);
      mass += removed * gasMolarMass;
      left -= part;
      state = enhancement == 1.0 ? next : bubblePoint(layer);
      layer.setTemperature(state.getTemperature());
      if (left > 1.0e-9 * part) {
        readVaporComposition(state);
      } else {
        left = 0.0;
      }
    }
    return mass;
  }

  private void checkInventory(LNGTankLayer layer, double moles) {
    for (Map.Entry<String, Double> entry : currentVaporComposition.entrySet()) {
      double available = layer.getTotalMoles() * layer.getComposition().getOrDefault(entry.getKey(), 0.0);
      if (moles >= layer.getTotalMoles() || moles * entry.getValue() > available) {
        throw new IllegalArgumentException("Boil-off exceeds layer inventory. Reduce the time step.");
      }
    }
  }

  private void readVaporComposition(SystemInterface state) {
    currentVaporComposition.clear();
    for (int i = 0; i < state.getPhase("gas").getNumberOfComponents(); i++) {
      currentVaporComposition.put(state.getPhase("gas").getComponent(i).getComponentName(),
          state.getPhase("gas").getComponent(i).getx());
    }
  }

  private static double molarEnthalpy(SystemInterface state, String phase) {
    return state.getPhase(phase).getEnthalpy() / state.getPhase(phase).getNumberOfMolesInPhase();
  }

  /**
   * Finds the boiling point of a layer at the tank pressure.
   *
   * @param layer layer
   * @return fluid with gas and liquid in equilibrium, with enthalpies
   */
  private SystemInterface bubblePoint(LNGTankLayer layer) {
    SystemInterface state = buildFlashSystem(layer);
    try {
      new ThermodynamicOperations(state).bubblePointTemperatureFlash();
    } catch (Exception ex) {
      throw new IllegalStateException("Bubble-point flash failed for LNG layer " + layer.getLayerIndex(), ex);
    }
    state.init(2);
    return state;
  }

  /**
   * Makes a fluid of a layer at its own temperature, for density and quality.
   *
   * @param layer layer
   * @return fluid with the composition of the layer
   */
  private SystemInterface cargoSystem(LNGTankLayer layer) {
    SystemInterface cargo = buildFlashSystem(layer);
    cargo.init(0);
    return cargo;
  }

  /**
   * Calculates density, molar mass and volume of a layer from its composition and temperature.
   *
   * @param layer layer to update. The amount in moles is kept
   */
  private void updateDensityAndVolume(LNGTankLayer layer) {
    SystemInterface cargo = cargoSystem(layer);
    layer.setMolarMass(cargo.getMolarMass());
    double density = useGERG2008 ? calculateGERG2008Density(layer) : -1.0;
    if (!(density > 0.0)) {
      Standard_ISO6578 standard = new Standard_ISO6578(cargo);
      standard.calculate();
      density = standard.getValue("density");
      if (layer.getTemperature() > ISO_6578_MAX_TEMPERATURE || !(density > 0.0)) {
        double reference = calculateGERG2008Density(layer);
        if (!(reference > 0.0)) {
          throw new IllegalStateException(
              String.format("No density for LNG at %.1f K: ISO 6578 holds up to %.0f K, and GERG-2008 gave no liquid",
                  layer.getTemperature(), ISO_6578_MAX_TEMPERATURE));
        }
        if (!densityWarningLogged) {
          densityWarningLogged = true;
          logger.warn("The LNG is at {} K. ISO 6578 holds up to {} K, so the density is from GERG-2008",
              layer.getTemperature(), ISO_6578_MAX_TEMPERATURE);
        }
        density = reference;
      }
    }
    layer.setDensity(density);
    layer.setVolume(layer.getMass() / density);
  }

  /**
   * Makes a layer from composition, temperature and volume.
   *
   * @param composition mole fractions
   * @param temperature temperature in K
   * @param volume volume in m3
   * @return layer with density, molar mass and amount
   */
  public LNGTankLayer createLayer(Map<String, Double> composition, double temperature, double volume) {
    LNGTankLayer layer = new LNGTankLayer(layers.size(), 1.0, temperature, tankPressure);
    layer.setComposition(new LinkedHashMap<String, Double>(composition));
    updateDensityAndVolume(layer);
    layer.setTotalMoles(volume * layer.getDensity() / layer.getMolarMass());
    layer.setVolume(volume);
    return layer;
  }

  /**
   * Pumps LNG out from the bottom of the tank.
   *
   * @param volume volume in m3
   * @return volume that was removed, less than asked when the tank runs empty
   */
  public double removeLiquid(double volume) {
    double left = volume;
    while (left > 0.0 && !layers.isEmpty()) {
      LNGTankLayer bottom = layers.get(0);
      if (bottom.getVolume() > left) {
        double kept = 1.0 - left / bottom.getVolume();
        bottom.setTotalMoles(bottom.getTotalMoles() * kept);
        bottom.setVolume(bottom.getVolume() * kept);
        left = 0.0;
      } else {
        left -= bottom.getVolume();
        layers.remove(0);
      }
    }
    for (int i = 0; i < layers.size(); i++) {
      layers.get(i).setLayerIndex(i);
    }
    updateBulkProperties();
    return volume - left;
  }

  /**
   * Loads LNG through the bottom filling line. It mixes with the bottom layer.
   *
   * @param composition mole fractions of the cargo
   * @param temperature temperature of the cargo in K
   * @param volume volume in m3
   */
  public void addLiquid(Map<String, Double> composition, double temperature, double volume) {
    LNGTankLayer cargo = createLayer(composition, temperature, volume);
    if (layers.isEmpty()) {
      cargo.setLayerIndex(0);
      layers.add(cargo);
    } else {
      LNGTankLayer mixed = mergeTwoLayers(layers.get(0), cargo);
      updateDensityAndVolume(mixed);
      layers.set(0, mixed);
    }
    updateBulkProperties();
  }

  /** Mixes all layers to one. */
  public void mixAllLayers() {
    while (layers.size() > 1) {
      LNGTankLayer mixed = mergeTwoLayers(layers.get(0), layers.get(1));
      updateDensityAndVolume(mixed);
      layers.remove(1);
      layers.set(0, mixed);
    }
    updateBulkProperties();
  }

  /**
   * Gets the gas that was released when layers mixed in the last step.
   *
   * @return mass in kg, zero without mixing
   */
  public double getRolloverReleaseMass() {
    return rolloverReleaseMass;
  }

  /**
   * Tells whether a warm lower layer mixed with the layer above it in the last step.
   *
   * @return true for a rollover
   */
  public boolean isRolloverOccurred() {
    return rolloverOccurred;
  }

  /**
   * Build a thermo system for flash calculation from a layer's composition.
   *
   * @param layer the tank layer
   * @return configured thermo system ready for flash
   */
  private SystemInterface buildFlashSystem(LNGTankLayer layer) {
    SystemInterface system = referenceSystem.clone();
    system.setPressure(tankPressure);
    system.setTemperature(layer.getTemperature());

    // Scale the cloned reference system to the layer inventory and composition.
    // The reference system can contain an arbitrary number of moles (for example,
    // a Stream flow basis), so component deltas must not be calculated from mole
    // fractions alone.
    system.init(0);
    Map<String, Double> comp = layer.getComposition();
    double[] molarComposition = new double[system.getPhase(0).getNumberOfComponents()];

    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      String name = system.getPhase(0).getComponent(i).getComponentName();
      molarComposition[i] = comp.containsKey(name) ? comp.get(name) : 0.0;
    }
    system.setTotalNumberOfMoles(layer.getTotalMoles());
    system.setMolarComposition(molarComposition);
    return system;
  }

  /**
   * Estimate molar heat capacity of the liquid phase (J/(mol*K)).
   *
   * @param flashSystem flashed thermo system
   * @return molar Cp (J/(mol*K)), or default 55.0 if estimation fails
   */
  private double estimateCp(SystemInterface flashSystem) {
    try {
      if (flashSystem.hasPhaseType("oil")) {
        // Cp in J/(mol*K)
        double cpMass = flashSystem.getPhase("oil").getCp("J/kgK");
        double molarMass = flashSystem.getPhase("oil").getMolarMass("kg/mol");
        return cpMass * molarMass;
      }
    } catch (Exception ex) {
      logger.debug("Cp estimation failed, using default", ex);
    }
    return 55.0; // approximate molar Cp for LNG in J/(mol*K)
  }

  /**
   * Update bulk properties from all layers.
   */
  private void updateBulkProperties() {
    double totalMoles = 0;
    double totalMass = 0;
    double totalVolume = 0;
    double weightedTemp = 0;

    for (LNGTankLayer layer : layers) {
      totalMoles += layer.getTotalMoles();
      double mass = layer.getMass();
      totalMass += mass;
      totalVolume += layer.getVolume();
      weightedTemp += layer.getTemperature() * mass;
    }

    this.totalLiquidMoles = totalMoles;
    if (totalMass > 0) {
      this.bulkTemperature = weightedTemp / totalMass;
    }
    if (totalVolume > 0) {
      this.bulkDensity = totalMass / totalVolume;
    }
  }

  /**
   * Merges layers when the lower one is not heavier than the upper one by at least the threshold.
   *
   * @return true when layers were merged
   */
  private boolean mergeSimilarLayers() {
    if (layers.size() < 2) {
      return false;
    }

    // Apply sloshing mixing: if wave height causes significant sloshing, reduce threshold
    double effectiveThreshold = layerMergeDensityThreshold / sloshingMixingFactor;

    List<LNGTankLayer> merged = new ArrayList<LNGTankLayer>();
    LNGTankLayer current = layers.get(0);

    for (int i = 1; i < layers.size(); i++) {
      LNGTankLayer next = layers.get(i);
      if (current.getDensity() - next.getDensity() < effectiveThreshold) {
        rolloverOccurred |= current.getTemperature() > next.getTemperature() + 0.1;
        current = mergeTwoLayers(current, next);
      } else {
        merged.add(current);
        current = next;
      }
    }
    merged.add(current);

    // Re-index layers
    for (int i = 0; i < merged.size(); i++) {
      merged.get(i).setLayerIndex(i);
    }
    boolean changed = merged.size() < layers.size();
    this.layers = merged;
    return changed;
  }

  /**
   * Merge two layers into one (mass-weighted mixing).
   *
   * @param lower lower layer
   * @param upper upper layer
   * @return merged layer
   */
  private LNGTankLayer mergeTwoLayers(LNGTankLayer lower, LNGTankLayer upper) {
    double totalMoles = lower.getTotalMoles() + upper.getTotalMoles();
    double massLow = lower.getMass();
    double massUp = upper.getMass();
    double totalMass = massLow + massUp;

    // Mass-weighted temperature
    double mergedTemp = (totalMass > 0)
        ? (lower.getTemperature() * massLow + upper.getTemperature() * massUp) / totalMass
        : lower.getTemperature();

    // Mole-averaged composition
    Map<String, Double> mergedComp = new LinkedHashMap<String, Double>();
    for (Map.Entry<String, Double> entry : lower.getComposition().entrySet()) {
      String comp = entry.getKey();
      double xLow = entry.getValue() * lower.getTotalMoles();
      double xUp = upper.getComposition().containsKey(comp) ? upper.getComposition().get(comp) * upper.getTotalMoles()
          : 0.0;
      mergedComp.put(comp, (xLow + xUp) / totalMoles);
    }
    // Add any components only in upper
    for (Map.Entry<String, Double> entry : upper.getComposition().entrySet()) {
      if (!mergedComp.containsKey(entry.getKey())) {
        mergedComp.put(entry.getKey(), entry.getValue() * upper.getTotalMoles() / totalMoles);
      }
    }

    LNGTankLayer merged = new LNGTankLayer(lower.getLayerIndex(), totalMoles, mergedTemp, lower.getPressure());
    merged.setComposition(mergedComp);
    merged.setVolume(lower.getVolume() + upper.getVolume());
    merged.setMolarMass((totalMass > 0) ? totalMass / totalMoles : lower.getMolarMass());
    merged.setDensity((merged.getVolume() > 0) ? totalMass / merged.getVolume() : lower.getDensity());
    return merged;
  }

  /**
   * Build an ageing result snapshot from current state.
   *
   * @param heatIngressW heat ingress (W)
   * @param bogMassRateKgHr BOG mass flow rate (kg/hr)
   * @param bogMolesStep BOG moles removed this step
   * @return result snapshot
   */
  private LNGAgeingResult buildResult(double heatIngressW, double bogMassRateKgHr, double bogMolesStep) {
    LNGAgeingResult result = new LNGAgeingResult();

    result.setTemperature(bulkTemperature);
    result.setPressure(tankPressure);
    result.setDensity(bulkDensity);
    result.setHeatIngressKW(heatIngressW / 1000.0);
    result.setBogMassFlowRate(bogMassRateKgHr);
    result.setAmbientTemperature(ambientTemperature);
    result.setNumberOfLayers(layers.size());

    // Calculate total liquid volume and mass
    double totalVol = 0;
    double totalMass = 0;
    for (LNGTankLayer layer : layers) {
      totalVol += layer.getVolume();
      totalMass += layer.getMass();
    }
    result.setLiquidVolume(totalVol);
    result.setLiquidMass(totalMass);
    result.setLiquidMoles(totalLiquidMoles);

    // BOR %/day
    if (totalMass > 0) {
      result.setBoilOffRatePctPerDay(bogMassRateKgHr * 24.0 / totalMass * 100.0);
    }

    // Max density difference between layers
    if (layers.size() > 1) {
      double maxDiff = 0;
      for (int i = 0; i < layers.size() - 1; i++) {
        double diff = layers.get(i).getDensityDifference(layers.get(i + 1));
        if (diff > maxDiff) {
          maxDiff = diff;
        }
      }
      result.setMaxLayerDensityDifference(maxDiff);
    }

    // Get bulk liquid and vapor composition
    result.setLiquidComposition(getBulkLiquidComposition());
    result.setVaporComposition(new LinkedHashMap<String, Double>(currentVaporComposition));

    // Calculate quality KPIs using ISO 6976 if available
    calculateQualityKPIs(result);

    return result;
  }

  /**
   * Calculate ISO 6976 quality KPIs (WI, GCV) from current state.
   *
   * <p>
   * If GERG-2008 mode is enabled, uses GERG-2008 EOS for density calculation. Always uses ISO 6976 for calorific
   * values.
   * </p>
   *
   * @param result ageing result to populate with quality data
   */
  private void calculateQualityKPIs(LNGAgeingResult result) {
    if (standardISO6976 == null || layers.isEmpty()) {
      return;
    }

    try {
      LNGTankLayer topLayer = layers.get(layers.size() - 1);
      SystemInterface qualitySystem = topLayer.getThermoSystem();

      // ISO 6976 quality
      standardISO6976.setThermoSystem(qualitySystem);
      standardISO6976.calculate();
      result.setWobbeIndex(standardISO6976.getValue("SuperiorWobbeIndex") / 1000.0);
      result.setGcvVolumetric(standardISO6976.getValue("SuperiorCalorificValue") / 1000.0);

      standardISO6976.setReferenceType("mass");
      result.setGcvMass(standardISO6976.getValue("SuperiorCalorificValue") / 1000.0);
      standardISO6976.setReferenceType("volume");

      MethaneNumberCalculator calculator = methaneNumberCalculator == null ? new MethaneNumberCalculator()
          : methaneNumberCalculator;
      result.setMethaneNumber(calculator.calculate(topLayer.getComposition()));
    } catch (Exception ex) {
      logger.warn("Failed to calculate quality KPIs", ex);
    }
  }

  /**
   * Calculate LNG density using GERG-2008 EOS.
   *
   * <p>
   * Creates a GERG-2008 thermo system from the layer composition, runs a TP flash at the layer temperature and tank
   * pressure, and returns the liquid density. This provides higher accuracy density than the Klosek-McKinley (ISO 6578)
   * correlation.
   * </p>
   *
   * @param layer the tank layer
   * @return density (kg/m3) or -1 if calculation fails
   */
  private double calculateGERG2008Density(LNGTankLayer layer) {
    try {
      // The surface is at its boiling point. One bar more keeps the whole layer liquid, and changes the density by 0.04
      // %.
      SystemGERG2008Eos gergSystem = new SystemGERG2008Eos(layer.getTemperature(), tankPressure + 1.0);

      Map<String, Double> comp = layer.getComposition();
      for (Map.Entry<String, Double> entry : comp.entrySet()) {
        if (entry.getValue() > 1e-10) {
          gergSystem.addComponent(entry.getKey(), entry.getValue());
        }
      }
      gergSystem.setMixingRule(2);
      gergSystem.init(0);

      ThermodynamicOperations gergOps = new ThermodynamicOperations(gergSystem);
      gergOps.TPflash();
      gergSystem.initProperties();

      if (gergSystem.getNumberOfPhases() == 1 && !gergSystem.hasPhaseType("gas")) {
        return gergSystem.getPhase(0).getDensity("kg/m3");
      }
    } catch (Exception ex) {
      logger.debug("GERG-2008 density calculation failed, falling back to ISO 6578", ex);
    }
    return -1;
  }

  /**
   * Apply inter-layer molecular diffusion using Fick's first law.
   *
   * <p>
   * For each pair of adjacent layers, calculate mass transfer flux: J_i = D_eff * (c_upper_i - c_lower_i) / delta_h,
   * where c is concentration (mole fraction), and transfer moles to equalise compositions over time. The effective
   * diffusion coefficient includes both molecular diffusion and turbulent eddy diffusion from natural convection.
   * </p>
   *
   * @param timeStepHours time step (hours)
   */
  private void applyInterLayerDiffusion(double timeStepHours) {
    double dtSeconds = timeStepHours * 3600.0;

    for (int i = 0; i < layers.size() - 1; i++) {
      LNGTankLayer lower = layers.get(i);
      LNGTankLayer upper = layers.get(i + 1);

      // Estimate interface area and layer height
      double interfaceArea = estimateInterfaceArea();
      double deltaH = estimateLayerSpacing(lower, upper);
      if (deltaH <= 0 || interfaceArea <= 0) {
        continue;
      }

      Map<String, Double> lowerComp = lower.getComposition();
      Map<String, Double> upperComp = upper.getComposition();

      // Moles transferred per component: dn = D_eff * A * (c_upper - c_lower) / dH * dt
      // c here is mole fraction (simplified — full model would use molar concentration)
      double transferScale = effectiveDiffusionCoeff * interfaceArea * dtSeconds / deltaH;

      // Limit transfer to avoid instability (max 1% of smaller layer per step)
      double maxTransfer = Math.min(lower.getTotalMoles(), upper.getTotalMoles()) * 0.01;
      transferScale = Math.min(transferScale, maxTransfer);

      Map<String, Double> newLowerComp = new LinkedHashMap<String, Double>(lowerComp);
      Map<String, Double> newUpperComp = new LinkedHashMap<String, Double>(upperComp);

      for (String comp : lowerComp.keySet()) {
        double xLower = lowerComp.containsKey(comp) ? lowerComp.get(comp) : 0;
        double xUpper = upperComp.containsKey(comp) ? upperComp.get(comp) : 0;
        double diff = xUpper - xLower;

        if (Math.abs(diff) > 1e-12) {
          double molesTransferred = diff * transferScale;
          // Transfer from higher concentration to lower
          double fracOfLower = lower.getTotalMoles() > 0 ? molesTransferred / lower.getTotalMoles() : 0;
          double fracOfUpper = upper.getTotalMoles() > 0 ? molesTransferred / upper.getTotalMoles() : 0;

          newLowerComp.put(comp, Math.max(0, xLower + fracOfLower));
          newUpperComp.put(comp, Math.max(0, xUpper - fracOfUpper));
        }
      }

      lower.setComposition(newLowerComp);
      upper.setComposition(newUpperComp);
    }
  }

  /**
   * Estimate the liquid cross-sectional area for diffusion interface.
   *
   * @return interface area (m2)
   */
  private double estimateInterfaceArea() {
    if (tankGeometry != null) {
      return tankGeometry.getLiquidSurfaceArea(getCurrentFillFraction());
    }
    // Default: assume cylindrical with 40m diameter
    double diameter = 40.0;
    return Math.PI * diameter * diameter / 4.0;
  }

  /**
   * Estimate the vertical spacing between two layer centres.
   *
   * @param lower lower layer
   * @param upper upper layer
   * @return spacing (m)
   */
  private double estimateLayerSpacing(LNGTankLayer lower, LNGTankLayer upper) {
    double area = estimateInterfaceArea();
    if (area <= 0) {
      return 1.0;
    }
    double hLower = lower.getVolume() / area;
    double hUpper = upper.getVolume() / area;
    return (hLower + hUpper) / 2.0;
  }

  /**
   * Get current fill fraction (liquid volume / total volume).
   *
   * @return fill fraction (0-1)
   */
  public double getCurrentFillFraction() {
    double liquidVol = 0;
    for (LNGTankLayer layer : layers) {
      liquidVol += layer.getVolume();
    }
    return totalTankVolume > 0 ? liquidVol / totalTankVolume : 0;
  }

  /**
   * Get the mole-averaged bulk liquid composition across all layers.
   *
   * @return map of component name to bulk mole fraction
   */
  public Map<String, Double> getBulkLiquidComposition() {
    Map<String, Double> bulk = new LinkedHashMap<String, Double>();
    double totalMoles = 0;

    for (LNGTankLayer layer : layers) {
      totalMoles += layer.getTotalMoles();
    }

    if (totalMoles <= 0) {
      return bulk;
    }

    for (LNGTankLayer layer : layers) {
      for (Map.Entry<String, Double> entry : layer.getComposition().entrySet()) {
        String comp = entry.getKey();
        double contribution = entry.getValue() * layer.getTotalMoles() / totalMoles;
        if (bulk.containsKey(comp)) {
          bulk.put(comp, bulk.get(comp) + contribution);
        } else {
          bulk.put(comp, contribution);
        }
      }
    }
    return bulk;
  }

  /**
   * Get the list of liquid layers.
   *
   * @return list of layers (bottom to top)
   */
  public List<LNGTankLayer> getLayers() {
    return layers;
  }

  /**
   * Get total tank volume.
   *
   * @return tank volume (m3)
   */
  public double getTotalTankVolume() {
    return totalTankVolume;
  }

  /**
   * Set total tank volume.
   *
   * @param totalTankVolume tank volume (m3)
   */
  public void setTotalTankVolume(double totalTankVolume) {
    this.totalTankVolume = totalTankVolume;
  }

  /**
   * Get tank pressure.
   *
   * @return pressure (bara)
   */
  public double getTankPressure() {
    return tankPressure;
  }

  /**
   * Set tank pressure.
   *
   * @param tankPressure pressure (bara)
   */
  public void setTankPressure(double tankPressure) {
    this.tankPressure = tankPressure;
  }

  /**
   * Get overall heat transfer coefficient.
   *
   * @return U (W/m2/K)
   */
  public double getOverallHeatTransferCoeff() {
    return overallHeatTransferCoeff;
  }

  /**
   * Set overall heat transfer coefficient.
   *
   * @param u heat transfer coefficient (W/m2/K)
   */
  public void setOverallHeatTransferCoeff(double u) {
    this.overallHeatTransferCoeff = u;
  }

  /**
   * Get tank surface area.
   *
   * @return surface area (m2)
   */
  public double getTankSurfaceArea() {
    return tankSurfaceArea;
  }

  /**
   * Set tank surface area.
   *
   * @param tankSurfaceArea surface area (m2)
   */
  public void setTankSurfaceArea(double tankSurfaceArea) {
    this.tankSurfaceArea = tankSurfaceArea;
  }

  /**
   * Get current bulk temperature.
   *
   * @return bulk temperature (K)
   */
  public double getBulkTemperature() {
    return bulkTemperature;
  }

  /**
   * Get current bulk density.
   *
   * @return bulk density (kg/m3)
   */
  public double getBulkDensity() {
    return bulkDensity;
  }

  /**
   * Get total liquid moles.
   *
   * @return total moles
   */
  public double getTotalLiquidMoles() {
    return totalLiquidMoles;
  }

  /**
   * Get current vapor composition.
   *
   * @return map of component name to vapor mole fraction
   */
  public Map<String, Double> getCurrentVaporComposition() {
    return currentVaporComposition;
  }

  /**
   * Get layer merge density threshold.
   *
   * @return density threshold (kg/m3)
   */
  public double getLayerMergeDensityThreshold() {
    return layerMergeDensityThreshold;
  }

  /**
   * Set layer merge density threshold.
   *
   * @param threshold density threshold (kg/m3)
   */
  public void setLayerMergeDensityThreshold(double threshold) {
    this.layerMergeDensityThreshold = threshold;
  }

  /**
   * Get the sloshing mixing enhancement factor.
   *
   * @return mixing factor (1.0 = none)
   */
  public double getSloshingMixingFactor() {
    return sloshingMixingFactor;
  }

  /**
   * Set the sloshing mixing enhancement factor.
   *
   * <p>
   * Sloshing from wave action enhances mixing between layers and surface renewal at the liquid-vapor interface. Factor
   * of 1.0 means no enhancement (quiescent storage), values greater than 1.0 represent enhanced mixing due to ship
   * motion.
   * </p>
   *
   * @param factor mixing factor (1.0 = no sloshing effect)
   */
  public void setSloshingMixingFactor(double factor) {
    this.sloshingMixingFactor = Math.max(1.0, factor);
  }

  /**
   * Get the reference thermodynamic system.
   *
   * @return reference system
   */
  public SystemInterface getReferenceSystem() {
    return referenceSystem;
  }

  /**
   * Enable or disable GERG-2008 EOS for density calculations.
   *
   * @param useGERG2008 true to use GERG-2008 for density
   */
  public void setUseGERG2008(boolean useGERG2008) {
    this.useGERG2008 = useGERG2008;
  }

  /**
   * Check if GERG-2008 density calculation is enabled.
   *
   * @return true if using GERG-2008
   */
  public boolean isUseGERG2008() {
    return useGERG2008;
  }

  /**
   * Set the tank geometry model.
   *
   * @param geometry tank geometry
   */
  public void setTankGeometry(TankGeometry geometry) {
    this.tankGeometry = geometry;
    if (geometry != null) {
      this.tankSurfaceArea = geometry.getTotalSurfaceArea();
      this.totalTankVolume = geometry.getTotalVolume();
    }
  }

  /**
   * Get the tank geometry model.
   *
   * @return tank geometry or null
   */
  public TankGeometry getTankGeometry() {
    return tankGeometry;
  }

  /**
   * Set the multi-zone heat transfer model.
   *
   * @param model heat transfer model
   */
  public void setHeatTransferModel(TankHeatTransferModel model) {
    this.heatTransferModel = model;
  }

  /**
   * Get the heat transfer model.
   *
   * @return heat transfer model or null
   */
  public TankHeatTransferModel getHeatTransferModel() {
    return heatTransferModel;
  }

  /**
   * Set the methane number calculator.
   *
   * @param calculator methane number calculator
   */
  public void setMethaneNumberCalculator(MethaneNumberCalculator calculator) {
    this.methaneNumberCalculator = calculator;
  }

  /**
   * Get the methane number calculator.
   *
   * @return calculator or null
   */
  public MethaneNumberCalculator getMethaneNumberCalculator() {
    return methaneNumberCalculator;
  }

  /**
   * Set the sloshing model.
   *
   * @param model sloshing model
   */
  public void setSloshingModel(LNGSloshingModel model) {
    this.sloshingModel = model;
  }

  /**
   * Get the sloshing model.
   *
   * @return sloshing model or null
   */
  public LNGSloshingModel getSloshingModel() {
    return sloshingModel;
  }

  /**
   * Set the effective diffusion coefficient for inter-layer mass transfer.
   *
   * @param diffCoeff diffusion coefficient (m2/s), typical 1e-9 to 1e-8 for LNG
   */
  public void setEffectiveDiffusionCoeff(double diffCoeff) {
    this.effectiveDiffusionCoeff = diffCoeff;
  }

  /**
   * Get the effective diffusion coefficient.
   *
   * @return diffusion coefficient (m2/s)
   */
  public double getEffectiveDiffusionCoeff() {
    return effectiveDiffusionCoeff;
  }
}

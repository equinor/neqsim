package neqsim.process.equipment.pipeline;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Multi-layer radial heat transfer calculator for pipeline thermal analysis.
 *
 * <p>
 * Implements OLGA-style thermal model with these features:
 * </p>
 * <ul>
 * <li>Multiple concentric layers with different materials</li>
 * <li>Steady-state overall heat transfer coefficient (U-value) calculation</li>
 * <li>Transient heat transfer with thermal mass effects</li>
 * <li>Cooldown time estimation for shutdown scenarios</li>
 * <li>Inner and outer convective boundary conditions</li>
 * </ul>
 *
 * <p>
 * The thermal resistance network approach is used:
 * </p>
 *
 * <pre>
 * T_fluid --- R_inner --- [ Layer 1 ] --- [ Layer 2 ] --- ... --- R_outer --- T_ambient
 * </pre>
 *
 * <p>
 * References:
 * </p>
 * <ul>
 * <li>Incropera &amp; DeWitt "Fundamentals of Heat and Mass Transfer" - Chapter 3</li>
 * <li>Bai &amp; Bai "Subsea Pipelines and Risers" - Thermal Design</li>
 * <li>DNV-RP-F110 "Global Buckling of Submarine Pipelines"</li>
 * <li>OLGA 7 User Manual - Heat Transfer Model</li>
 * </ul>
 *
 * @author ASMF
 * @version 1.0
 */
public class MultilayerThermalCalculator implements Serializable {
  private static final long serialVersionUID = 1L;

  /** Number of thin rings that each layer is divided into for a cooldown calculation. */
  private static final int RINGS_PER_LAYER = 10;

  /** Time step of a cooldown calculation as a fraction of the elapsed time. */
  private static final double STEP_GROWTH = 0.005;

  /** List of thermal layers from inside to outside. */
  private List<RadialThermalLayer> layers = new ArrayList<RadialThermalLayer>();

  /** Inner (fluid-side) heat transfer coefficient [W/(m²·K)]. */
  private double innerHTC = 300.0;

  /** Outer (ambient-side) heat transfer coefficient [W/(m²·K)]. */
  private double outerHTC = 50.0;

  /** Inner radius (pipe bore) [m]. */
  private double innerRadius = 0.1;

  /** Fluid temperature [K]. */
  private double fluidTemperature = 333.15; // 60°C

  /** Ambient temperature [K]. */
  private double ambientTemperature = 277.15; // 4°C (seabed)

  /** Enable transient thermal mass effects. */
  private boolean enableThermalMass = true;

  /** Cached overall U-value based on inner surface [W/(m²·K)]. */
  private double overallUValue = 0.0;

  /** Flag indicating if U-value needs recalculation. */
  private boolean uValueDirty = true;

  /** Fluid-to-first-layer heat transfer from the most recent transient update [W/m]. */
  private double lastFluidHeatTransferPerLength = 0.0;

  /** Last-layer-to-ambient heat transfer from the most recent transient update [W/m]. */
  private double lastAmbientHeatTransferPerLength = 0.0;

  /**
   * Default constructor.
   */
  public MultilayerThermalCalculator() {
    // Empty constructor
  }

  /**
   * Construct with pipe inner radius.
   *
   * @param innerRadius Pipe inner radius in meters
   */
  public MultilayerThermalCalculator(double innerRadius) {
    this.innerRadius = innerRadius;
  }

  /**
   * Add a thermal layer to the outside of existing layers.
   *
   * <p>
   * Layers must be added from inside to outside. The inner radius of the new layer will be automatically set to match
   * the outer radius of the previous layer.
   * </p>
   *
   * @param thickness Layer thickness [m]
   * @param material Material type preset
   * @return The created layer for further customization
   */
  public RadialThermalLayer addLayer(double thickness, RadialThermalLayer.MaterialType material) {
    double ri = getOuterRadius();
    RadialThermalLayer layer = new RadialThermalLayer(material.name(), ri, thickness, material);
    layers.add(layer);
    uValueDirty = true;
    return layer;
  }

  /**
   * Add a custom thermal layer.
   *
   * @param name Layer identifier
   * @param thickness Layer thickness [m]
   * @param thermalConductivity Thermal conductivity [W/(m·K)]
   * @param density Density [kg/m³]
   * @param specificHeat Specific heat [J/(kg·K)]
   * @return The created layer
   */
  public RadialThermalLayer addCustomLayer(String name, double thickness, double thermalConductivity, double density,
      double specificHeat) {
    double ri = getOuterRadius();
    RadialThermalLayer layer = new RadialThermalLayer(name, ri, thickness, thermalConductivity, density, specificHeat);
    layers.add(layer);
    uValueDirty = true;
    return layer;
  }

  /**
   * Create a standard subsea pipeline thermal configuration.
   *
   * <p>
   * Typical layers:
   * </p>
   * <ol>
   * <li>Steel wall</li>
   * <li>FBE corrosion coating</li>
   * <li>Insulation (if specified)</li>
   * <li>Concrete weight coating (if specified)</li>
   * </ol>
   *
   * @param pipeInnerDiameter Pipe inner diameter [m]
   * @param wallThickness Steel wall thickness [m]
   * @param insulationThickness Insulation thickness [m] (0 for uninsulated)
   * @param concreteThickness Concrete coating thickness [m] (0 for none)
   * @param insulationMaterial Type of insulation material
   */
  public void createSubseaPipeConfig(double pipeInnerDiameter, double wallThickness, double insulationThickness,
      double concreteThickness, RadialThermalLayer.MaterialType insulationMaterial) {
    layers.clear();
    this.innerRadius = pipeInnerDiameter / 2.0;

    // Steel pipe wall
    addLayer(wallThickness, RadialThermalLayer.MaterialType.CARBON_STEEL);

    // FBE corrosion coating (typically 0.3-0.5 mm)
    addLayer(0.0004, RadialThermalLayer.MaterialType.FBE_COATING);

    // Insulation if specified
    if (insulationThickness > 0) {
      addLayer(insulationThickness, insulationMaterial);
    }

    // Concrete weight coating if specified
    if (concreteThickness > 0) {
      addLayer(concreteThickness, RadialThermalLayer.MaterialType.CONCRETE);
    }

    uValueDirty = true;
  }

  /**
   * Create a typical uninsulated subsea pipe.
   *
   * @param pipeInnerDiameter Pipe inner diameter [m]
   * @param wallThickness Steel wall thickness [m]
   */
  public void createBareSubseaPipe(double pipeInnerDiameter, double wallThickness) {
    createSubseaPipeConfig(pipeInnerDiameter, wallThickness, 0, 0, null);
  }

  /**
   * Create a typical insulated subsea pipe with PU foam.
   *
   * @param pipeInnerDiameter Pipe inner diameter [m]
   * @param wallThickness Steel wall thickness [m]
   * @param insulationThickness Insulation thickness [m]
   */
  public void createInsulatedSubseaPipe(double pipeInnerDiameter, double wallThickness, double insulationThickness) {
    createSubseaPipeConfig(pipeInnerDiameter, wallThickness, insulationThickness, 0,
        RadialThermalLayer.MaterialType.PU_FOAM);
  }

  /**
   * Create a buried onshore pipe configuration.
   *
   * @param pipeInnerDiameter Pipe inner diameter [m]
   * @param wallThickness Steel wall thickness [m]
   * @param burialDepth Depth of cover [m]
   * @param soilType Wet or dry soil
   */
  public void createBuriedOnshorePipe(double pipeInnerDiameter, double wallThickness, double burialDepth,
      RadialThermalLayer.MaterialType soilType) {
    layers.clear();
    this.innerRadius = pipeInnerDiameter / 2.0;

    // Steel pipe wall
    addLayer(wallThickness, RadialThermalLayer.MaterialType.CARBON_STEEL);

    // 3-layer PE coating (typical for onshore)
    addLayer(0.003, RadialThermalLayer.MaterialType.THREE_LAYER_PE);

    // Soil layer - modeled as equivalent thermal resistance
    // For buried pipes, use equivalent radius approach
    double outerR = getOuterRadius();
    double equivalentSoilThickness = calculateEquivalentSoilThickness(outerR, burialDepth);
    addLayer(equivalentSoilThickness, soilType);

    uValueDirty = true;
  }

  /**
   * Calculate equivalent soil thickness for buried pipe thermal model.
   *
   * <p>
   * Uses Carslaw &amp; Jaeger solution for isothermal cylinder below isothermal surface.
   * </p>
   *
   * @param pipeOuterRadius Pipe outer radius [m]
   * @param burialDepth Depth to pipe centerline [m]
   * @return Equivalent soil layer thickness [m]
   */
  private double calculateEquivalentSoilThickness(double pipeOuterRadius, double burialDepth) {
    // Shape factor: S = 2*pi / ln(2*H/r_o + sqrt((2*H/r_o)^2 - 1))
    // Equivalent thickness: t_eq = r_o * (exp(2*pi/S) - 1)
    double ratio = 2.0 * burialDepth / pipeOuterRadius;
    if (ratio <= 1.0) {
      ratio = 1.01; // Minimum for valid calculation
    }
    double shapeFactor = 2.0 * Math.PI / Math.log(ratio + Math.sqrt(ratio * ratio - 1.0));
    return pipeOuterRadius * (Math.exp(2.0 * Math.PI / shapeFactor) - 1.0);
  }

  /**
   * Get the current outer radius (including all layers).
   *
   * @return Outer radius in meters
   */
  public double getOuterRadius() {
    if (layers.isEmpty()) {
      return innerRadius;
    }
    return layers.get(layers.size() - 1).getOuterRadius();
  }

  /**
   * Calculate total thermal resistance per unit length.
   *
   * <p>
   * R_total = R_inner + sum(R_layers) + R_outer where:
   * </p>
   * <ul>
   * <li>R_inner = 1 / (h_i * 2 * π * r_i)</li>
   * <li>R_layer = ln(r_o/r_i) / (2 * π * k)</li>
   * <li>R_outer = 1 / (h_o * 2 * π * r_o)</li>
   * </ul>
   *
   * @return Total thermal resistance in (m·K)/W per unit length
   */
  public double calculateTotalThermalResistance() {
    double rTotal = 0.0;

    // Inner convective resistance
    if (innerHTC > 0) {
      rTotal += 1.0 / (innerHTC * 2.0 * Math.PI * innerRadius);
    }

    // Conductive resistance through each layer
    for (RadialThermalLayer layer : layers) {
      rTotal += layer.getThermalResistance();
    }

    // Outer convective resistance
    double ro = getOuterRadius();
    if (outerHTC > 0) {
      rTotal += 1.0 / (outerHTC * 2.0 * Math.PI * ro);
    }

    return rTotal;
  }

  /**
   * Calculate overall heat transfer coefficient (U-value) based on inner surface area.
   *
   * <p>
   * U_i = 1 / (A_i * R_total) = 1 / (2 * π * r_i * R_total)
   * </p>
   *
   * @return U-value in W/(m²·K)
   */
  public double calculateOverallUValue() {
    if (!uValueDirty && overallUValue > 0) {
      return overallUValue;
    }

    double rTotal = calculateTotalThermalResistance();
    if (rTotal <= 0) {
      overallUValue = 0.0;
    } else {
      overallUValue = 1.0 / (2.0 * Math.PI * innerRadius * rTotal);
    }

    uValueDirty = false;
    return overallUValue;
  }

  /**
   * Calculate heat loss per unit length.
   *
   * @return Heat loss in W/m (positive = heat leaving fluid)
   */
  public double calculateHeatLossPerLength() {
    double rTotal = calculateTotalThermalResistance();
    if (rTotal <= 0) {
      return 0.0;
    }
    return (fluidTemperature - ambientTemperature) / rTotal;
  }

  /**
   * Calculate steady-state temperature at the interface between two layers.
   *
   * @param layerIndex Layer index (0 = first layer after fluid)
   * @param atOuterSurface True for outer surface, false for inner
   * @return Temperature in Kelvin
   */
  public double calculateInterfaceTemperature(int layerIndex, boolean atOuterSurface) {
    if (layerIndex < 0 || layerIndex >= layers.size()) {
      return ambientTemperature;
    }

    double q = calculateHeatLossPerLength(); // W/m
    double T = fluidTemperature;

    // Subtract inner convective drop
    if (innerHTC > 0) {
      T -= q / (innerHTC * 2.0 * Math.PI * innerRadius);
    }

    // Subtract conductive drops through layers up to target
    for (int i = 0; i <= layerIndex; i++) {
      RadialThermalLayer layer = layers.get(i);
      double ri = layer.getInnerRadius();
      double ro = layer.getOuterRadius();
      double k = layer.getThermalConductivity();

      if (!atOuterSurface && i == layerIndex) {
        // Return inner surface temperature of this layer
        return T;
      }

      if (k > 0 && ro > ri) {
        T -= q * Math.log(ro / ri) / (2.0 * Math.PI * k);
      }
    }

    return T;
  }

  /**
   * Initialize all layers to a specified temperature.
   *
   * @param temperature Initial temperature in Kelvin
   */
  public void initializeLayerTemperatures(double temperature) {
    for (RadialThermalLayer layer : layers) {
      layer.initializeTemperature(temperature);
    }
  }

  /**
   * Initialize layer temperatures with linear interpolation between fluid and ambient.
   */
  public void initializeLayerTemperaturesLinear() {
    double rTotal = calculateTotalThermalResistance();
    double q = (fluidTemperature - ambientTemperature) / rTotal;

    double T = fluidTemperature;
    if (innerHTC > 0) {
      T -= q / (innerHTC * 2.0 * Math.PI * innerRadius);
    }

    for (RadialThermalLayer layer : layers) {
      double ri = layer.getInnerRadius();
      double ro = layer.getOuterRadius();
      double k = layer.getThermalConductivity();

      // Set to mean temperature of this layer
      double T_inner = T;
      if (k > 0 && ro > ri) {
        T -= q * Math.log(ro / ri) / (2.0 * Math.PI * k);
      }
      double T_outer = T;
      layer.initializeTemperature((T_inner + T_outer) / 2.0);
    }
  }

  /**
   * Perform transient thermal calculation for one time step.
   *
   * <p>
   * Uses a passive backward-Euler radial conduction solve with the configured fluid temperature held fixed. Each lumped
   * layer node is at the geometric mean of its inner and outer radii. Half the cylindrical layer resistance lies on
   * each side of that node, so the links recover the configured steady resistance exactly. The heat balance for each
   * layer is:
   * </p>
   *
   * <pre>
   * m * Cp * dT/dt = Q_in - Q_out
   * </pre>
   *
   * @param dt Time step in seconds
   * @throws IllegalArgumentException if time, temperatures or thermal configuration are invalid
   * @throws IllegalStateException if the thermal system cannot be solved without invalid temperatures
   */
  public void updateTransient(double dt) {
    advanceThermalState(dt, 0.0, 0.0, false);
  }

  /**
   * Advance fluid sensible energy and the radial layers in one conservative local implicit solve.
   *
   * @param fluidCapacity fluid heat capacity per unit length in J/(m K), positive and finite
   * @param fluidSource externally supplied fluid heat source per unit length in W/m
   * @param dt positive finite time step in s
   * @return updated fluid temperature in K
   * @throws IllegalArgumentException if inputs or thermal configuration are invalid
   * @throws IllegalStateException if the thermal system has no valid finite solution
   */
  double advanceCoupledTransient(double fluidCapacity, double fluidSource, double dt) {
    return advanceThermalState(dt, fluidCapacity, fluidSource, true);
  }

  /**
   * Solve a tridiagonal passive heat-capacity chain before committing any temperatures or heat diagnostics.
   *
   * @param dt step duration in s
   * @param fluidCapacity fluid capacity in J/(m K), unused for a fixed fluid boundary
   * @param fluidSource external source in W/m, unused for a fixed fluid boundary
   * @param coupled whether the fluid is the first unknown instead of a fixed boundary
   * @return endpoint fluid temperature in K
   * @throws IllegalArgumentException if configuration or inputs are not physically admissible
   * @throws IllegalStateException if an elimination pivot or endpoint is invalid
   */
  private double advanceThermalState(double dt, double fluidCapacity, double fluidSource, boolean coupled) {
    requireThermalValue(dt, "time step", true);
    requireThermalValue(fluidTemperature, "fluid temperature", true);
    requireThermalValue(ambientTemperature, "ambient temperature", true);
    requireThermalValue(innerRadius, "inner radius", true);
    requireThermalValue(innerHTC, "inner coefficient", false);
    requireThermalValue(outerHTC, "outer coefficient", false);
    if (coupled) {
      requireThermalValue(fluidCapacity, "fluid heat capacity", true);
      if (!Double.isFinite(fluidSource)) {
        throw new IllegalArgumentException("Fluid heat source must be finite");
      }
    }
    for (RadialThermalLayer layer : layers) {
      requireThermalValue(layer.getThickness(), "layer thickness", true);
      requireThermalValue(layer.getInnerRadius(), "layer inner radius", true);
      requireThermalValue(layer.getThermalConductivity(), "layer conductivity", false);
      requireThermalValue(layer.getTemperature(), "layer temperature", true);
      if (enableThermalMass) {
        requireThermalValue(layer.getThermalMassPerLength(), "layer heat capacity", true);
      }
    }

    if (!enableThermalMass || layers.isEmpty()) {
      double conductance = 0.0;
      if (innerHTC > 0.0 && outerHTC > 0.0) {
        boolean conducting = true;
        for (RadialThermalLayer layer : layers) {
          conducting &= layer.getThermalConductivity() > 0.0;
        }
        if (conducting) {
          conductance = 1.0 / calculateTotalThermalResistance();
        }
      }
      requireThermalValue(conductance, "steady conductance", false);
      double endpoint = fluidTemperature;
      if (coupled) {
        double capacityRate = fluidCapacity / dt;
        requireThermalValue(capacityRate, "fluid capacity rate", true);
        endpoint = (capacityRate * fluidTemperature + fluidSource + conductance * ambientTemperature)
            / (capacityRate + conductance);
      }
      requireThermalEndpoint(endpoint);
      double heat = conductance * (endpoint - ambientTemperature);
      if (!Double.isFinite(heat)) {
        throw new IllegalStateException("Steady thermal flux must be finite");
      }
      fluidTemperature = endpoint;
      lastFluidHeatTransferPerLength = heat;
      lastAmbientHeatTransferPerLength = heat;
      return endpoint;
    }

    int offset = coupled ? 1 : 0;
    int size = layers.size() + offset;
    double[] capacities = new double[size];
    double[] rhs = new double[size];
    double[] links = new double[size + 1];
    if (coupled) {
      capacities[0] = fluidCapacity / dt;
      rhs[0] = capacities[0] * fluidTemperature + fluidSource;
    }
    double innerFilmResistance = innerHTC > 0.0 ? 1.0 / (innerHTC * 2.0 * Math.PI * layers.get(0).getInnerRadius())
        : Double.POSITIVE_INFINITY;
    double innerConductance = 1.0 / (innerFilmResistance + halfLayerThermalResistance(layers.get(0)));
    links[offset] = innerConductance;
    for (int layer = 0; layer < layers.size(); layer++) {
      int node = layer + offset;
      RadialThermalLayer current = layers.get(layer);
      capacities[node] = current.getThermalMassPerLength() / dt;
      rhs[node] = capacities[node] * current.getTemperature();
      if (layer + 1 < layers.size()) {
        RadialThermalLayer next = layers.get(layer + 1);
        links[node + 1] = 1.0 / (halfLayerThermalResistance(current) + halfLayerThermalResistance(next));
      }
    }
    RadialThermalLayer lastLayer = layers.get(layers.size() - 1);
    double outerFilmResistance = outerHTC > 0.0 ? 1.0 / (outerHTC * 2.0 * Math.PI * lastLayer.getOuterRadius())
        : Double.POSITIVE_INFINITY;
    links[size] = 1.0 / (halfLayerThermalResistance(lastLayer) + outerFilmResistance);
    if (!coupled) {
      rhs[0] += links[0] * fluidTemperature;
    }
    rhs[size - 1] += links[size] * ambientTemperature;
    double[] pivots = new double[size];
    for (int node = 0; node < size; node++) {
      requireThermalValue(capacities[node], "capacity rate", true);
      requireThermalValue(links[node], "radial conductance", false);
      requireThermalValue(links[node + 1], "radial conductance", false);
      double ratio = node == 0 ? 0.0 : Math.min(1.0, links[node] / pivots[node - 1]);
      pivots[node] = capacities[node] + links[node + 1] + links[node] * (1.0 - ratio);
      if (node > 0) {
        rhs[node] += ratio * rhs[node - 1];
      }
      if (!Double.isFinite(pivots[node]) || pivots[node] <= 0.0 || !Double.isFinite(rhs[node])) {
        throw new IllegalStateException("Invalid radial thermal elimination at node " + node);
      }
    }
    double[] endpoint = new double[size];
    for (int node = size - 1; node >= 0; node--) {
      endpoint[node] = (rhs[node] + (node + 1 < size ? links[node + 1] * endpoint[node + 1] : 0.0)) / pivots[node];
      requireThermalEndpoint(endpoint[node]);
    }
    double updatedFluid = coupled ? endpoint[0] : fluidTemperature;
    double innerHeat = innerConductance * (updatedFluid - endpoint[offset]);
    double outerHeat = links[size] * (endpoint[size - 1] - ambientTemperature);
    if (!Double.isFinite(innerHeat) || !Double.isFinite(outerHeat)) {
      throw new IllegalStateException("Endpoint thermal fluxes must be finite");
    }
    for (int layer = 0; layer < layers.size(); layer++) {
      layers.get(layer).setTemperature(endpoint[layer + offset]);
    }
    fluidTemperature = updatedFluid;
    lastFluidHeatTransferPerLength = innerHeat;
    lastAmbientHeatTransferPerLength = outerHeat;
    return updatedFluid;
  }

  /**
   * Return the exact cylindrical resistance from a layer boundary to its geometric-midradius node.
   *
   * @param layer validated radial layer
   * @return half-layer resistance in m K/W, or positive infinity for a nonconducting layer
   */
  private static double halfLayerThermalResistance(RadialThermalLayer layer) {
    return layer.getThermalConductivity() > 0.0 ? 0.5 * layer.getThermalResistance() : Double.POSITIVE_INFINITY;
  }

  /**
   * Validate a scalar in the passive thermal configuration.
   *
   * @param value scalar value
   * @param name quantity name for a failure diagnostic
   * @param positive whether zero is forbidden
   * @throws IllegalArgumentException if the value is nonfinite or outside its sign domain
   */
  private static void requireThermalValue(double value, String name, boolean positive) {
    if (!Double.isFinite(value) || (positive ? value <= 0.0 : value < 0.0)) {
      throw new IllegalArgumentException(name + " must be finite and " + (positive ? "positive" : "nonnegative"));
    }
  }

  /**
   * Reject a failed endpoint before publishing any layer or diagnostic values.
   *
   * @param temperature proposed temperature in K
   * @throws IllegalStateException if the endpoint is not a finite positive absolute temperature
   */
  private static void requireThermalEndpoint(double temperature) {
    if (!Double.isFinite(temperature) || temperature <= 0.0) {
      throw new IllegalStateException("Thermal endpoint temperature must be positive and finite");
    }
  }

  /**
   * Validate a privately advanced thermal state before the connected pipe publishes any candidate values.
   *
   * <p>
   * Layer identities, geometry, materials and the outer boundary configuration belong to the connected calculator. They
   * must agree with the candidate. Fluid/ambient temperatures, the locally evaluated inner coefficient, layer
   * temperatures and heat-flux diagnostics may advance. Concrete calculator and layer types are required because the
   * acceptance operation does not cover additional subclass-owned state or user callbacks.
   * </p>
   *
   * @param candidate completed private calculator state
   * @throws IllegalStateException if configuration differs or candidate thermal values are invalid
   */
  void validateCandidateConfiguration(MultilayerThermalCalculator candidate) {
    if (candidate == null || getClass() != MultilayerThermalCalculator.class
        || candidate.getClass() != MultilayerThermalCalculator.class || layers.size() != candidate.layers.size()
        || innerRadius != candidate.innerRadius || outerHTC != candidate.outerHTC
        || enableThermalMass != candidate.enableThermalMass) {
      throw new IllegalStateException("Thermal candidate must retain the connected calculator configuration");
    }
    if (!Double.isFinite(candidate.innerHTC) || candidate.innerHTC < 0.0 || !Double.isFinite(candidate.outerHTC)
        || candidate.outerHTC < 0.0 || !Double.isFinite(candidate.fluidTemperature) || candidate.fluidTemperature <= 0.0
        || !Double.isFinite(candidate.ambientTemperature) || candidate.ambientTemperature <= 0.0
        || !Double.isFinite(candidate.overallUValue) || candidate.overallUValue < 0.0
        || !Double.isFinite(candidate.lastFluidHeatTransferPerLength)
        || !Double.isFinite(candidate.lastAmbientHeatTransferPerLength)) {
      throw new IllegalStateException("Thermal candidate requires finite temperatures, coefficients and heat fluxes");
    }
    for (int layer = 0; layer < layers.size(); layer++) {
      RadialThermalLayer accepted = layers.get(layer);
      RadialThermalLayer proposed = candidate.layers.get(layer);
      if (accepted.getClass() != RadialThermalLayer.class || proposed.getClass() != RadialThermalLayer.class
          || !Objects.equals(accepted.getName(), proposed.getName())
          || accepted.getMaterialType() != proposed.getMaterialType()
          || accepted.getInnerRadius() != proposed.getInnerRadius()
          || accepted.getOuterRadius() != proposed.getOuterRadius()
          || accepted.getThermalConductivity() != proposed.getThermalConductivity()
          || accepted.getDensity() != proposed.getDensity()
          || accepted.getSpecificHeat() != proposed.getSpecificHeat()) {
        throw new IllegalStateException("Thermal candidate must retain the connected radial-layer configuration");
      }
      if (!Double.isFinite(proposed.getTemperature()) || proposed.getTemperature() <= 0.0
          || !Double.isFinite(proposed.getPreviousTemperature()) || proposed.getPreviousTemperature() <= 0.0) {
        throw new IllegalStateException("Thermal candidate radial-layer temperatures must be positive and finite");
      }
    }
  }

  /**
   * Install a validated candidate while preserving the connected calculator and all its radial-layer objects.
   *
   * <p>
   * The owning pipe must validate first and keep both objects unchanged between validation and acceptance. Exact
   * concrete layer types are checked during validation, so the temperature assignments below invoke no user code. Both
   * current and previous temperatures are retained. Geometry and material values remain owned by the original layers;
   * no allocation or heat-transfer solve occurs during acceptance.
   * </p>
   *
   * @param candidate previously validated private thermal state
   */
  void acceptCandidateState(MultilayerThermalCalculator candidate) {
    for (int layer = 0; layer < layers.size(); layer++) {
      RadialThermalLayer accepted = layers.get(layer);
      RadialThermalLayer proposed = candidate.layers.get(layer);
      accepted.initializeTemperature(proposed.getPreviousTemperature());
      accepted.setTemperature(proposed.getTemperature());
    }
    innerHTC = candidate.innerHTC;
    outerHTC = candidate.outerHTC;
    fluidTemperature = candidate.fluidTemperature;
    ambientTemperature = candidate.ambientTemperature;
    overallUValue = candidate.overallUValue;
    uValueDirty = candidate.uValueDirty;
    lastFluidHeatTransferPerLength = candidate.lastFluidHeatTransferPerLength;
    lastAmbientHeatTransferPerLength = candidate.lastAmbientHeatTransferPerLength;
  }

  /**
   * Get the fluid-to-first-layer heat transfer used by the most recent transient update.
   *
   * <p>
   * The sign is positive when energy leaves the fluid. This is the backward-Euler endpoint flux used throughout the
   * accepted thermal step's discrete energy balance. When thermal mass is disabled or no layers are configured, it is
   * the steady overall-U heat loss evaluated at the endpoint fluid temperature.
   * </p>
   *
   * @return fluid-to-wall heat transfer in W/m
   */
  public double getLastFluidHeatTransferPerLength() {
    return lastFluidHeatTransferPerLength;
  }

  /**
   * Get the last-layer-to-ambient heat transfer used by the most recent transient update.
   *
   * <p>
   * The sign is positive when energy leaves the radial layers for the ambient. This is the backward-Euler endpoint flux
   * used throughout the accepted thermal step's discrete energy balance. When thermal mass is disabled or no layers are
   * configured, it is the steady overall-U heat loss evaluated at the endpoint fluid temperature.
   * </p>
   *
   * @return wall-to-ambient heat transfer in W/m
   */
  public double getLastAmbientHeatTransferPerLength() {
    return lastAmbientHeatTransferPerLength;
  }

  /**
   * Calculate the time for the pipe wall to cool from the current layer temperatures to a target temperature.
   *
   * <p>
   * This method has no fluid: only the heat stored in the layers is counted, and no heat passes the inner surface. For
   * the no-touch time of a filled pipe, use {@link #calculateShutdownCooldownTime(double, double)}. A gas or liquid
   * filling makes the time longer. The calculator is not changed.
   * </p>
   *
   * @param targetTemperature target temperature of the innermost layer in Kelvin
   * @return cooldown time in hours; zero if the wall is already at the target or no layers are configured, and positive
   * infinity if the target is at or below ambient or if a layer or the outer surface passes no heat
   * @throws IllegalArgumentException if the target or the thermal configuration is invalid
   * @throws IllegalStateException if the cooldown calculation does not reach the target
   */
  public double calculateCooldownTime(double targetTemperature) {
    requireThermalValue(targetTemperature, "target temperature", true);
    MultilayerThermalCalculator rings = copyWithThinRings();
    if (rings.layers.isEmpty()) {
      return 0.0;
    }
    rings.enableThermalMass = true;
    rings.innerHTC = 0.0; // No heat passes between the wall and the bore.
    return rings.marchToTarget(targetTemperature, 0.0);
  }

  /**
   * Calculate the no-touch time after a shutdown: how long a filled pipe stays above a target temperature.
   *
   * <p>
   * The pipe is in steady operation at the configured fluid temperature when the flow stops. The heat stored in the
   * fluid and in every layer then leaves through all layers and the outer film. The calculation has these steps:
   * </p>
   * <ol>
   * <li>Each layer is divided into thin rings. One temperature for a whole layer is too coarse for thick insulation and
   * soil, where the inside cools long before the outside.</li>
   * <li>The rings start with the steady temperature profile between fluid and ambient.</li>
   * <li>Fluid and rings are advanced together with the implicit heat balance of
   * {@link #advanceCoupledTransient(double, double, double)} until the fluid reaches the target.</li>
   * </ol>
   *
   * <p>
   * The fluid has one temperature over the cross-section and a constant heat capacity. Heat from condensation, hydrate
   * or wax is not included, and there is no heat flow along the pipe. The calculator is not changed.
   * </p>
   *
   * @param targetTemperature target fluid temperature in Kelvin
   * @param fluidHeatCapacityPerLength heat capacity of the fluid in the bore in J/(m K): area times density times
   * specific heat capacity
   * @return time in hours; zero if the fluid is already at the target, and positive infinity if the target is at or
   * below ambient or if no heat can leave the fluid
   * @throws IllegalArgumentException if an argument or the thermal configuration is invalid
   * @throws IllegalStateException if the cooldown calculation does not reach the target
   */
  public double calculateShutdownCooldownTime(double targetTemperature, double fluidHeatCapacityPerLength) {
    requireThermalValue(targetTemperature, "target temperature", true);
    requireThermalValue(fluidHeatCapacityPerLength, "fluid heat capacity", true);
    MultilayerThermalCalculator rings = copyWithThinRings();
    rings.initializeLayerTemperaturesLinear();
    return innerHTC > 0.0 || targetTemperature >= fluidTemperature
        ? rings.marchToTarget(targetTemperature, fluidHeatCapacityPerLength)
        : Double.POSITIVE_INFINITY;
  }

  /**
   * Copy this calculator with every layer divided into thin rings.
   *
   * <p>
   * The ring radii form a geometric series, so all rings of a layer have the same thermal resistance. Total resistance
   * and total heat capacity are the same as in the original layers. Each ring gets the temperature of its layer. Layers
   * without thickness have no resistance and no heat capacity, and are left out.
   * </p>
   *
   * @return independent calculator whose state can be advanced without changing this one
   */
  private MultilayerThermalCalculator copyWithThinRings() {
    MultilayerThermalCalculator copy = new MultilayerThermalCalculator(innerRadius);
    copy.innerHTC = innerHTC;
    copy.outerHTC = outerHTC;
    copy.fluidTemperature = fluidTemperature;
    copy.ambientTemperature = ambientTemperature;
    copy.enableThermalMass = enableThermalMass;
    for (RadialThermalLayer layer : layers) {
      if (layer.getThickness() == 0.0) {
        continue;
      }
      double radiusRatio = Math.pow(layer.getOuterRadius() / layer.getInnerRadius(), 1.0 / RINGS_PER_LAYER);
      double ringInnerRadius = layer.getInnerRadius();
      for (int ring = 1; ring <= RINGS_PER_LAYER; ring++) {
        double ringOuterRadius = ring == RINGS_PER_LAYER ? layer.getOuterRadius() : ringInnerRadius * radiusRatio;
        RadialThermalLayer thinRing = new RadialThermalLayer(layer.getName(), ringInnerRadius,
            ringOuterRadius - ringInnerRadius, layer.getThermalConductivity(), layer.getDensity(),
            layer.getSpecificHeat());
        thinRing.initializeTemperature(layer.getTemperature());
        copy.layers.add(thinRing);
        ringInnerRadius = ringOuterRadius;
      }
    }
    return copy;
  }

  /**
   * Advance this calculator in time until the pipe contents reach the target temperature.
   *
   * <p>
   * The product of total heat capacity and total resistance is an upper limit for the slowest time constant. It sets
   * the scale of the time steps. The first steps are a millionth of it, so that a fluid that cools much faster than
   * thick soil is also resolved. The step then grows with the elapsed time, up to a thousandth of the time constant.
   * The time within the last step is found with an exponential between its two end temperatures.
   * </p>
   *
   * @param targetTemperature target temperature in Kelvin
   * @param fluidCapacity fluid heat capacity in J/(m K), or zero to follow the innermost ring of an empty pipe
   * @return elapsed time in hours, zero for a target that is already reached or infinity for one that is never reached
   * @throws IllegalArgumentException if the thermal configuration is invalid
   * @throws IllegalStateException if the target is not reached within the largest possible number of steps
   */
  private double marchToTarget(double targetTemperature, double fluidCapacity) {
    boolean filled = fluidCapacity > 0.0;
    double temperature = filled ? fluidTemperature : layers.get(0).getTemperature();
    if (targetTemperature >= temperature) {
      return 0.0;
    }
    if (targetTemperature <= ambientTemperature || !canLoseHeatToAmbient()) {
      return Double.POSITIVE_INFINITY;
    }

    double totalCapacity = fluidCapacity + (enableThermalMass ? getTotalThermalMass() : 0.0);
    double timeScale = totalCapacity * calculateTotalThermalResistance();
    requireThermalValue(timeScale, "thermal time constant", true);
    double shortestStep = timeScale * 1.0e-6;
    double longestStep = timeScale * 1.0e-3;
    double logarithmicDrop = Math.log((temperature - ambientTemperature) / (targetTemperature - ambientTemperature));
    // The slowest mode needs about 1000 steps for each factor e. Twice that and the short first steps is a safe limit.
    long largestStepCount = 10000L + (long) (2000.0 * logarithmicDrop);

    double elapsed = 0.0;
    for (long step = 0; step < largestStepCount; step++) {
      double stepLength = Math.min(longestStep, Math.max(shortestStep, STEP_GROWTH * elapsed));
      double previous = temperature;
      if (filled) {
        temperature = advanceCoupledTransient(fluidCapacity, 0.0, stepLength);
      } else {
        updateTransient(stepLength);
        temperature = layers.get(0).getTemperature();
      }
      if (temperature <= targetTemperature) {
        double fraction = Math.log((previous - ambientTemperature) / (targetTemperature - ambientTemperature))
            / Math.log((previous - ambientTemperature) / (temperature - ambientTemperature));
        return (elapsed + Math.min(1.0, fraction) * stepLength) / 3600.0;
      }
      elapsed += stepLength;
    }
    throw new IllegalStateException("Cooldown calculation did not reach " + targetTemperature + " K in "
        + largestStepCount + " steps; last temperature " + temperature + " K");
  }

  /**
   * Check that heat can pass every layer and the outer surface.
   *
   * @return true if no layer and no outer film is a perfect insulator
   */
  private boolean canLoseHeatToAmbient() {
    if (!(outerHTC > 0.0)) {
      return false;
    }
    for (RadialThermalLayer layer : layers) {
      if (!(layer.getThermalConductivity() > 0.0)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Calculate the time for the pipe wall to cool to the hydrate formation temperature.
   *
   * <p>
   * As {@link #calculateCooldownTime(double)}, this counts only the heat in the layers and not the fluid.
   * </p>
   *
   * @param hydrateTemperature Hydrate formation temperature in Kelvin
   * @return Time to reach hydrate temperature in hours
   */
  public double calculateHydrateCooldownTime(double hydrateTemperature) {
    return calculateCooldownTime(hydrateTemperature);
  }

  /**
   * Get total thermal mass per unit length of all layers.
   *
   * @return Thermal mass in J/(K·m)
   */
  public double getTotalThermalMass() {
    double total = 0.0;
    for (RadialThermalLayer layer : layers) {
      total += layer.getThermalMassPerLength();
    }
    return total;
  }

  /**
   * Get total mass per unit length of all layers.
   *
   * @return Mass in kg/m
   */
  public double getTotalMassPerLength() {
    double total = 0.0;
    for (RadialThermalLayer layer : layers) {
      total += layer.getMassPerLength();
    }
    return total;
  }

  /**
   * Get the list of thermal layers.
   *
   * @return Unmodifiable list of layers
   */
  public List<RadialThermalLayer> getLayers() {
    return java.util.Collections.unmodifiableList(layers);
  }

  /**
   * Get number of layers.
   *
   * @return Number of thermal layers
   */
  public int getNumberOfLayers() {
    return layers.size();
  }

  /**
   * Clear all layers.
   */
  public void clearLayers() {
    layers.clear();
    uValueDirty = true;
  }

  /**
   * Get inner heat transfer coefficient.
   *
   * @return h_inner in W/(m²·K)
   */
  public double getInnerHTC() {
    return innerHTC;
  }

  /**
   * Set inner (fluid-side) heat transfer coefficient.
   *
   * <p>
   * Typical values:
   * </p>
   * <ul>
   * <li>Gas (low pressure): 20-50 W/(m²·K)</li>
   * <li>Gas (high pressure): 100-300 W/(m²·K)</li>
   * <li>Oil: 100-500 W/(m²·K)</li>
   * <li>Water: 500-10000 W/(m²·K)</li>
   * <li>Two-phase: 500-5000 W/(m²·K)</li>
   * </ul>
   *
   * @param htc Heat transfer coefficient in W/(m²·K)
   */
  public void setInnerHTC(double htc) {
    this.innerHTC = htc;
    uValueDirty = true;
  }

  /**
   * Get outer heat transfer coefficient.
   *
   * @return h_outer in W/(m²·K)
   */
  public double getOuterHTC() {
    return outerHTC;
  }

  /**
   * Set outer (ambient-side) heat transfer coefficient.
   *
   * <p>
   * Typical values:
   * </p>
   * <ul>
   * <li>Still air: 5-10 W/(m²·K)</li>
   * <li>Forced air/wind: 25-100 W/(m²·K)</li>
   * <li>Still water: 50-100 W/(m²·K)</li>
   * <li>Flowing water/current: 100-500 W/(m²·K)</li>
   * <li>Buried (soil contact): Modeled as conduction layer</li>
   * </ul>
   *
   * @param htc Heat transfer coefficient in W/(m²·K)
   */
  public void setOuterHTC(double htc) {
    this.outerHTC = htc;
    uValueDirty = true;
  }

  /**
   * Get inner radius.
   *
   * @return Inner radius in meters
   */
  public double getInnerRadius() {
    return innerRadius;
  }

  /**
   * Set inner radius (pipe bore).
   *
   * @param radius Inner radius in meters
   */
  public void setInnerRadius(double radius) {
    this.innerRadius = radius;
    uValueDirty = true;
  }

  /**
   * Get fluid temperature.
   *
   * @return Temperature in Kelvin
   */
  public double getFluidTemperature() {
    return fluidTemperature;
  }

  /**
   * Set fluid temperature.
   *
   * @param temperature Temperature in Kelvin
   */
  public void setFluidTemperature(double temperature) {
    this.fluidTemperature = temperature;
  }

  /**
   * Get ambient temperature.
   *
   * @return Temperature in Kelvin
   */
  public double getAmbientTemperature() {
    return ambientTemperature;
  }

  /**
   * Set ambient temperature.
   *
   * @param temperature Temperature in Kelvin
   */
  public void setAmbientTemperature(double temperature) {
    this.ambientTemperature = temperature;
  }

  /**
   * Check if thermal mass effects are enabled.
   *
   * @return True if transient thermal mass is considered
   */
  public boolean isEnableThermalMass() {
    return enableThermalMass;
  }

  /**
   * Enable or disable thermal mass effects.
   *
   * @param enable True to enable transient thermal mass calculations
   */
  public void setEnableThermalMass(boolean enable) {
    this.enableThermalMass = enable;
  }

  /**
   * Calculate inner heat transfer coefficient using Dittus-Boelter correlation.
   *
   * <p>
   * Nu = 0.023 * Re^0.8 * Pr^n where n = 0.4 for heating, 0.3 for cooling h = Nu * k / D
   * </p>
   *
   * @param velocity Fluid velocity [m/s]
   * @param density Fluid density [kg/m³]
   * @param viscosity Dynamic viscosity [Pa·s]
   * @param thermalConductivity Fluid thermal conductivity [W/(m·K)]
   * @param prandtl Prandtl number
   * @param isHeating True if fluid is being heated, false if cooled
   * @return Heat transfer coefficient in W/(m²·K)
   */
  public double calculateInnerHTCDittusBoelter(double velocity, double density, double viscosity,
      double thermalConductivity, double prandtl, boolean isHeating) {
    double D = 2.0 * innerRadius;
    double Re = density * velocity * D / viscosity;

    if (Re < 2300) {
      // Laminar: Nu = 3.66 (constant wall temperature)
      return 3.66 * thermalConductivity / D;
    }

    // Turbulent: Dittus-Boelter
    double n = isHeating ? 0.4 : 0.3;
    double Nu = 0.023 * Math.pow(Re, 0.8) * Math.pow(prandtl, n);
    return Nu * thermalConductivity / D;
  }

  /**
   * Get a summary string of the thermal configuration.
   *
   * @return Multi-line summary
   */
  public String getSummary() {
    StringBuilder sb = new StringBuilder();
    sb.append("Multi-layer Thermal Configuration:\n");
    sb.append(String.format("  Inner radius: %.4f m (ID = %.1f mm)\n", innerRadius, innerRadius * 2000));
    sb.append(String.format("  Inner HTC: %.1f W/(m²·K)\n", innerHTC));
    sb.append(String.format("  Outer HTC: %.1f W/(m²·K)\n", outerHTC));
    sb.append(String.format("  Fluid temperature: %.1f K (%.1f °C)\n", fluidTemperature, fluidTemperature - 273.15));
    sb.append(
        String.format("  Ambient temperature: %.1f K (%.1f °C)\n", ambientTemperature, ambientTemperature - 273.15));

    sb.append("\nLayers (inside to outside):\n");
    for (int i = 0; i < layers.size(); i++) {
      RadialThermalLayer layer = layers.get(i);
      sb.append(String.format("  %d. %s: t=%.1f mm, k=%.3f W/(m·K), R=%.4f (m·K)/W\n", i + 1, layer.getName(),
          layer.getThickness() * 1000, layer.getThermalConductivity(), layer.getThermalResistance()));
    }

    sb.append(String.format("\nOuter radius: %.4f m (OD = %.1f mm)\n", getOuterRadius(), getOuterRadius() * 2000));
    sb.append(String.format("Total thermal resistance: %.4f (m·K)/W\n", calculateTotalThermalResistance()));
    sb.append(String.format("Overall U-value (inner basis): %.2f W/(m²·K)\n", calculateOverallUValue()));
    sb.append(String.format("Heat loss rate: %.1f W/m\n", calculateHeatLossPerLength()));

    return sb.toString();
  }

  @Override
  public String toString() {
    return String.format("MultilayerThermalCalculator[%d layers, U=%.2f W/(m²·K), Q=%.1f W/m]", layers.size(),
        calculateOverallUValue(), calculateHeatLossPerLength());
  }
}

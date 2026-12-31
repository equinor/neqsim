package neqsim.process.fielddevelopment.subsea;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import neqsim.process.costestimation.CostEstimateBasis;
import neqsim.process.costestimation.CostEstimateResult;
import neqsim.process.costestimation.EstimateClass;
import neqsim.process.costestimation.MaterialTakeOffItem;
import neqsim.process.engineering.calculation.EngineeringCalculationContext;
import neqsim.process.engineering.calculation.EngineeringCalculationResult;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.network.FieldNetworkTopology;
import neqsim.process.equipment.network.FieldNetworkTopology.EdgeRole;
import neqsim.process.equipment.network.LoopedPipeNetwork;
import neqsim.process.equipment.network.NetworkConstraint;
import neqsim.process.equipment.network.NetworkConstraints;
import neqsim.process.equipment.network.NetworkDecisionVariable;
import neqsim.process.equipment.network.NetworkObjective;
import neqsim.process.equipment.network.NetworkObjectives;
import neqsim.process.equipment.network.WellFlowlineNetwork;
import neqsim.process.equipment.pipeline.AdiabaticTwoPhasePipe;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.subsea.FlexiblePipe;
import neqsim.process.equipment.subsea.PLEM;
import neqsim.process.equipment.subsea.PLET;
import neqsim.process.equipment.subsea.SimpleFlowLine;
import neqsim.process.equipment.subsea.SubseaJumper;
import neqsim.process.equipment.subsea.SubseaManifold;
import neqsim.process.equipment.subsea.SubseaTree;
import neqsim.process.equipment.subsea.SubseaWell;
import neqsim.process.equipment.subsea.Umbilical;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.fielddevelopment.tieback.HostFacility;
import neqsim.process.fielddevelopment.tieback.TiebackAnalyzer;
import neqsim.process.fielddevelopment.tieback.TiebackOption;
import neqsim.process.mechanicaldesign.pipeline.DnvStF101PipelineAssessment;
import neqsim.process.mechanicaldesign.subsea.DnvRpF109OnBottomStabilityAssessment;
import neqsim.process.mechanicaldesign.subsea.SURFCostEstimator;
import neqsim.process.mechanicaldesign.subsea.SURFCostEstimator.LineCategory;
import neqsim.process.mechanicaldesign.subsea.SURFCostEstimator.LineDesign;
import neqsim.process.mechanicaldesign.subsea.SubseaCostEstimator;
import neqsim.process.mechanicaldesign.subsea.WellCostEstimator;
import neqsim.process.mechanicaldesign.subsea.WellCostEstimator.WellLocationType;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;

/**
 * Unified subsea production system for field development workflow integration.
 *
 * <p>
 * This class provides a high-level abstraction for modeling subsea production systems, integrating multiple NeqSim
 * components:
 * </p>
 * <ul>
 * <li>{@link SubseaWell} - Well tubing from reservoir to seabed</li>
 * <li>{@link SimpleFlowLine} - Flowline from well to manifold/host</li>
 * <li>{@link WellFlowlineNetwork} - Multi-well gathering network with manifolds</li>
 * <li>{@link TiebackAnalyzer} - Cost estimation for subsea infrastructure</li>
 * </ul>
 *
 * <h2>Subsea Architecture Types</h2>
 * <ul>
 * <li><b>DIRECT_TIEBACK</b> - Wells tied directly to host (short distances, &lt;10km)</li>
 * <li><b>MANIFOLD_CLUSTER</b> - Wells grouped at subsea manifold then tied back</li>
 * <li><b>DAISY_CHAIN</b> - Wells connected in series along flowline</li>
 * <li><b>TEMPLATE</b> - Multiple wells from single seabed template</li>
 * </ul>
 *
 * <h2>Example Usage</h2>
 *
 * <pre>{@code
 * // Create subsea system
 * SubseaProductionSystem subsea = new SubseaProductionSystem("Snohvit Satellite");
 * subsea.setArchitecture(SubseaArchitecture.MANIFOLD_CLUSTER);
 * subsea.setWaterDepthM(350.0);
 * subsea.setTiebackDistanceKm(25.0);
 *
 * // Configure wells
 * subsea.setWellCount(4);
 * subsea.setWellheadPressureBara(180.0);
 * subsea.setWellheadTemperatureC(80.0);
 *
 * // Set fluid
 * subsea.setReservoirFluid(gasCondensateFluid);
 *
 * // Configure flowline
 * subsea.setFlowlineDiameterInches(12.0);
 * subsea.setSeabedTemperatureC(4.0);
 *
 * // Define host facility
 * HostFacility host = HostFacility.builder("Snohvit LNG").location(71.3, 20.8).waterDepth(350)
 *     .gasCapacity(20.0, "MSm3/d").build();
 * subsea.setHostFacility(host);
 *
 * // Build and run
 * subsea.build();
 * subsea.run();
 *
 * // Get results
 * double arrivalPressure = subsea.getArrivalPressureBara();
 * double arrivalTemperature = subsea.getArrivalTemperatureC();
 * SubseaSystemResult result = subsea.getResult();
 * }</pre>
 *
 * @author ESOL
 * @version 1.0
 * @see SubseaWell
 * @see SimpleFlowLine
 * @see WellFlowlineNetwork
 * @see TiebackAnalyzer
 */
public class SubseaProductionSystem implements Serializable {
  private static final long serialVersionUID = 1000L;

  /**
   * Subsea architecture configuration.
   */
  public enum SubseaArchitecture {
    /** Wells tied directly to host (no manifold). */
    DIRECT_TIEBACK,
    /** Wells grouped at subsea manifold before tieback. */
    MANIFOLD_CLUSTER,
    /** Wells connected in series (daisy chain). */
    DAISY_CHAIN,
    /** Multiple wells from single seabed template. */
    TEMPLATE
  }

  // ============================================================================
  // CONFIGURATION
  // ============================================================================

  private String name;
  private SubseaArchitecture architecture = SubseaArchitecture.MANIFOLD_CLUSTER;

  // Field parameters
  private double waterDepthM = 350.0;
  private double tiebackDistanceKm = 25.0;
  private double discoveryLatitude = 60.0;
  private double discoveryLongitude = 3.0;

  // Well parameters
  private int wellCount = 4;
  private double reservoirPressureBara = 350.0;
  private double reservoirTemperatureC = 100.0;
  private double wellheadPressureBara = 180.0;
  private double wellheadTemperatureC = 80.0;
  private double ratePerWellSm3d = 1.0e6;
  private double wellDepthM = 3000.0;
  private double tubingDiameterInches = 6.0;
  private WellLocationType wellLocationType = WellLocationType.SUBSEA_WET_TREE;
  private SubseaWell.RigType rigType = SubseaWell.RigType.SEMI_SUBMERSIBLE;
  private SubseaWell.CompletionType completionType = SubseaWell.CompletionType.CASED_PERFORATED;
  private SubseaCostEstimator.Region costRegion = SubseaCostEstimator.Region.NORWAY;
  private double reservoirDevelopmentCostMusd = Double.NaN;

  // Manifold parameters
  private int manifoldCount = 1;
  private double manifoldPressureDropBara = 2.0;

  // Flowline parameters
  private double flowlineDiameterInches = 12.0;
  private double flowlineWallThicknessMm = 25.0;
  private double seabedTemperatureC = 4.0;
  private double flowlineU;

  /**
   * Configure heat exchange on generated flowlines before building the system.
   *
   * @param coefficient overall U in W/(m2 K) based on inside diameter, zero for adiabatic
   * @return this system
   */
  public SubseaProductionSystem setFlowlineHeatTransferCoefficient(double coefficient) {
    if (!Double.isFinite(coefficient) || coefficient < 0) {
      throw new IllegalArgumentException("Expected nonnegative flowline U in W/(m2 K)");
    }
    flowlineU = coefficient;
    return this;
  }

  private double insulationThicknessMm = 50.0;
  private String flowlineMaterial = "Carbon Steel"; // CRA, Flexible, etc.

  /** Route-specific mechanical/cost design keyed by canonical field edge ID. */
  private final Map<String, LineDesign> lineDesigns = new LinkedHashMap<String, LineDesign>();

  // Umbilical parameters
  private double umbilicalLengthKm; // Auto-calculated if not set

  // Riser parameters
  private boolean includeRisers = true;
  private boolean flexibleRiser = true;
  private int productionRiserCount = 1;
  private double riserDiameterInches = 0.0;

  // Host facility
  private HostFacility hostFacility;

  // Fluid
  private SystemInterface reservoirFluid;

  // ============================================================================
  // INTERNAL MODELS
  // ============================================================================

  private transient ProcessSystem subseaProcess;
  private transient List<SubseaWell> wells = new ArrayList<>();
  private transient List<SubseaTree> trees = new ArrayList<>();
  private transient List<SubseaJumper> jumpers = new ArrayList<>();
  private transient List<SubseaManifold> manifolds = new ArrayList<>();
  private transient List<PLET> plets = new ArrayList<>();
  private transient List<PLEM> plems = new ArrayList<>();
  private transient List<Umbilical> umbilicals = new ArrayList<>();
  private transient List<FlexiblePipe> risers = new ArrayList<>();
  private transient List<SimpleFlowLine> steelRisers = new ArrayList<>();
  private transient List<ThrottlingValve> subseaChokes = new ArrayList<>();
  private transient List<SimpleFlowLine> flowlines = new ArrayList<>();
  private transient WellFlowlineNetwork network;
  private transient TiebackAnalyzer tiebackAnalyzer;
  private transient TiebackOption tiebackOption;
  private transient SURFCostEstimator surfCostEstimator;

  // ============================================================================
  // RESULTS
  // ============================================================================

  private SubseaSystemResult result;
  private boolean hasRun = false;

  // ============================================================================
  // CONSTRUCTORS
  // ============================================================================

  /**
   * Creates a new subsea production system.
   *
   * @param name system name
   */
  public SubseaProductionSystem(String name) {
    this.name = name;
    this.tiebackAnalyzer = new TiebackAnalyzer();
  }

  // ============================================================================
  // CONFIGURATION METHODS (Fluent API)
  // ============================================================================

  /**
   * Sets the subsea architecture type.
   *
   * @param arch architecture type
   * @return this for chaining
   */
  public SubseaProductionSystem setArchitecture(SubseaArchitecture arch) {
    this.architecture = arch;
    return this;
  }

  /**
   * Sets water depth.
   *
   * @param depthM water depth in meters, positive downwards; zero gives a system without risers
   * @return this for chaining
   * @throws IllegalArgumentException when the depth is negative or not finite
   */
  public SubseaProductionSystem setWaterDepthM(double depthM) {
    if (!Double.isFinite(depthM) || depthM < 0) {
      throw new IllegalArgumentException("Expected nonnegative water depth in m, got " + depthM);
    }
    this.waterDepthM = depthM;
    return this;
  }

  /**
   * Sets tieback distance from discovery to host.
   *
   * @param distanceKm distance in kilometers
   * @return this for chaining
   */
  public SubseaProductionSystem setTiebackDistanceKm(double distanceKm) {
    this.tiebackDistanceKm = distanceKm;
    return this;
  }

  /**
   * Sets discovery location.
   *
   * @param latitude latitude in degrees
   * @param longitude longitude in degrees
   * @return this for chaining
   */
  public SubseaProductionSystem setDiscoveryLocation(double latitude, double longitude) {
    this.discoveryLatitude = latitude;
    this.discoveryLongitude = longitude;
    return this;
  }

  /**
   * Sets the number of production wells.
   *
   * @param count well count
   * @return this for chaining
   */
  public SubseaProductionSystem setWellCount(int count) {
    this.wellCount = count;
    return this;
  }

  /**
   * Sets reservoir conditions.
   *
   * @param pressureBara reservoir pressure in bara
   * @param temperatureC reservoir temperature in Celsius
   * @return this for chaining
   */
  public SubseaProductionSystem setReservoirConditions(double pressureBara, double temperatureC) {
    this.reservoirPressureBara = pressureBara;
    this.reservoirTemperatureC = temperatureC;
    return this;
  }

  /**
   * Sets wellhead conditions.
   *
   * @param pressureBara wellhead pressure in bara
   * @param temperatureC wellhead temperature in Celsius
   * @return this for chaining
   */
  public SubseaProductionSystem setWellheadConditions(double pressureBara, double temperatureC) {
    this.wellheadPressureBara = pressureBara;
    this.wellheadTemperatureC = temperatureC;
    return this;
  }

  /**
   * Sets production rate per well.
   *
   * @param rateSm3d stream rate in gas-equivalent Sm3/day, not stock-tank oil rate
   * @return this for chaining
   */
  public SubseaProductionSystem setRatePerWell(double rateSm3d) {
    this.ratePerWellSm3d = rateSm3d;
    return this;
  }

  /**
   * Sets well depth (measured depth).
   *
   * @param depthM well depth in meters
   * @return this for chaining
   */
  public SubseaProductionSystem setWellDepthM(double depthM) {
    this.wellDepthM = depthM;
    return this;
  }

  /**
   * Sets tubing diameter.
   *
   * @param diameterInches tubing ID in inches
   * @return this for chaining
   */
  public SubseaProductionSystem setTubingDiameterInches(double diameterInches) {
    this.tubingDiameterInches = diameterInches;
    return this;
  }

  /**
   * Sets well location and tree installation basis.
   *
   * @param locationType dry-tree or wet-tree location basis
   * @return this for chaining
   */
  public SubseaProductionSystem setWellLocationType(WellLocationType locationType) {
    this.wellLocationType = locationType == null ? WellLocationType.SUBSEA_WET_TREE : locationType;
    return this;
  }

  /**
   * Sets drilling rig type for generated wells.
   *
   * @param rigType drilling rig type
   * @return this for chaining
   */
  public SubseaProductionSystem setRigType(SubseaWell.RigType rigType) {
    this.rigType = rigType == null ? SubseaWell.RigType.SEMI_SUBMERSIBLE : rigType;
    return this;
  }

  /**
   * Sets completion type for generated wells.
   *
   * @param completionType completion type
   * @return this for chaining
   */
  public SubseaProductionSystem setCompletionType(SubseaWell.CompletionType completionType) {
    this.completionType = completionType == null ? SubseaWell.CompletionType.CASED_PERFORATED : completionType;
    return this;
  }

  /**
   * Sets cost estimation region for wells and SURF equipment.
   *
   * @param costRegion regional cost basis
   * @return this for chaining
   */
  public SubseaProductionSystem setCostRegion(SubseaCostEstimator.Region costRegion) {
    this.costRegion = costRegion == null ? SubseaCostEstimator.Region.NORWAY : costRegion;
    return this;
  }

  /**
   * Sets reservoir appraisal and reservoir-management CAPEX.
   *
   * @param costMusd reservoir development cost in MUSD
   * @return this for chaining
   */
  public SubseaProductionSystem setReservoirDevelopmentCostMusd(double costMusd) {
    this.reservoirDevelopmentCostMusd = Math.max(0.0, costMusd);
    return this;
  }

  /**
   * Sets flowline diameter.
   *
   * @param diameterInches flowline ID in inches
   * @return this for chaining
   * @throws IllegalArgumentException when the diameter is not positive or not finite
   */
  public SubseaProductionSystem setFlowlineDiameterInches(double diameterInches) {
    if (!Double.isFinite(diameterInches) || diameterInches <= 0) {
      throw new IllegalArgumentException("Expected positive flowline diameter in inches, got " + diameterInches);
    }
    this.flowlineDiameterInches = diameterInches;
    return this;
  }

  /**
   * Sets flowline wall thickness.
   *
   * @param thicknessMm wall thickness in millimeters
   * @return this for chaining
   */
  public SubseaProductionSystem setFlowlineWallThicknessMm(double thicknessMm) {
    this.flowlineWallThicknessMm = thicknessMm;
    return this;
  }

  /**
   * Sets seabed temperature.
   *
   * @param temperatureC seabed temperature in Celsius
   * @return this for chaining
   */
  public SubseaProductionSystem setSeabedTemperatureC(double temperatureC) {
    this.seabedTemperatureC = temperatureC;
    return this;
  }

  /**
   * Sets flowline material.
   *
   * @param material material type (e.g., "Carbon Steel", "CRA", "Flexible")
   * @return this for chaining
   */
  public SubseaProductionSystem setFlowlineMaterial(String material) {
    this.flowlineMaterial = material;
    return this;
  }

  /**
   * Register a mechanical and installation basis for one canonical physical line edge.
   *
   * <p>
   * The edge identifier is resolved against the supplied {@link FieldNetworkTopology} when costs are estimated. This
   * keeps hydraulic topology and route design connected by stable identity without copying either model.
   * </p>
   *
   * @param edgeId canonical field edge identifier
   * @param design immutable route design basis
   * @return this for chaining
   */
  public SubseaProductionSystem setLineDesign(String edgeId, LineDesign design) {
    if (edgeId == null || edgeId.trim().isEmpty() || !edgeId.equals(edgeId.trim())) {
      throw new IllegalArgumentException("Line-design edge ID must be non-empty and trimmed");
    }
    if (design == null) {
      throw new IllegalArgumentException("Line design cannot be null");
    }
    lineDesigns.put(edgeId, design);
    return this;
  }

  /** Clear all route-specific line designs and restore the scalar legacy design basis. */
  public void clearLineDesigns() {
    lineDesigns.clear();
  }

  /**
   * Get an immutable view of route-specific line designs.
   *
   * @return line designs keyed by canonical field edge ID
   */
  public Map<String, LineDesign> getLineDesigns() {
    return Collections.unmodifiableMap(lineDesigns);
  }

  /**
   * Sets routed umbilical length.
   *
   * @param lengthKm umbilical length in km
   * @return this for chaining
   */
  public SubseaProductionSystem setUmbilicalLengthKm(double lengthKm) {
    this.umbilicalLengthKm = lengthKm;
    return this;
  }

  /**
   * Sets whether risers are included in the generated SURF system.
   *
   * @param includeRisers true to include production risers
   * @return this for chaining
   */
  public SubseaProductionSystem setIncludeRisers(boolean includeRisers) {
    this.includeRisers = includeRisers;
    return this;
  }

  /**
   * Sets whether generated risers are flexible risers.
   *
   * @param flexibleRiser true for flexible risers, false for rigid risers in the cost estimate
   * @return this for chaining
   */
  public SubseaProductionSystem setFlexibleRiser(boolean flexibleRiser) {
    this.flexibleRiser = flexibleRiser;
    return this;
  }

  /**
   * Sets number of production risers.
   *
   * @param productionRiserCount number of production risers
   * @return this for chaining
   */
  public SubseaProductionSystem setProductionRiserCount(int productionRiserCount) {
    this.productionRiserCount = Math.max(0, productionRiserCount);
    return this;
  }

  /**
   * Sets the host facility for tieback.
   *
   * @param host host facility
   * @return this for chaining
   */
  public SubseaProductionSystem setHostFacility(HostFacility host) {
    this.hostFacility = host;
    return this;
  }

  /**
   * Sets the reservoir fluid.
   *
   * @param fluid thermodynamic system
   * @return this for chaining
   */
  public SubseaProductionSystem setReservoirFluid(SystemInterface fluid) {
    this.reservoirFluid = fluid;
    return this;
  }

  /**
   * Sets the number of manifolds (for clustered architectures).
   *
   * @param count manifold count
   * @return this for chaining
   */
  public SubseaProductionSystem setManifoldCount(int count) {
    this.manifoldCount = count;
    return this;
  }

  // ============================================================================
  // BUILD METHODS
  // ============================================================================

  /**
   * Builds the subsea production system model.
   *
   * <p>
   * Creates the process equipment (wells, flowlines, manifolds) based on the configured architecture and parameters.
   * </p>
   *
   * @return this for chaining
   */
  public SubseaProductionSystem build() {
    validateConfiguration();

    subseaProcess = new ProcessSystem();
    wells = new ArrayList<>();
    trees = new ArrayList<>();
    jumpers = new ArrayList<>();
    manifolds = new ArrayList<>();
    plets = new ArrayList<>();
    plems = new ArrayList<>();
    umbilicals = new ArrayList<>();
    risers = new ArrayList<>();
    steelRisers = new ArrayList<>();
    subseaChokes = new ArrayList<>();
    flowlines = new ArrayList<>();

    switch (architecture) {
    case DIRECT_TIEBACK:
      buildDirectTieback();
      break;
    case MANIFOLD_CLUSTER:
      buildManifoldCluster();
      break;
    case DAISY_CHAIN:
      buildDaisyChain();
      break;
    case TEMPLATE:
      buildTemplate();
      break;
    }

    // Calculate umbilical length if not set
    if (umbilicalLengthKm <= 0) {
      umbilicalLengthKm = tiebackDistanceKm * 1.05; // 5% extra for routing
    }

    buildTerminations();
    buildControlsAndRisers();

    return this;
  }

  private void validateConfiguration() {
    if (reservoirFluid == null) {
      throw new IllegalStateException("Reservoir fluid must be set before building subsea system");
    }
    if (wellCount <= 0) {
      throw new IllegalStateException("Well count must be positive");
    }
    if (tiebackDistanceKm <= 0) {
      throw new IllegalStateException("Tieback distance must be positive");
    }
  }

  /**
   * Builds direct tieback architecture (wells to individual flowlines to host).
   */
  private void buildDirectTieback() {
    for (int i = 0; i < wellCount; i++) {
      String wellName = name + " Well " + (i + 1);

      // Create well stream
      SystemInterface wellFluid = reservoirFluid.clone();
      wellFluid.setTemperature(wellheadTemperatureC, "C");
      wellFluid.setPressure(wellheadPressureBara, "bara");

      Stream wellStream = new Stream(wellName + " stream", wellFluid);
      wellStream.setFlowRate(ratePerWellSm3d, "Sm3/day");

      // Create subsea well
      SubseaWell well = new SubseaWell(wellName, wellStream);
      configureTubing(well);
      wells.add(well);

      SubseaTree tree = createTree(wellName, well);

      // Create subsea choke
      ThrottlingValve choke = new ThrottlingValve(wellName + " choke", tree.getOutletStream());
      choke.setDeltaPressure(5.0, "bara"); // 5 bar choke dP
      subseaChokes.add(choke);

      SubseaJumper jumper = createJumper(wellName + " jumper", choke.getOutletStream());

      // Create flowline to host
      SimpleFlowLine flowline = new SimpleFlowLine(wellName + " flowline", jumper.getOutletStream());
      configureFlowline(flowline, tiebackDistanceKm);
      flowlines.add(flowline);

      // Add to process
      subseaProcess.add(wellStream);
      subseaProcess.add(well);
      subseaProcess.add(tree);
      subseaProcess.add(choke);
      subseaProcess.add(jumper);
      subseaProcess.add(flowline);
    }
  }

  /**
   * Builds manifold cluster architecture (wells to manifold to trunk flowline to host).
   */
  private void buildManifoldCluster() {
    // Calculate wells per manifold
    int wellsPerManifold = (int) Math.ceil((double) wellCount / manifoldCount);
    int wellIndex = 0;

    for (int m = 0; m < manifoldCount; m++) {
      SubseaManifold manifold = createManifold(name + " Manifold " + (m + 1), wellsPerManifold);
      manifolds.add(manifold);

      // Create wells for this manifold
      int wellsThisManifold = Math.min(wellsPerManifold, wellCount - wellIndex);
      for (int w = 0; w < wellsThisManifold; w++) {
        String wellName = name + " Well " + (wellIndex + 1);

        // Create well stream
        SystemInterface wellFluid = reservoirFluid.clone();
        wellFluid.setTemperature(wellheadTemperatureC, "C");
        wellFluid.setPressure(wellheadPressureBara, "bara");

        Stream wellStream = new Stream(wellName + " stream", wellFluid);
        wellStream.setFlowRate(ratePerWellSm3d, "Sm3/day");

        // Create subsea well
        SubseaWell well = new SubseaWell(wellName, wellStream);
        configureTubing(well);
        wells.add(well);

        SubseaTree tree = createTree(wellName, well);

        // Create subsea choke
        ThrottlingValve choke = new ThrottlingValve(wellName + " choke", tree.getOutletStream());
        choke.setDeltaPressure(5.0, "bara");
        subseaChokes.add(choke);

        SubseaJumper jumper = createJumper(wellName + " jumper", choke.getOutletStream());

        // Short infield line to manifold (typically 500m - 2km)
        double infieldLength = Math.min(2.0, tiebackDistanceKm * 0.1);
        SimpleFlowLine infieldLine = new SimpleFlowLine(wellName + " infield", jumper.getOutletStream());
        configureFlowline(infieldLine, infieldLength);

        manifold.addWellStream(infieldLine.getOutletStream(), wellName);

        subseaProcess.add(wellStream);
        subseaProcess.add(well);
        subseaProcess.add(tree);
        subseaProcess.add(choke);
        subseaProcess.add(jumper);
        subseaProcess.add(infieldLine);

        wellIndex++;
      }

      subseaProcess.add(manifold);

      // Create trunk flowline from manifold to host
      if (wellsThisManifold > 0) {
        String trunkName = name + " Trunk M" + (m + 1);
        SimpleFlowLine trunkLine = new SimpleFlowLine(trunkName, manifold.bindHeader(false));
        configureFlowline(trunkLine, tiebackDistanceKm);
        flowlines.add(trunkLine);
        subseaProcess.add(trunkLine);
      }
    }
  }

  /**
   * Builds daisy chain architecture (wells connected in series). The first well is farthest from the host, and each new
   * well is mixed into the line. The segments add up to the tieback distance.
   */
  private void buildDaisyChain() {
    double segmentLength = tiebackDistanceKm / wellCount;
    StreamInterface previousOutput = null;

    for (int i = 0; i < wellCount; i++) {
      String wellName = name + " Well " + (i + 1);

      // Create well stream
      SystemInterface wellFluid = reservoirFluid.clone();
      wellFluid.setTemperature(wellheadTemperatureC, "C");
      wellFluid.setPressure(wellheadPressureBara, "bara");

      Stream wellStream = new Stream(wellName + " stream", wellFluid);
      wellStream.setFlowRate(ratePerWellSm3d, "Sm3/day");

      // Create subsea well
      SubseaWell well = new SubseaWell(wellName, wellStream);
      configureTubing(well);
      wells.add(well);

      SubseaTree tree = createTree(wellName, well);

      // Create choke
      ThrottlingValve choke = new ThrottlingValve(wellName + " choke", tree.getOutletStream());
      choke.setDeltaPressure(5.0 + (i * 2.0), "bara");
      subseaChokes.add(choke);

      SubseaJumper jumper = createJumper(wellName + " jumper", choke.getOutletStream());

      subseaProcess.add(wellStream);
      subseaProcess.add(well);
      subseaProcess.add(tree);
      subseaProcess.add(choke);
      subseaProcess.add(jumper);

      StreamInterface lineInlet = jumper.getOutletStream();
      if (previousOutput != null) {
        Mixer tieIn = new Mixer(wellName + " tie-in");
        tieIn.addStream(previousOutput);
        tieIn.addStream(lineInlet);
        subseaProcess.add(tieIn);
        lineInlet = tieIn.getOutletStream();
      }
      boolean last = i == wellCount - 1;
      SimpleFlowLine segment = new SimpleFlowLine(last ? name + " trunk" : wellName + " segment", lineInlet);
      configureFlowline(segment, segmentLength);
      subseaProcess.add(segment);
      previousOutput = segment.getOutletStream();
      if (last) {
        flowlines.add(segment);
      }
    }
  }

  /**
   * Builds template architecture (multiple wells from single location).
   */
  private void buildTemplate() {
    // Similar to manifold cluster but with shared template infrastructure
    buildManifoldCluster(); // Simplified for now
  }

  /**
   * Configures tubing and well design metadata for a generated well.
   *
   * @param well generated subsea or dry-tree well to configure
   */
  private void configureTubing(SubseaWell well) {
    well.setWellLocationType(wellLocationType);
    well.setRigType(rigType);
    well.setCompletionType(completionType);
    well.setMeasuredDepth(wellDepthM);
    well.setProductionCasingDepth(wellDepthM);
    well.setWaterDepth(waterDepthM);
    well.setReservoirPressure(reservoirPressureBara);
    well.setReservoirTemperature(reservoirTemperatureC);
    well.setMaxWellheadPressure(Math.max(reservoirPressureBara, wellheadPressureBara));
    // The streams have wellhead conditions, so the tubing is only used for design and cost.
    well.setTubingCalculated(false);
    AdiabaticTwoPhasePipe tubing = well.getPipeline();
    tubing.setDiameter(tubingDiameterInches * 0.0254); // Convert to meters
    tubing.setLength(wellDepthM);
    tubing.setInletElevation(-wellDepthM);
    tubing.setOutletElevation(-waterDepthM);
  }

  /**
   * Configures a generated subsea flowline segment.
   *
   * @param flowline flowline equipment to configure
   * @param lengthKm routed flowline length in km
   */
  private void configureFlowline(SimpleFlowLine flowline, double lengthKm) {
    AdiabaticTwoPhasePipe pipe = flowline.getPipeline();
    pipe.setDiameter(flowlineDiameterInches * 0.0254); // Convert to meters
    pipe.setLength(lengthKm * 1000.0); // Convert to meters
    pipe.setInletElevation(-waterDepthM);
    pipe.setOutletElevation(-waterDepthM);
    flowline.configureHeatLoss(flowlineU, seabedTemperatureC);
  }

  /**
   * Creates the Christmas tree for a generated well.
   *
   * @param wellName generated well name used as the tree tag prefix
   * @param well well connected to the tree inlet
   * @return configured tree equipment
   */
  private SubseaTree createTree(String wellName, SubseaWell well) {
    SubseaTree tree = new SubseaTree(wellName + " XTree", well.getOutletStream());
    tree.setWaterDepth(wellLocationType == WellLocationType.SUBSEA_WET_TREE ? waterDepthM : 0.0);
    tree.setBoreSizeInches(tubingDiameterInches);
    tree.setPressureRating(selectTreePressureRating());
    tree.setChokeOpening(100.0);
    trees.add(tree);
    return tree;
  }

  /**
   * Selects a tree pressure-rating class from reservoir and wellhead pressures.
   *
   * @return pressure rating for generated trees
   */
  private SubseaTree.PressureRating selectTreePressureRating() {
    double pressurePsi = Math.max(reservoirPressureBara, wellheadPressureBara) * 14.5038;
    if (pressurePsi <= 5000.0) {
      return SubseaTree.PressureRating.PR5000;
    } else if (pressurePsi <= 10000.0) {
      return SubseaTree.PressureRating.PR10000;
    } else if (pressurePsi <= 15000.0) {
      return SubseaTree.PressureRating.PR15000;
    }
    return SubseaTree.PressureRating.PR20000;
  }

  /**
   * Creates a standard rigid M-shape jumper between a tree/choke and downstream equipment.
   *
   * @param jumperName generated jumper name
   * @param inletStream stream entering the jumper
   * @return configured jumper equipment
   */
  private SubseaJumper createJumper(String jumperName, StreamInterface inletStream) {
    SubseaJumper jumper = SubseaJumper.createRigidMShape(jumperName, inletStream, 30.0);
    jumper.setWaterDepth(waterDepthM);
    jumper.setNominalBoreInches(Math.max(4.0, tubingDiameterInches));
    jumper.setDesignPressure(Math.max(reservoirPressureBara, wellheadPressureBara));
    jumper.setDesignTemperature(reservoirTemperatureC);
    jumpers.add(jumper);
    return jumper;
  }

  /**
   * Creates a production manifold for clustered wells.
   *
   * @param manifoldName generated manifold name
   * @param slotCount number of production slots
   * @return configured manifold equipment
   */
  private SubseaManifold createManifold(String manifoldName, int slotCount) {
    int slots = Math.max(1, slotCount);
    SubseaManifold manifold = new SubseaManifold(manifoldName, slots);
    manifold.setWaterDepth(waterDepthM);
    manifold.setDesignPressure(Math.max(reservoirPressureBara, wellheadPressureBara));
    manifold.setDesignTemperature(reservoirTemperatureC);
    manifold.setProductionHeaderSizeInches(flowlineDiameterInches);
    manifold.setBranchSizeInches(Math.max(4.0, tubingDiameterInches));
    manifold.setHasTestHeader(true);
    return manifold;
  }

  /**
   * Adds pipeline end terminations and a host-side PLEM for generated export flowlines.
   */
  private void buildTerminations() {
    if (wellLocationType != WellLocationType.SUBSEA_WET_TREE || flowlines.isEmpty()) {
      return;
    }

    List<StreamInterface> terminationOutlets = new ArrayList<StreamInterface>();
    for (int i = 0; i < flowlines.size(); i++) {
      StreamInterface inlet = flowlines.get(i).getOutletStream();
      if (inlet == null) {
        continue;
      }
      PLET plet = new PLET(name + " PLET " + (i + 1), inlet);
      configurePlet(plet);
      plets.add(plet);
      terminationOutlets.add(plet.getOutletStream());
      subseaProcess.add(plet);
    }

    if (!terminationOutlets.isEmpty()) {
      PLEM plem = new PLEM(name + " Export PLEM", Math.max(1, terminationOutlets.size()));
      configurePlem(plem, terminationOutlets.size());
      for (StreamInterface outlet : terminationOutlets) {
        plem.addInletStream(outlet);
      }
      plems.add(plem);
      subseaProcess.add(plem);
    }
  }

  /**
   * Configures a generated PLET.
   *
   * @param plet pipeline end termination to configure
   */
  private void configurePlet(PLET plet) {
    plet.setWaterDepth(waterDepthM);
    plet.setDesignPressure(Math.max(reservoirPressureBara, wellheadPressureBara));
    plet.setDesignTemperature(reservoirTemperatureC);
    plet.setNominalBoreInches(flowlineDiameterInches);
    plet.setHasIsolationValve(true);
    plet.setHasPiggingFacility(true);
    plet.setHasFutureTieIn(true);
  }

  /**
   * Configures a generated PLEM.
   *
   * @param plem pipeline end manifold to configure
   * @param slotCount number of connected slots
   */
  private void configurePlem(PLEM plem, int slotCount) {
    plem.setWaterDepth(waterDepthM);
    plem.setDesignPressure(Math.max(reservoirPressureBara, wellheadPressureBara));
    plem.setDesignTemperature(reservoirTemperatureC);
    plem.setNumberOfSlots(Math.max(1, slotCount));
    plem.setConfigurationType(slotCount > 1 ? PLEM.ConfigurationType.COMMINGLING : PLEM.ConfigurationType.THROUGH_FLOW);
    plem.setHeaderSizeInches(flowlineDiameterInches);
    plem.setBranchSizeInches(Math.max(4.0, tubingDiameterInches));
    plem.setBranchIsolationValves(true);
    plem.setHeaderIsolationValves(true);
  }

  /**
   * Adds typical wet-tree controls umbilical and production risers to the generated system.
   */
  private void buildControlsAndRisers() {
    if (wellLocationType != WellLocationType.SUBSEA_WET_TREE) {
      return;
    }

    Umbilical umbilical = new Umbilical(name + " Control Umbilical");
    umbilical.setLength(umbilicalLengthKm * 1000.0);
    umbilical.setWaterDepth(waterDepthM);
    umbilical.addHydraulicLine("Tree controls", 12.7, Math.max(345.0, wellheadPressureBara));
    umbilical.addHydraulicLine("Manifold controls", 12.7, Math.max(345.0, wellheadPressureBara));
    umbilical.addChemicalLine("MEG", 25.4, Math.max(345.0, wellheadPressureBara));
    umbilical.addChemicalLine("Scale inhibitor", 12.7, Math.max(345.0, wellheadPressureBara));
    umbilical.addElectricalCable("Power and signal", 4, 3000.0);
    umbilical.addFiberOptic("Controls fiber", 12);
    umbilicals.add(umbilical);
    subseaProcess.add(umbilical);

    if (hasRisers()) {
      int riserCount = Math.max(1, productionRiserCount);
      double diameter = riserDiameterInches > 0 ? riserDiameterInches : flowlineDiameterInches;
      StreamInterface riserInlet = getRiserInletStream();
      if (riserInlet == null) {
        return;
      }
      StreamInterface commonInlet = riserInlet;
      Splitter riserSplit = null;
      if (riserCount > 1) {
        riserSplit = new Splitter(name + " Riser Split", commonInlet, riserCount);
        double[] shares = new double[riserCount];
        java.util.Arrays.fill(shares, 1.0 / riserCount);
        riserSplit.setSplitFactors(shares);
        subseaProcess.add(riserSplit);
      }
      for (int i = 0; i < riserCount; i++) {
        riserInlet = riserSplit == null ? commonInlet : riserSplit.getSplitStream(i);
        if (flexibleRiser) {
          FlexiblePipe riser = FlexiblePipe.createDynamicRiser(name + " Flexible Riser " + (i + 1), riserInlet,
              FlexiblePipe.RiserConfiguration.LAZY_WAVE);
          riser.setInnerDiameterInches(diameter);
          riser.setLength(waterDepthM * 1.5);
          riser.setWaterDepth(waterDepthM);
          riser.setDesignPressure(Math.max(reservoirPressureBara, wellheadPressureBara));
          riser.setDesignTemperature(reservoirTemperatureC);
          risers.add(riser);
          subseaProcess.add(riser);
        } else {
          SimpleFlowLine steelRiser = new SimpleFlowLine(name + " Steel Riser " + (i + 1), riserInlet);
          configureSteelRiser(steelRiser, waterDepthM * 1.1, diameter);
          steelRisers.add(steelRiser);
          subseaProcess.add(steelRiser);
        }
      }
    }
  }

  /**
   * Tells whether the system has risers.
   *
   * @return true when risers are included and there is a water depth to rise through
   */
  private boolean hasRisers() {
    return includeRisers && waterDepthM > 0.0;
  }

  /**
   * Gets the outlet stream feeding generated risers.
   *
   * @return stream downstream of PLEM, PLET or final flowline
   */
  private StreamInterface getRiserInletStream() {
    if (plets.size() == 1) {
      return plets.get(0).getOutletStream();
    }
    if (!plems.isEmpty()) {
      return plems.get(plems.size() - 1).getOutletStream();
    }
    return flowlines.isEmpty() ? null : flowlines.get(flowlines.size() - 1).getOutletStream();
  }

  /**
   * Configures a generated steel riser represented by a vertical SimpleFlowLine.
   *
   * @param steelRiser steel riser flowline equipment
   * @param lengthM riser length in m
   * @param diameterInches riser inner diameter in inches
   */
  private void configureSteelRiser(SimpleFlowLine steelRiser, double lengthM, double diameterInches) {
    AdiabaticTwoPhasePipe pipe = steelRiser.getPipeline();
    pipe.setDiameter(diameterInches * 0.0254);
    pipe.setLength(lengthM);
    pipe.setInletElevation(-waterDepthM);
    pipe.setOutletElevation(0.0);
  }

  // ============================================================================
  // EXECUTION METHODS
  // ============================================================================

  /**
   * Runs the subsea production system simulation.
   */
  public void run() {
    if (subseaProcess == null) {
      build();
    }

    runProcess(() -> subseaProcess.run());
    hasRun = true;

    // Build result
    result = new SubseaSystemResult(name);
    extractResults();
  }

  /**
   * Runs the subsea system with a specific calculation ID.
   *
   * @param id calculation identifier
   */
  public void run(UUID id) {
    if (subseaProcess == null) {
      build();
    }

    runProcess(() -> subseaProcess.run(id));
    hasRun = true;

    result = new SubseaSystemResult(name);
    extractResults();
  }

  /**
   * Runs the process and explains a failure.
   *
   * @param calculation process run
   * @throws IllegalStateException when a unit fails or a line has too little pressure for the flow
   */
  private void runProcess(Runnable calculation) {
    try {
      calculation.run();
    } catch (RuntimeException ex) {
      Throwable cause = ex;
      while (cause.getCause() != null) {
        cause = cause.getCause();
      }
      throw new IllegalStateException(ex.getMessage() + " (" + cause.getMessage()
          + "). For a flowline or riser this normally means that the pressure is too low for the flow. "
          + "Use a larger flowline, a higher wellhead pressure or a lower rate", ex);
    }
    requireArrivalPressure();
  }

  /**
   * Stops when a line has too little pressure for the flow.
   *
   * @throws IllegalStateException when a line ends below atmospheric pressure
   */
  private void requireArrivalPressure() {
    for (SimpleFlowLine line : flowlines) {
      double pressure = line.getOutletStream().getPressure("bara");
      if (!(pressure > 1.01325)) {
        throw new IllegalStateException("The pressure is too low for the flow in " + line.getName()
            + ". Use a larger flowline, a higher wellhead pressure or a lower rate");
      }
    }
  }

  /** Collects arrival conditions, rates and cost after a run. */
  private void extractResults() {
    // Extract arrival conditions from last flowline
    if (!flowlines.isEmpty()) {
      SimpleFlowLine lastFlowline = flowlines.get(flowlines.size() - 1);
      StreamInterface outlet = lastFlowline.getOutletStream();
      if (outlet != null && outlet.getFluid() != null) {
        result.arrivalPressureBara = outlet.getPressure("bara");
        result.arrivalTemperatureC = outlet.getTemperature("C");
      }
      result.arrivalFlowrateSm3d = 0.0;
      for (SimpleFlowLine line : flowlines) {
        result.arrivalFlowrateSm3d += line.getOutletStream().getFluid().getFlowRate("Sm3/day");
      }
    }

    // Extract total flow rate
    result.totalProductionSm3d = 0;
    for (SubseaWell well : wells) {
      StreamInterface outlet = well.getOutletStream();
      if (outlet != null && outlet.getFluid() != null) {
        result.totalProductionSm3d += outlet.getFluid().getFlowRate("Sm3/day");
      }
    }

    if (!flowlines.isEmpty()
        && Math.abs(result.arrivalFlowrateSm3d - result.totalProductionSm3d) > 1.0e-3 * result.totalProductionSm3d) {
      throw new IllegalStateException("The flow to the host (" + result.arrivalFlowrateSm3d
          + " Sm3/day) is not the flow from the wells (" + result.totalProductionSm3d + " Sm3/day)");
    }

    // Calculate pressure drops
    if (!wells.isEmpty() && !flowlines.isEmpty()) {
      double wellheadP = wells.get(0).getOutletStream() != null ? wells.get(0).getOutletStream().getPressure("bara")
          : wellheadPressureBara;
      result.totalPressureDropBara = wellheadP - result.arrivalPressureBara;
    }

    // Run tieback cost estimation
    estimateTiebackCosts();

    // Set configuration parameters in result
    result.waterDepthM = waterDepthM;
    result.tiebackDistanceKm = tiebackDistanceKm;
    result.wellCount = wellCount;
    result.flowlineDiameterInches = flowlineDiameterInches;
    result.architecture = architecture;
  }

  /**
   * Estimates reservoir, well and SURF CAPEX for the generated field-development concept.
   */
  private void estimateTiebackCosts() {
    result.wellLocationType = wellLocationType;
    result.reservoirCostMusd = estimateReservoirDevelopmentCostMusd();
    result.wellCostMusd = estimateWellCostsMusd();

    if (wellLocationType != WellLocationType.SUBSEA_WET_TREE) {
      result.subseaTreeCostMusd = 0.0;
      result.manifoldCostMusd = 0.0;
      result.jumperAndPletCostMusd = 0.0;
      result.pipelineCostMusd = 0.0;
      result.umbilicalCostMusd = 0.0;
      result.riserCostMusd = 0.0;
      result.controlSystemCostMusd = 0.0;
      result.totalSubseaCapexMusd = 0.0;
      result.totalDevelopmentCapexMusd = result.reservoirCostMusd + result.wellCostMusd;
      result.surfDetailedEstimateResult = null;
      return;
    }

    surfCostEstimator = createSurfCostEstimator();
    surfCostEstimator.calculate();
    result.surfDetailedEstimateResult = surfCostEstimator.getDetailedEstimateResult();

    result.subseaTreeCostMusd = sumSurfLineItemsMusd("Christmas Trees");
    result.manifoldCostMusd = sumSurfLineItemsMusd("Manifold") + sumSurfLineItemsMusd("PLEMs");
    result.jumperAndPletCostMusd = sumSurfLineItemsMusd("Jumpers") + sumSurfLineItemsMusd("PLETs");
    result.pipelineCostMusd = surfCostEstimator.getFlowlineCostUSD() / 1.0e6;
    result.umbilicalCostMusd = surfCostEstimator.getUmbilicalCostUSD() / 1.0e6;
    result.riserCostMusd = surfCostEstimator.getRiserCostUSD() / 1.0e6;
    result.controlSystemCostMusd = 0.0;
    result.totalSubseaCapexMusd = surfCostEstimator.getTotalSURFCostUSD() / 1.0e6;
    result.totalDevelopmentCapexMusd = result.reservoirCostMusd + result.wellCostMusd + result.totalSubseaCapexMusd;
  }

  /**
   * Creates and configures the integrated SURF cost estimator from system settings.
   *
   * @return configured SURF cost estimator
   */
  private SURFCostEstimator createSurfCostEstimator() {
    SURFCostEstimator surf = new SURFCostEstimator(wellCount, waterDepthM, costRegion);
    surf.setNumberOfWells(wellCount);
    surf.setWaterDepthM(waterDepthM);
    surf.setRegion(costRegion);
    surf.setTreePressureRatingPsi(selectTreePressureRating().getPsi());
    surf.setTreeBoreSizeInches(Math.max(5.0, tubingDiameterInches));
    surf.setHorizontalTrees(true);
    surf.setDualBoreTrees(false);
    int pricedManifoldCount = architecture == SubseaArchitecture.DIRECT_TIEBACK ? 0
        : manifolds.isEmpty() ? Math.max(0, manifoldCount) : manifolds.size();
    int slotsPerManifold = pricedManifoldCount == 0 ? 1
        : Math.max(1, (int) Math.ceil((double) wellCount / pricedManifoldCount));
    surf.setNumberOfManifolds(pricedManifoldCount);
    surf.setManifoldSlots(slotsPerManifold);
    surf.setManifoldWeightTonnes(Math.max(80.0, 80.0 + 10.0 * slotsPerManifold));
    surf.setManifoldHasTestHeader(true);
    surf.setNumberOfPLETs(plets.isEmpty() ? Math.max(2, manifoldCount * 2) : plets.size());
    surf.setNumberOfPLEMs(plems.size());
    surf.setPlemHeaderSizeInches(flowlineDiameterInches);
    surf.setNumberOfJumpers(jumpers.size() > 0 ? jumpers.size() : wellCount);
    surf.setJumperLengthM(30.0);
    surf.setJumperDiameterInches(Math.max(4.0, tubingDiameterInches));
    surf.setRigidJumpers(true);
    surf.setUmbilicalLengthKm(umbilicalLengthKm);
    surf.setUmbilicalHydraulicLines(Math.max(4, wellCount * 2));
    surf.setUmbilicalChemicalLines(2);
    surf.setUmbilicalElectricalCables(2);
    surf.setUmbilicalDynamic(includeRisers);
    surf.setIncludeRisers(hasRisers());
    surf.setFlexibleRiser(flexibleRiser);
    surf.setNumberOfProductionRisers(Math.max(1, productionRiserCount));
    surf.setRiserDiameterInches(riserDiameterInches > 0 ? riserDiameterInches : flowlineDiameterInches);
    surf.setRiserLengthM(waterDepthM * 1.5);
    surf.setRiserHasBuoyancy(flexibleRiser);
    surf.setInfieldFlowlineLengthKm(getInfieldFlowlineLengthKm());
    surf.setInfieldFlowlineDiameterInches(flowlineDiameterInches);
    surf.setInfieldFlowlineFlexible("Flexible".equalsIgnoreCase(flowlineMaterial));
    surf.setExportPipelineLengthKm(getExportLineLengthKm());
    surf.setExportPipelineDiameterInches(flowlineDiameterInches);
    surf.setPipelineWallThicknessMm(flowlineWallThicknessMm);
    surf.setPipelineDesignPressureBar(Math.max(reservoirPressureBara, wellheadPressureBara));
    return surf;
  }

  /**
   * Create a SURF design basis from the same typed topology used for field hydraulics.
   *
   * <p>
   * The returned object aggregates geometry and equipment counts only. It does not copy, rebuild or solve the field
   * network, and external process-equipment bindings remain owned by the source topology.
   * </p>
   *
   * @param topology canonical field topology
   * @return immutable topology-derived design basis
   */
  public FieldNetworkSurfDesignBasis createSurfDesignBasis(FieldNetworkTopology topology) {
    return FieldNetworkSurfDesignBasis.fromTopology(topology);
  }

  /**
   * Estimate SURF CAPEX from exact equipment identities and line geometry in a canonical field topology.
   *
   * <p>
   * This method routes the topology-derived basis into the existing {@link SURFCostEstimator}. Hydraulic results and
   * topology remain owned by {@code FieldNetworkTopology}; this method neither creates a second network nor claims that
   * the Class 4 screening estimate is detailed design or vendor qualification. Umbilical configuration, material, wall
   * thickness and regional assumptions remain the explicitly configured values on this system.
   * </p>
   *
   * @param topology canonical field topology
   * @return detailed screening estimate with material take-off and basis metadata
   */
  public CostEstimateResult estimateSurfCosts(FieldNetworkTopology topology) {
    FieldNetworkSurfDesignBasis basis = createSurfDesignBasis(topology);
    validateLineDesigns(basis);
    SURFCostEstimator estimator = createSurfCostEstimator(basis);
    estimator.calculate();
    CostEstimateResult estimate = estimator.getDetailedEstimateResult();
    if (lineDesigns.isEmpty()) {
      estimate.addQualityFlag("Canonical physical line edges are priced separately using exact topology length and "
          + "hydraulic diameter as the nominal Class 4 cost diameter. Parallel manifold/template units still share "
          + "one representative slot/weight basis; detailed OD/wall-thickness design remains required.");
    } else {
      estimate.addQualityFlag("Configured canonical line edges use route-specific OD, wall, material, installation and "
          + "insulation inputs with existing pipeline mechanical screening. Unconfigured edges retain the nominal "
          + "hydraulic-diameter Class 4 basis. This is not current-edition DNV qualification or AFC design.");
    }
    return estimate;
  }

  /**
   * Apply route-specific steady thermal designs to their exact canonical hydraulic edges.
   *
   * <p>
   * Uniform line-design data never replaces an existing route-dependent U-value or ambient-temperature profile. This
   * method leaves hydraulic-model selection unchanged, so Darcy-Weisbach, Beggs-Brill and two-fluid edges can share the
   * same topology and thermal design basis.
   * </p>
   *
   * @param topology canonical field topology owning the hydraulic network
   * @return number of edges configured for thermal hydraulics
   */
  public int applyLineThermalDesigns(FieldNetworkTopology topology) {
    FieldNetworkSurfDesignBasis basis = createSurfDesignBasis(topology);
    validateLineDesigns(basis);
    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    Map<String, Double> resolvedUValues = new LinkedHashMap<String, Double>();
    for (Map.Entry<String, LineDesign> entry : lineDesigns.entrySet()) {
      LineDesign design = entry.getValue();
      if (!design.hasThermalHydraulicConfiguration()) {
        continue;
      }
      LoopedPipeNetwork.NetworkPipe pipe = network.getPipe(entry.getKey());
      if (pipe.getHeatTransferProfileWm2K() != null || pipe.getAmbientTemperatureProfileK() != null) {
        throw new IllegalStateException("Line thermal design for edge '" + entry.getKey()
            + "' cannot replace an existing route-dependent heat-transfer or ambient-temperature profile");
      }
      if (design.hasHeatTransferProfile()) {
        validateLineThermalProfileLength(entry.getKey(), pipe, design.getHeatTransferProfileDistanceM(),
            "heat-transfer");
      } else {
        resolvedUValues.put(entry.getKey(), design.resolveOverallHeatTransferCoefficientWm2K());
      }
      if (design.hasAmbientTemperatureProfile()) {
        validateLineThermalProfileLength(entry.getKey(), pipe, design.getAmbientTemperatureProfileDistanceM(),
            "ambient-temperature");
      }
    }

    int configuredEdges = 0;
    for (Map.Entry<String, LineDesign> entry : lineDesigns.entrySet()) {
      LineDesign design = entry.getValue();
      if (!design.hasThermalHydraulicConfiguration()) {
        continue;
      }
      LoopedPipeNetwork.NetworkPipe pipe = network.getPipe(entry.getKey());
      if (!design.isFlexible()) {
        pipe.setWallThickness(design.resolveWallThicknessMm() / 1000.0);
      }
      if (design.hasHeatTransferProfile()) {
        pipe.setHeatTransferProfile(design.getHeatTransferProfileDistanceM(), design.getHeatTransferProfileWm2K());
      } else {
        pipe.setOverallHeatTransferCoeff(resolvedUValues.get(entry.getKey()));
      }
      if (design.hasAmbientTemperatureProfile()) {
        pipe.setAmbientTemperatureProfile(design.getAmbientTemperatureProfileDistanceM(),
            toKelvinProfile(design.getAmbientTemperatureProfileC()));
      } else {
        pipe.setAmbientTemperature(design.getAmbientTemperatureC() + 273.15);
      }
      configuredEdges++;
    }
    if (configuredEdges > 0) {
      network.setThermalHydraulicsEnabled(true);
    }
    return configuredEdges;
  }

  /** Validate that a line-design profile binds to the complete exact hydraulic edge. */
  private void validateLineThermalProfileLength(String edgeId, LoopedPipeNetwork.NetworkPipe pipe, double[] distanceM,
      String profileName) {
    double tolerance = Math.max(1.0e-8, pipe.getLength() * 1.0e-9);
    if (Math.abs(distanceM[distanceM.length - 1] - pipe.getLength()) > tolerance) {
      throw new IllegalArgumentException("Line-design " + profileName + " profile for edge '" + edgeId
          + "' must end at the exact pipe length " + pipe.getLength() + " m");
    }
  }

  /** Convert an immutable design profile from degrees Celsius to kelvin. */
  private double[] toKelvinProfile(double[] temperatureC) {
    double[] temperatureK = temperatureC.clone();
    for (int index = 0; index < temperatureK.length; index++) {
      temperatureK[index] += 273.15;
    }
    return temperatureK;
  }

  /**
   * Create edge-specific minimum outlet-temperature constraints from the registered line designs.
   *
   * @param topology canonical field topology used to validate route identity
   * @param hard true for hard constraints
   * @return immutable constraints in line-design insertion order
   */
  public List<NetworkConstraint> createMinimumOutletTemperatureConstraints(FieldNetworkTopology topology,
      boolean hard) {
    FieldNetworkSurfDesignBasis basis = createSurfDesignBasis(topology);
    validateLineDesigns(basis);
    List<NetworkConstraint> constraints = new ArrayList<NetworkConstraint>();
    for (Map.Entry<String, LineDesign> entry : lineDesigns.entrySet()) {
      if (entry.getValue().hasMinimumOutletTemperature()) {
        constraints.add(NetworkConstraints.edgeMinimumOutletTemperature(entry.getKey(),
            entry.getValue().getMinimumOutletTemperatureC(), hard));
      }
    }
    return Collections.unmodifiableList(constraints);
  }

  /**
   * Create one exact discrete design selector for a canonical rigid SURF line.
   *
   * <p>
   * Each candidate is a complete {@link LineDesign}. Selecting it transactionally updates the existing canonical
   * hydraulic edge inside diameter, explicit wall thickness, optional uniform thermal inputs, and this system's
   * route-design map. Material, installation, insulation, DNV-ST-F101, and DNV-RP-F109 data therefore remain attached
   * to the same edge identity used by hydraulics and cost estimation. Hydraulic model selection is not changed.
   * </p>
   *
   * <p>
   * Candidate values exposed to {@link neqsim.process.equipment.network.NetworkOptimizer} are zero-based integer
   * indices in list order. All candidates must use explicit rigid-pipe walls and provide a consistent set of thermal
   * and screening contracts. Flexible-pipe alternatives remain vendor-specific and are deliberately excluded.
   * </p>
   *
   * @param topology canonical topology owning the mutable hydraulic edge
   * @param edgeId canonical physical line edge ID
   * @param candidates complete line designs in deterministic enumeration order
   * @param initialIndex candidate applied before the variable is returned
   * @return custom discrete decision variable for the existing network optimizer
   */
  public NetworkDecisionVariable createLineDesignDecisionVariable(final FieldNetworkTopology topology,
      final String edgeId, List<LineDesign> candidates, int initialIndex) {
    if (topology == null) {
      throw new IllegalArgumentException("Field network topology cannot be null");
    }
    if (edgeId == null || edgeId.trim().isEmpty() || !edgeId.equals(edgeId.trim())) {
      throw new IllegalArgumentException("Line-design edge ID must be non-empty and trimmed");
    }
    if (candidates == null || candidates.size() < 2) {
      throw new IllegalArgumentException("At least two line-design candidates are required");
    }
    if (initialIndex < 0 || initialIndex >= candidates.size()) {
      throw new IllegalArgumentException("Initial line-design candidate index is outside the candidate list");
    }

    FieldNetworkSurfDesignBasis basis = createSurfDesignBasis(topology);
    boolean physicalLine = false;
    for (FieldNetworkSurfDesignBasis.LineSegment segment : basis.getLineSegments()) {
      if (edgeId.equals(segment.getId())) {
        physicalLine = true;
        break;
      }
    }
    if (!physicalLine) {
      throw new IllegalArgumentException("Line-design alternatives require a canonical physical SURF edge");
    }

    final List<LineDesign> options = Collections.unmodifiableList(new ArrayList<LineDesign>(candidates));
    validateLineDesignCandidates(topology, edgeId, options);
    final int[] selectedIndex = new int[] {initialIndex};
    applyLineDesignCandidate(topology, edgeId, options.get(initialIndex));

    double[] indices = new double[options.size()];
    for (int index = 0; index < indices.length; index++) {
      indices[index] = index;
    }
    return NetworkDecisionVariable.customDiscrete("edge." + edgeId + ".lineDesign", "candidate-index", indices,
        new NetworkDecisionVariable.Getter() {
          private static final long serialVersionUID = 1000L;

          @Override
          public double get(LoopedPipeNetwork network) {
            requireCanonicalNetwork(topology, network);
            return selectedIndex[0];
          }
        }, new NetworkDecisionVariable.Setter() {
          private static final long serialVersionUID = 1000L;

          @Override
          public void set(LoopedPipeNetwork network, double value) {
            requireCanonicalNetwork(topology, network);
            int candidateIndex = (int) Math.rint(value);
            if (candidateIndex < 0 || candidateIndex >= options.size() || Math.abs(value - candidateIndex) > 1.0e-12) {
              throw new IllegalArgumentException("Line-design selection must be a declared integer candidate index");
            }
            applyLineDesignCandidate(topology, edgeId, options.get(candidateIndex));
            selectedIndex[0] = candidateIndex;
          }
        });
  }

  /**
   * Create fail-closed structural and stability constraints for currently selected line designs.
   *
   * <p>
   * The callbacks read the line design selected immediately before each optimizer solve. A blocked/failed calculation,
   * missing value, non-finite governing utilization, or utilization above one is a constraint violation. Passing a
   * screening constraint does not convert the result into engineering approval or code conformity.
   * </p>
   *
   * @param topology canonical topology optimized by the owning network optimizer
   * @param hard true to reject a candidate when a screening calculation is blocked or fails
   * @return immutable constraints in line-design insertion order, ST-F101 before F109 for each edge
   */
  public List<NetworkConstraint> createLineDesignScreeningConstraints(final FieldNetworkTopology topology,
      boolean hard) {
    FieldNetworkSurfDesignBasis basis = createSurfDesignBasis(topology);
    validateLineDesigns(basis);
    List<NetworkConstraint> constraints = new ArrayList<NetworkConstraint>();
    for (Map.Entry<String, LineDesign> entry : lineDesigns.entrySet()) {
      final String edgeId = entry.getKey();
      if (entry.getValue().hasDnvStF101Input()) {
        constraints.add(NetworkConstraints.custom("edge." + edgeId + ".dnvStF101Utilization", hard, 1.0, "utilization",
            new NetworkConstraints.ResidualEvaluator() {
              private static final long serialVersionUID = 1000L;

              @Override
              public double evaluate(LoopedPipeNetwork network) {
                requireCanonicalNetwork(topology, network);
                return dnvStF101Violation(edgeId);
              }
            }));
      }
      if (entry.getValue().hasOnBottomStabilityInput()) {
        constraints.add(NetworkConstraints.custom("edge." + edgeId + ".dnvRpF109Utilization", hard, 1.0, "utilization",
            new NetworkConstraints.ResidualEvaluator() {
              private static final long serialVersionUID = 1000L;

              @Override
              public double evaluate(LoopedPipeNetwork network) {
                requireCanonicalNetwork(topology, network);
                return dnvRpF109Violation(edgeId);
              }
            }));
      }
    }
    return Collections.unmodifiableList(constraints);
  }

  /**
   * Evaluate configured DNV-ST-F101 limit-state inputs by canonical route identity.
   *
   * <p>
   * The method reuses the existing fail-closed engineering kernel through each {@link LineDesign}. It validates every
   * registered route and rigid-pipe inside diameter against the same topology used for hydraulics before calculation.
   * It does not infer missing project load cases, material factors, standard editions, or fabrication data.
   * </p>
   *
   * @param topology canonical field topology owning the route identities
   * @return immutable fail-closed calculation results keyed by canonical edge ID
   */
  public Map<String, EngineeringCalculationResult<DnvStF101PipelineAssessment>> assessDnvStF101LineDesigns(
      FieldNetworkTopology topology) {
    FieldNetworkSurfDesignBasis basis = createSurfDesignBasis(topology);
    validateLineDesigns(basis);
    Map<String, EngineeringCalculationResult<DnvStF101PipelineAssessment>> assessments = new LinkedHashMap<String, EngineeringCalculationResult<DnvStF101PipelineAssessment>>();
    for (Map.Entry<String, LineDesign> entry : lineDesigns.entrySet()) {
      if (entry.getValue().hasDnvStF101Input()) {
        String standardBasis = entry.getValue().getDnvStF101Input().getEdition() == null ? ""
            : entry.getValue().getDnvStF101Input().getEdition().getDisplayName();
        assessments.put(entry.getKey(),
            entry.getValue().screenDnvStF101(screeningContext(entry.getKey(), standardBasis)));
      }
    }
    return Collections.unmodifiableMap(assessments);
  }

  /**
   * Evaluate configured DNV-RP-F109 on-bottom-stability inputs by canonical route identity.
   *
   * <p>
   * Environmental, hydrodynamic, soil, displacement-response, and safety-factor data remain project-controlled design
   * inputs on the line design. They are not stored in or inferred from the hydraulic topology.
   * </p>
   *
   * @param topology canonical field topology owning the route identities
   * @return immutable fail-closed calculation results keyed by canonical edge ID
   */
  public Map<String, EngineeringCalculationResult<DnvRpF109OnBottomStabilityAssessment>> assessOnBottomStabilityLineDesigns(
      FieldNetworkTopology topology) {
    FieldNetworkSurfDesignBasis basis = createSurfDesignBasis(topology);
    validateLineDesigns(basis);
    Map<String, EngineeringCalculationResult<DnvRpF109OnBottomStabilityAssessment>> assessments = new LinkedHashMap<String, EngineeringCalculationResult<DnvRpF109OnBottomStabilityAssessment>>();
    for (Map.Entry<String, LineDesign> entry : lineDesigns.entrySet()) {
      if (entry.getValue().hasOnBottomStabilityInput()) {
        String standardBasis = entry.getValue().getOnBottomStabilityInput().getEdition() == null ? ""
            : entry.getValue().getOnBottomStabilityInput().getEdition().getDisplayName();
        assessments.put(entry.getKey(),
            entry.getValue().screenOnBottomStability(screeningContext(entry.getKey(), standardBasis)));
      }
    }
    return Collections.unmodifiableMap(assessments);
  }

  /**
   * Create traceable calculation context from a canonical edge and explicit standard basis.
   *
   * @param edgeId canonical route identity
   * @param standardBasis explicit standard-edition label, or empty when missing
   * @return immutable engineering-calculation context
   */
  private EngineeringCalculationContext screeningContext(String edgeId, String standardBasis) {
    return EngineeringCalculationContext.builder().designCaseId(edgeId).addStandardReference(standardBasis)
        .attribute("canonicalEdgeId", edgeId).build();
  }

  /** Validate a deterministic set of rigid line-design alternatives before any state change. */
  private void validateLineDesignCandidates(FieldNetworkTopology topology, String edgeId, List<LineDesign> candidates) {
    LineDesign reference = candidates.get(0);
    if (reference == null) {
      throw new IllegalArgumentException("Line-design candidates cannot contain null");
    }
    boolean thermalConfigured = reference.hasThermalHydraulicConfiguration();
    boolean minimumTemperatureConfigured = reference.hasMinimumOutletTemperature();
    boolean dnvStF101Configured = reference.hasDnvStF101Input();
    boolean stabilityConfigured = reference.hasOnBottomStabilityInput();
    double minimumTemperatureC = reference.getMinimumOutletTemperatureC();
    for (LineDesign candidate : candidates) {
      if (candidate == null) {
        throw new IllegalArgumentException("Line-design candidates cannot contain null");
      }
      if (candidate.isFlexible()) {
        throw new IllegalArgumentException(
            "Discrete canonical line-design selection currently requires rigid-pipe alternatives");
      }
      if (!(candidate.getWallThicknessMm() > 0.0)) {
        throw new IllegalArgumentException(
            "Discrete line-design alternatives require explicit wall thickness; screening wall defaults cannot define hydraulic ID");
      }
      double insideDiameterM = candidate.getResolvedInnerDiameterM();
      if (!(insideDiameterM > 0.0) || !Double.isFinite(insideDiameterM)) {
        throw new IllegalArgumentException("Line-design candidate must resolve to a finite positive inside diameter");
      }
      LoopedPipeNetwork.NetworkPipe candidatePipe = topology.getHydraulicNetwork().getPipe(edgeId);
      if (candidate.hasHeatTransferProfile()) {
        validateLineThermalProfileLength(edgeId, candidatePipe, candidate.getHeatTransferProfileDistanceM(),
            "heat-transfer");
      }
      if (candidate.hasAmbientTemperatureProfile()) {
        validateLineThermalProfileLength(edgeId, candidatePipe, candidate.getAmbientTemperatureProfileDistanceM(),
            "ambient-temperature");
      }
      if (candidate.hasThermalHydraulicConfiguration() != thermalConfigured
          || candidate.hasDnvStF101Input() != dnvStF101Configured
          || candidate.hasOnBottomStabilityInput() != stabilityConfigured) {
        throw new IllegalArgumentException(
            "All line-design candidates must provide the same thermal, DNV-ST-F101, and DNV-RP-F109 contracts");
      }
      if (candidate.hasMinimumOutletTemperature() != minimumTemperatureConfigured || (minimumTemperatureConfigured
          && Math.abs(candidate.getMinimumOutletTemperatureC() - minimumTemperatureC) > 1.0e-12)) {
        throw new IllegalArgumentException(
            "Minimum outlet temperature is a design requirement and must be identical for every candidate");
      }
    }
    LoopedPipeNetwork.NetworkPipe pipe = topology.getHydraulicNetwork().getPipe(edgeId);
    if (thermalConfigured
        && (pipe.getHeatTransferProfileWm2K() != null || pipe.getAmbientTemperatureProfileK() != null)) {
      throw new IllegalArgumentException(
          "Line-design alternatives cannot replace externally owned thermal profiles on edge '" + edgeId + "'");
    }
  }

  /** Apply one candidate atomically to the design map and its existing hydraulic edge. */
  private void applyLineDesignCandidate(FieldNetworkTopology topology, String edgeId, LineDesign design) {
    LoopedPipeNetwork network = topology.getHydraulicNetwork();
    LoopedPipeNetwork.NetworkPipe pipe = network.getPipe(edgeId);
    double insideDiameterM = design.getResolvedInnerDiameterM();
    double wallThicknessM = design.getWallThicknessMm() / 1000.0;
    double uValue = design.hasThermalHydraulicConfiguration() && !design.hasHeatTransferProfile()
        ? design.resolveOverallHeatTransferCoefficientWm2K()
        : Double.NaN;

    boolean hadDesign = lineDesigns.containsKey(edgeId);
    LineDesign previousDesign = lineDesigns.get(edgeId);
    double previousDiameterM = pipe.getDiameter();
    double previousWallThicknessM = pipe.getWallThickness();
    double previousUValue = pipe.getOverallHeatTransferCoeff();
    double previousAmbientK = pipe.getAmbientTemperature();
    double[] previousHeatDistanceM = pipe.getHeatTransferProfileDistanceM();
    double[] previousHeatTransferWm2K = pipe.getHeatTransferProfileWm2K();
    double[] previousAmbientDistanceM = pipe.getAmbientTemperatureProfileDistanceM();
    double[] previousAmbientProfileK = pipe.getAmbientTemperatureProfileK();
    boolean previousThermalEnabled = network.isThermalHydraulicsEnabled();
    try {
      pipe.setDiameter(insideDiameterM);
      pipe.setWallThickness(wallThicknessM);
      if (design.hasThermalHydraulicConfiguration()) {
        pipe.clearHeatTransferProfile();
        pipe.clearAmbientTemperatureProfile();
        if (design.hasHeatTransferProfile()) {
          pipe.setHeatTransferProfile(design.getHeatTransferProfileDistanceM(), design.getHeatTransferProfileWm2K());
        } else {
          pipe.setOverallHeatTransferCoeff(uValue);
        }
        if (design.hasAmbientTemperatureProfile()) {
          pipe.setAmbientTemperatureProfile(design.getAmbientTemperatureProfileDistanceM(),
              toKelvinProfile(design.getAmbientTemperatureProfileC()));
        } else {
          pipe.setAmbientTemperature(design.getAmbientTemperatureC() + 273.15);
        }
        network.setThermalHydraulicsEnabled(true);
      }
      lineDesigns.put(edgeId, design);
      validateLineDesigns(createSurfDesignBasis(topology));
    } catch (RuntimeException ex) {
      pipe.setDiameter(previousDiameterM);
      pipe.setWallThickness(previousWallThicknessM);
      pipe.setOverallHeatTransferCoeff(previousUValue);
      pipe.setAmbientTemperature(previousAmbientK);
      pipe.clearHeatTransferProfile();
      pipe.clearAmbientTemperatureProfile();
      if (previousHeatDistanceM != null) {
        pipe.setHeatTransferProfile(previousHeatDistanceM, previousHeatTransferWm2K);
      }
      if (previousAmbientDistanceM != null) {
        pipe.setAmbientTemperatureProfile(previousAmbientDistanceM, previousAmbientProfileK);
      }
      network.setThermalHydraulicsEnabled(previousThermalEnabled);
      if (hadDesign) {
        lineDesigns.put(edgeId, previousDesign);
      } else {
        lineDesigns.remove(edgeId);
      }
      throw ex;
    }
  }

  /** Return the selected ST-F101 governing utilization violation, failing closed on missing evidence. */
  private double dnvStF101Violation(String edgeId) {
    LineDesign design = lineDesigns.get(edgeId);
    if (design == null || !design.hasDnvStF101Input()) {
      return 1.0e6;
    }
    String standardBasis = design.getDnvStF101Input().getEdition() == null ? ""
        : design.getDnvStF101Input().getEdition().getDisplayName();
    EngineeringCalculationResult<DnvStF101PipelineAssessment> result = design
        .screenDnvStF101(screeningContext(edgeId, standardBasis));
    if ((result.getStatus() != EngineeringCalculationResult.Status.CALCULATED_REVIEW_REQUIRED
        && result.getStatus() != EngineeringCalculationResult.Status.CALCULATED) || result.getValue() == null
        || result.getValue().getGoverningCheck() == null
        || !Double.isFinite(result.getValue().getGoverningCheck().getUtilization())) {
      return 1.0e6;
    }
    return Math.max(0.0, result.getValue().getGoverningCheck().getUtilization() - 1.0);
  }

  /** Return the selected F109 governing utilization violation, failing closed on missing evidence. */
  private double dnvRpF109Violation(String edgeId) {
    LineDesign design = lineDesigns.get(edgeId);
    if (design == null || !design.hasOnBottomStabilityInput()) {
      return 1.0e6;
    }
    String standardBasis = design.getOnBottomStabilityInput().getEdition() == null ? ""
        : design.getOnBottomStabilityInput().getEdition().getDisplayName();
    EngineeringCalculationResult<DnvRpF109OnBottomStabilityAssessment> result = design
        .screenOnBottomStability(screeningContext(edgeId, standardBasis));
    if ((result.getStatus() != EngineeringCalculationResult.Status.CALCULATED_REVIEW_REQUIRED
        && result.getStatus() != EngineeringCalculationResult.Status.CALCULATED) || result.getValue() == null
        || result.getValue().getGoverningCheck() == null
        || !Double.isFinite(result.getValue().getGoverningCheck().getUtilization())) {
      return 1.0e6;
    }
    return Math.max(0.0, result.getValue().getGoverningCheck().getUtilization() - 1.0);
  }

  /** Require a callback to operate on the topology's exact canonical network instance. */
  private static void requireCanonicalNetwork(FieldNetworkTopology topology, LoopedPipeNetwork network) {
    if (network != topology.getHydraulicNetwork()) {
      throw new IllegalArgumentException("Line-design selection must use its canonical topology network");
    }
  }

  /**
   * Create a composable objective that minimizes topology-derived Class 4 SURF capital cost.
   *
   * <p>
   * Network objectives are maximized, so this term returns negative SURF cost. A typical weight is {@code 1.0e-6} to
   * express the objective in negative million USD. The objective reads the same mutable canonical topology that the
   * optimizer has just solved; it does not own or copy network state.
   * </p>
   *
   * @param topology canonical topology optimized by the owning {@code NetworkOptimizer}
   * @param weight scalarization weight applied to negative USD
   * @return composable topology-derived SURF capital-cost objective
   */
  public NetworkObjective createSurfCapitalCostObjective(final FieldNetworkTopology topology, double weight) {
    if (topology == null) {
      throw new IllegalArgumentException("Field network topology cannot be null");
    }
    return NetworkObjectives.custom("negativeSurfCapexUSD", weight, new NetworkObjectives.Evaluator() {
      private static final long serialVersionUID = 1000L;

      @Override
      public double evaluate(neqsim.process.equipment.network.LoopedPipeNetwork network) {
        if (network != topology.getHydraulicNetwork()) {
          throw new IllegalArgumentException("SURF cost objective must be evaluated on its canonical topology network");
        }
        return -estimateSurfCosts(topology).getCapitalCostSummary().get("totalSURF");
      }
    });
  }

  /**
   * Configure the existing SURF estimator from one topology-derived design basis.
   *
   * @param basis immutable topology-derived design basis
   * @return configured existing SURF estimator
   */
  private SURFCostEstimator createSurfCostEstimator(FieldNetworkSurfDesignBasis basis) {
    SURFCostEstimator surf = createSurfCostEstimator();
    int pricedTreeCount = basis.getTreeCount() > 0 ? basis.getTreeCount() : basis.getTotalWellCount();
    surf.setNumberOfWells(pricedTreeCount);
    surf.setNumberOfManifolds(basis.getDistributionUnitCount());
    surf.setManifoldSlots(Math.max(1, basis.getSlotsPerDistributionUnit()));
    surf.setManifoldWeightTonnes(Math.max(80.0, 80.0 + 10.0 * basis.getSlotsPerDistributionUnit()));
    surf.setNumberOfPLETs(basis.getPletCount());
    surf.setNumberOfPLEMs(basis.getPlemCount());
    surf.setNumberOfJumpers(basis.getJumperCount());
    if (basis.getMeanJumperLengthM() > 0.0) {
      surf.setJumperLengthM(basis.getMeanJumperLengthM());
      surf.setJumperDiameterInches(basis.getJumperDiameterInches());
    }
    surf.setInfieldFlowlineLengthKm(basis.getInfieldFlowlineLengthKm());
    if (basis.getInfieldFlowlineDiameterInches() > 0.0) {
      surf.setInfieldFlowlineDiameterInches(basis.getInfieldFlowlineDiameterInches());
    }
    surf.setExportPipelineLengthKm(basis.getExportPipelineLengthKm());
    if (basis.getExportPipelineDiameterInches() > 0.0) {
      surf.setExportPipelineDiameterInches(basis.getExportPipelineDiameterInches());
    }
    surf.setIncludeRisers(basis.getTotalRiserCount() > 0);
    surf.setNumberOfProductionRisers(basis.getTotalRiserCount());
    if (basis.getMeanRiserLengthM() > 0.0) {
      surf.setRiserLengthM(basis.getMeanRiserLengthM());
      surf.setRiserDiameterInches(basis.getRiserDiameterInches());
    }
    if (basis.getWaterDepthM() > 0.0) {
      surf.setWaterDepthM(basis.getWaterDepthM());
    }
    for (FieldNetworkSurfDesignBasis.LineSegment segment : basis.getLineSegments()) {
      LineCategory category;
      EdgeRole role = segment.getRole();
      if (role == EdgeRole.JUMPER) {
        category = LineCategory.JUMPER;
      } else if (role == EdgeRole.FLOWLINE || role == EdgeRole.TIE_IN) {
        category = LineCategory.INFIELD_FLOWLINE;
      } else if (role == EdgeRole.TRUNKLINE || role == EdgeRole.PIPELINE) {
        category = LineCategory.EXPORT_PIPELINE;
      } else if (role == EdgeRole.RISER) {
        category = LineCategory.RISER;
      } else {
        continue;
      }
      LineDesign design = lineDesigns.get(segment.getId());
      if (design == null) {
        surf.addLineSegment(segment.getEquipmentTag(), category, segment.getLengthM(), segment.getDiameterInches());
      } else {
        surf.addLineSegment(segment.getEquipmentTag(), category, segment.getLengthM(), design);
      }
    }
    return surf;
  }

  /**
   * Validate route-design identity and rigid-pipe geometry against the canonical hydraulic edge.
   *
   * @param basis topology-derived physical line basis
   */
  private void validateLineDesigns(FieldNetworkSurfDesignBasis basis) {
    Map<String, FieldNetworkSurfDesignBasis.LineSegment> segments = new LinkedHashMap<String, FieldNetworkSurfDesignBasis.LineSegment>();
    for (FieldNetworkSurfDesignBasis.LineSegment segment : basis.getLineSegments()) {
      segments.put(segment.getId(), segment);
    }
    for (Map.Entry<String, LineDesign> entry : lineDesigns.entrySet()) {
      FieldNetworkSurfDesignBasis.LineSegment segment = segments.get(entry.getKey());
      if (segment == null) {
        throw new IllegalArgumentException(
            "Line design references missing or non-SURF canonical edge '" + entry.getKey() + "'");
      }
      LineDesign design = entry.getValue();
      if (design.isFlexible()) {
        continue;
      }
      double hydraulicDiameterM = segment.getDiameterM();
      double designInnerDiameterM = design.getResolvedInnerDiameterM();
      double toleranceM = Math.max(0.002, 0.02 * hydraulicDiameterM);
      if (Math.abs(designInnerDiameterM - hydraulicDiameterM) > toleranceM) {
        throw new IllegalArgumentException("Rigid line design for edge '" + entry.getKey() + "' implies ID "
            + designInnerDiameterM + " m but canonical hydraulic diameter is " + hydraulicDiameterM
            + " m; update OD/wall or the hydraulic edge before costing");
      }
    }
  }

  /**
   * Estimates generated infield flowline length for the selected architecture.
   *
   * @return infield flowline length in km
   */
  private double getInfieldFlowlineLengthKm() {
    if (architecture == SubseaArchitecture.MANIFOLD_CLUSTER || architecture == SubseaArchitecture.TEMPLATE) {
      return Math.min(2.0, tiebackDistanceKm * 0.1) * wellCount;
    } else if (architecture == SubseaArchitecture.DAISY_CHAIN) {
      return tiebackDistanceKm * (wellCount - 1) / wellCount;
    }
    return 0.0;
  }

  /**
   * Adds the lengths of the modelled lines to the host, for the cost estimate.
   *
   * @return total length in km
   */
  private double getExportLineLengthKm() {
    if (architecture == SubseaArchitecture.DAISY_CHAIN) {
      return tiebackDistanceKm / wellCount;
    }
    return tiebackDistanceKm * Math.max(1, flowlines.size());
  }

  /**
   * Sums SURF line items whose descriptions contain a token.
   *
   * @param descriptionToken token to match in the line-item description
   * @return summed line-item cost in MUSD
   */
  private double sumSurfLineItemsMusd(String descriptionToken) {
    if (surfCostEstimator == null) {
      return 0.0;
    }
    double cost = 0.0;
    for (Map<String, Object> item : surfCostEstimator.getLineItems()) {
      Object description = item.get("description");
      Object totalCost = item.get("totalCostUSD");
      if (description != null && description.toString().contains(descriptionToken) && totalCost instanceof Number) {
        cost += ((Number) totalCost).doubleValue();
      }
    }
    return cost / 1.0e6;
  }

  /**
   * Estimates reservoir appraisal and reservoir-management cost.
   *
   * @return reservoir cost in MUSD
   */
  private double estimateReservoirDevelopmentCostMusd() {
    if (!Double.isNaN(reservoirDevelopmentCostMusd)) {
      return reservoirDevelopmentCostMusd;
    }
    return Math.max(10.0, 4.0 * wellCount);
  }

  /**
   * Estimates drilling and completion cost for generated wells.
   *
   * @return total well cost in MUSD
   */
  private double estimateWellCostsMusd() {
    double totalWellCost = 0.0;
    int count = wells.isEmpty() ? wellCount : wells.size();
    for (int i = 0; i < count; i++) {
      SubseaWell well = wells.isEmpty() ? null : wells.get(i);
      WellCostEstimator estimator = new WellCostEstimator(costRegion);
      String wellType = well == null ? SubseaWell.WellType.OIL_PRODUCER.name() : well.getWellType().name();
      String rig = well == null ? rigType.name() : well.getRigType().name();
      String completion = well == null ? completionType.name() : well.getCompletionType().name();
      double measuredDepth = well == null ? wellDepthM : well.getMeasuredDepth();
      double waterDepth = well == null ? waterDepthM : well.getWaterDepth();
      double drillingDays = well == null ? 55.0 : well.getDrillingDays();
      double completionDays = well == null ? 20.0 : well.getCompletionDays();
      double rigDayRate = well == null ? 0.0 : well.getRigDayRate();
      boolean hasDHSV = well == null || well.hasDHSV();
      int casingStrings = well == null ? 4 : well.getNumberOfCasingStrings();
      estimator.calculateWellCost(wellType, rig, completion, measuredDepth, waterDepth, drillingDays, completionDays,
          rigDayRate, hasDHSV, casingStrings, wellLocationType);
      double cost = estimator.getTotalCost();
      if (wellLocationType == WellLocationType.SUBSEA_WET_TREE) {
        cost -= estimator.getWellheadCost() * (1.0 + estimator.getContingencyPct());
      }
      totalWellCost += Math.max(0.0, cost);
    }
    return totalWellCost / 1.0e6;
  }

  // ============================================================================
  // RESULT ACCESS
  // ============================================================================

  /**
   * Gets the subsea system result.
   *
   * @return subsea system result
   */
  public SubseaSystemResult getResult() {
    if (!hasRun) {
      run();
    }
    return result;
  }

  /**
   * Gets the pressure at the end of the last flowline, on the seabed. The pressure on the host is the outlet pressure
   * of the riser, see {@link #getRisers()} and {@link #getSteelRisers()}.
   *
   * @return arrival pressure in bara
   */
  public double getArrivalPressureBara() {
    if (!hasRun) {
      run();
    }
    return result.arrivalPressureBara;
  }

  /**
   * Gets the temperature at the end of the last flowline, on the seabed.
   *
   * @return arrival temperature in Celsius
   */
  public double getArrivalTemperatureC() {
    if (!hasRun) {
      run();
    }
    return result.arrivalTemperatureC;
  }

  /**
   * Gets the internal process system.
   *
   * @return process system
   */
  public ProcessSystem getProcessSystem() {
    if (subseaProcess == null) {
      build();
    }
    return subseaProcess;
  }

  /**
   * Gets the list of subsea wells.
   *
   * @return list of wells
   */
  public List<SubseaWell> getWells() {
    return wells;
  }

  /**
   * Gets the list of generated Christmas trees.
   *
   * @return list of trees
   */
  public List<SubseaTree> getTrees() {
    return trees;
  }

  /**
   * Gets the list of generated jumpers.
   *
   * @return list of jumpers
   */
  public List<SubseaJumper> getJumpers() {
    return jumpers;
  }

  /**
   * Gets the list of generated manifolds.
   *
   * @return list of manifolds
   */
  public List<SubseaManifold> getManifolds() {
    return manifolds;
  }

  /**
   * Gets the list of generated pipeline end terminations.
   *
   * @return list of PLET equipment
   */
  public List<PLET> getPLETs() {
    return plets;
  }

  /**
   * Gets the list of generated pipeline end manifolds.
   *
   * @return list of PLEM equipment
   */
  public List<PLEM> getPLEMs() {
    return plems;
  }

  /**
   * Gets the list of generated umbilicals.
   *
   * @return list of umbilicals
   */
  public List<Umbilical> getUmbilicals() {
    return umbilicals;
  }

  /**
   * Gets the list of generated risers.
   *
   * @return list of risers
   */
  public List<FlexiblePipe> getRisers() {
    return risers;
  }

  /**
   * Gets the list of generated rigid or steel risers.
   *
   * @return list of steel riser flowline equipment
   */
  public List<SimpleFlowLine> getSteelRisers() {
    return steelRisers;
  }

  /**
   * Gets the list of flowlines.
   *
   * @return list of flowlines
   */
  public List<SimpleFlowLine> getFlowlines() {
    return flowlines;
  }

  /**
   * Calculates the velocity in the flowlines to the host and in the risers. The short infield lines are not included.
   *
   * @return one entry for each line, flowlines first
   */
  public List<SubseaLineVelocity> getLineVelocities() {
    if (!hasRun) {
      run();
    }
    List<SubseaLineVelocity> velocities = new ArrayList<>();
    List<SimpleFlowLine> steelLines = new ArrayList<>(flowlines);
    steelLines.addAll(steelRisers);
    for (SimpleFlowLine line : steelLines) {
      AdiabaticTwoPhasePipe pipe = line.getPipeline();
      velocities.add(new SubseaLineVelocity(line.getName(), line.getInletStream(), line.getOutletStream(),
          pipe.getDiameter(), pipe.getLength()));
    }
    for (FlexiblePipe riser : risers) {
      velocities.add(new SubseaLineVelocity(riser.getName(), riser.getInletStream(), riser.getOutletStream(),
          riser.getInnerDiameterInches() * 0.0254, riser.getLength()));
    }
    return velocities;
  }

  /**
   * Gets the tieback option analysis.
   *
   * @return tieback option if analyzed, null otherwise
   */
  public TiebackOption getTiebackOption() {
    return tiebackOption;
  }

  // ============================================================================
  // GETTERS
  // ============================================================================

  /**
   * Gets the system name.
   *
   * @return system name
   */
  public String getName() {
    return name;
  }

  /**
   * Gets the architecture type.
   *
   * @return architecture
   */
  public SubseaArchitecture getArchitecture() {
    return architecture;
  }

  /**
   * Gets water depth.
   *
   * @return water depth in meters
   */
  public double getWaterDepthM() {
    return waterDepthM;
  }

  /**
   * Gets tieback distance.
   *
   * @return tieback distance in km
   */
  public double getTiebackDistanceKm() {
    return tiebackDistanceKm;
  }

  /**
   * Gets well count.
   *
   * @return number of wells
   */
  public int getWellCount() {
    return wellCount;
  }

  /**
   * Gets flowline diameter.
   *
   * @return flowline diameter in inches
   */
  public double getFlowlineDiameterInches() {
    return flowlineDiameterInches;
  }

  /**
   * Gets well location and tree installation basis.
   *
   * @return well location type
   */
  public WellLocationType getWellLocationType() {
    return wellLocationType;
  }

  // ============================================================================
  // INNER CLASS - RESULT
  // ============================================================================

  /**
   * Result container for subsea production system analysis.
   */
  public static class SubseaSystemResult implements Serializable {
    private static final long serialVersionUID = 1000L;

    // Identification
    private String systemName;

    // Configuration (copied for reference)
    private SubseaArchitecture architecture;
    private double waterDepthM;
    private double tiebackDistanceKm;
    private int wellCount;
    private double flowlineDiameterInches;

    // Operating results
    private double arrivalPressureBara;
    private double arrivalTemperatureC;
    private double arrivalFlowrateSm3d;
    private double totalProductionSm3d;
    private double totalPressureDropBara;

    // Flow assurance
    private double hydrateFormationTempC;
    private double hydrateMarginC;
    private boolean requiresHeating;
    private boolean requiresInsulation;
    private boolean requiresMEG;

    // CAPEX breakdown (MUSD)
    private double subseaTreeCostMusd;
    private double manifoldCostMusd;
    private double jumperAndPletCostMusd;
    private double pipelineCostMusd;
    private double umbilicalCostMusd;
    private double riserCostMusd;
    private double controlSystemCostMusd;
    private double totalSubseaCapexMusd;
    private double wellCostMusd;
    private double reservoirCostMusd;
    private double totalDevelopmentCapexMusd;
    private WellLocationType wellLocationType;
    private CostEstimateResult surfDetailedEstimateResult;

    /**
     * Creates a new result.
     *
     * @param systemName system name
     */
    public SubseaSystemResult(String systemName) {
      this.systemName = systemName;
    }

    /**
     * Gets a summary report.
     *
     * @return markdown-formatted summary
     */
    public String getSummary() {
      StringBuilder sb = new StringBuilder();
      sb.append("# Subsea Production System: ").append(systemName).append("\n\n");

      sb.append("## Configuration\n\n");
      sb.append("| Parameter | Value |\n");
      sb.append("|-----------|-------|\n");
      sb.append(String.format("| Architecture | %s |\n", architecture));
      sb.append(String.format("| Water Depth | %.0f m |\n", waterDepthM));
      sb.append(String.format("| Tieback Distance | %.1f km |\n", tiebackDistanceKm));
      sb.append(String.format("| Well Count | %d |\n", wellCount));
      sb.append(String.format("| Flowline Diameter | %.0f\" |\n", flowlineDiameterInches));
      sb.append("\n");

      sb.append("## Operating Conditions\n\n");
      sb.append("| Parameter | Value |\n");
      sb.append("|-----------|-------|\n");
      sb.append(String.format("| Arrival Pressure | %.1f bara |\n", arrivalPressureBara));
      sb.append(String.format("| Arrival Temperature | %.1f °C |\n", arrivalTemperatureC));
      sb.append(String.format("| Total Production | %.2f MSm3/d |\n", totalProductionSm3d / 1e6));
      sb.append(String.format("| Total Pressure Drop | %.1f bar |\n", totalPressureDropBara));
      sb.append("\n");

      sb.append("## Subsea CAPEX\n\n");
      sb.append("| Component | Cost (MUSD) |\n");
      sb.append("|-----------|-------------|\n");
      sb.append(String.format("| Subsea Trees | %.0f |\n", subseaTreeCostMusd));
      sb.append(String.format("| Manifolds | %.0f |\n", manifoldCostMusd));
      sb.append(String.format("| Jumpers and PLETs | %.0f |\n", jumperAndPletCostMusd));
      sb.append(String.format("| Flowlines and Pipelines | %.0f |\n", pipelineCostMusd));
      sb.append(String.format("| Umbilicals | %.0f |\n", umbilicalCostMusd));
      sb.append(String.format("| Risers | %.0f |\n", riserCostMusd));
      sb.append(String.format("| **SURF Total** | **%.0f** |\n", totalSubseaCapexMusd));
      sb.append(String.format("| Wells | %.0f |\n", wellCostMusd));
      sb.append(String.format("| Reservoir/Appraisal | %.0f |\n", reservoirCostMusd));
      sb.append(String.format("| **Development Total** | **%.0f** |\n", totalDevelopmentCapexMusd));

      return sb.toString();
    }

    // Getters

    /**
     * Gets arrival pressure at host.
     *
     * @return pressure in bara
     */
    public double getArrivalPressureBara() {
      return arrivalPressureBara;
    }

    /**
     * Gets arrival temperature at host.
     *
     * @return temperature in Celsius
     */
    public double getArrivalTemperatureC() {
      return arrivalTemperatureC;
    }

    /**
     * Gets total subsea CAPEX.
     *
     * @return CAPEX in MUSD
     */
    public double getTotalSubseaCapexMusd() {
      return totalSubseaCapexMusd;
    }

    /**
     * Gets total development CAPEX including reservoir, wells and SURF.
     *
     * @return development CAPEX in MUSD
     */
    public double getTotalDevelopmentCapexMusd() {
      return totalDevelopmentCapexMusd;
    }

    /**
     * Gets well CAPEX.
     *
     * @return well cost in MUSD
     */
    public double getWellCostMusd() {
      return wellCostMusd;
    }

    /**
     * Gets reservoir appraisal and development CAPEX.
     *
     * @return reservoir cost in MUSD
     */
    public double getReservoirCostMusd() {
      return reservoirCostMusd;
    }

    /**
     * Gets pipeline cost.
     *
     * @return pipeline cost in MUSD
     */
    public double getPipelineCostMusd() {
      return pipelineCostMusd;
    }

    /**
     * Gets subsea trees cost.
     *
     * @return trees cost in MUSD
     */
    public double getSubseaTreeCostMusd() {
      return subseaTreeCostMusd;
    }

    /**
     * Gets manifold cost.
     *
     * @return manifold and PLEM cost in MUSD
     */
    public double getManifoldCostMusd() {
      return manifoldCostMusd;
    }

    /**
     * Gets umbilical cost.
     *
     * @return umbilical cost in MUSD
     */
    public double getUmbilicalCostMusd() {
      return umbilicalCostMusd;
    }

    /**
     * Gets jumper and PLET cost.
     *
     * @return jumper and PLET cost in MUSD
     */
    public double getJumperAndPletCostMusd() {
      return jumperAndPletCostMusd;
    }

    /**
     * Gets riser cost.
     *
     * @return riser cost in MUSD
     */
    public double getRiserCostMusd() {
      return riserCostMusd;
    }

    /**
     * Gets the detailed SURF estimate result with basis and material take-off.
     *
     * @return detailed SURF estimate result, or {@code null} when the concept has no subsea wet-tree SURF scope
     */
    public CostEstimateResult getSurfDetailedEstimateResult() {
      return surfDetailedEstimateResult;
    }

    /**
     * Gets a detailed development CAPEX result covering reservoir, wells and SURF.
     *
     * <p>
     * SURF material take-off lines are copied from the detailed SURF estimate when available. Reservoir and well lines
     * are represented as screening-level scope placeholders until detailed drilling and completion material take-off is
     * available.
     * </p>
     *
     * @return detailed development CAPEX estimate result
     */
    public CostEstimateResult getDetailedDevelopmentEstimateResult() {
      EstimateClass estimateClass = surfDetailedEstimateResult == null ? EstimateClass.CLASS_4
          : surfDetailedEstimateResult.getBasis().getEstimateClass();
      CostEstimateBasis basis = new CostEstimateBasis().setEstimateClass(estimateClass)
          .setEstimatingMethod("field-development cost rollup")
          .setDataSource("subsea production system screening correlations")
          .setNotes("Development CAPEX rollup from reservoir/appraisal, drilling/completion wells and SURF estimates.");

      CostEstimateResult result = new CostEstimateResult()
          .setIdentification(systemName + " development", systemName, "subsea-development").setBasis(basis)
          .addCapitalCost("reservoirAppraisal", reservoirCostMusd * 1.0e6).addCapitalCost("wells", wellCostMusd * 1.0e6)
          .addCapitalCost("subseaTrees", subseaTreeCostMusd * 1.0e6)
          .addCapitalCost("manifolds", manifoldCostMusd * 1.0e6)
          .addCapitalCost("jumpersAndPLETs", jumperAndPletCostMusd * 1.0e6)
          .addCapitalCost("pipelines", pipelineCostMusd * 1.0e6).addCapitalCost("umbilicals", umbilicalCostMusd * 1.0e6)
          .addCapitalCost("risers", riserCostMusd * 1.0e6)
          .addCapitalCost("controlSystems", controlSystemCostMusd * 1.0e6)
          .addCapitalCostSummary("totalSURF", totalSubseaCapexMusd * 1.0e6)
          .addCapitalCostSummary("totalDevelopment", totalDevelopmentCapexMusd * 1.0e6);

      if (reservoirCostMusd > 0.0) {
        result.addMaterialTakeOff(new MaterialTakeOffItem("Reservoir appraisal and management", "reservoir",
            "study and appraisal", Math.max(1, wellCount), "well-basis", Double.NaN, reservoirCostMusd * 1.0e6,
            "field-development-screening"));
      }
      if (wellCostMusd > 0.0) {
        result.addMaterialTakeOff(new MaterialTakeOffItem("Drilling and completion wells", "wells",
            wellLocationType == null ? "well" : wellLocationType.name(), Math.max(1, wellCount), "well", Double.NaN,
            wellCostMusd * 1.0e6, "field-development-screening"));
      }
      if (surfDetailedEstimateResult == null) {
        result.addQualityFlag("No detailed SURF estimate was available for this development concept.");
      } else {
        for (MaterialTakeOffItem item : surfDetailedEstimateResult.getMaterialTakeOff()) {
          result.addMaterialTakeOff(item);
        }
      }
      result.addQualityFlag(
          "Reservoir and well material take-off lines are screening placeholders until detailed well mechanical MTO is available.");
      return result;
    }

    /**
     * Gets well location and tree installation basis.
     *
     * @return well location type
     */
    public WellLocationType getWellLocationType() {
      return wellLocationType;
    }

    /**
     * Gets total production rate.
     *
     * @return production in Sm3/day
     */
    public double getTotalProductionSm3d() {
      return totalProductionSm3d;
    }

    /**
     * Gets total pressure drop.
     *
     * @return pressure drop in bara
     */
    public double getTotalPressureDropBara() {
      return totalPressureDropBara;
    }
  }
}

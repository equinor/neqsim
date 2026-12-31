package neqsim.process.mechanicaldesign.absorber;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.List;
import neqsim.process.costestimation.absorber.AbsorberCostEstimate;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.absorber.SimpleAbsorber;
import neqsim.process.equipment.absorber.SimpleAmineRegenerator;
import neqsim.process.equipment.absorber.SimpleAmineAbsorber;
import neqsim.process.equipment.absorber.RateBasedAbsorber;
import neqsim.process.equipment.distillation.RateBasedPackedColumn;
import neqsim.process.equipment.distillation.internals.PackingHydraulicsCalculator;
import neqsim.process.equipment.distillation.internals.PackingSpecification;
import neqsim.process.equipment.distillation.internals.PackingSpecificationLibrary;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.designstandards.PressureVesselDesignStandard;
import neqsim.process.mechanicaldesign.designstandards.MaterialPlateDesignStandard;
import neqsim.process.mechanicaldesign.designstandards.JointEfficiencyPlateStandard;
import neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesign;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.StateOfMatter;
import neqsim.thermo.system.SystemInterface;
import neqsim.util.unit.PressureUnit;

/**
 * Preliminary packed absorption or stripping tower design at the hydraulically limiting section. The solved vapour and
 * liquid rates size the shell using the registered packing and GPDC model. An explicit service HETP converts the number
 * of equilibrium stages into packed height. Material, mechanical allowances and packing performance require project and
 * vendor confirmation.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class AbsorberMechanicalDesign extends SeparatorMechanicalDesign {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Equilibrium separator stages representing one physical tower. */
  private List<Separator> stages;
  /** Vapor load supplied to the amine regenerator. */
  private StreamInterface regeneratorVaporLoad;
  /** Liquid load supplied to the amine regenerator. */
  private StreamInterface regeneratorLiquidLoad;
  /** Packed-bed height for the amine regenerator, in metres. */
  private double regeneratorBedHeight;
  /** Registered packing preset used for hydraulic rating. */
  private String packingPreset = "Mellapak-250Y";
  /** Height equivalent to a theoretical stage, in metres. */
  private double hetpM = 0.60;
  /** Design fraction of predicted flooding velocity. */
  private double designFloodFraction = 0.70;
  /** Total vessel length allowance outside the packed bed, in metres. */
  private double endAllowanceM = 2.0;
  /** Factor applied to the simultaneous phase mass flow rates. */
  private double designFlowFactor = 1.10;
  /** Minimum pressure used for shell design, in bara. */
  private double minimumDesignPressureBara;
  /** Allowable shell material stress, in MPa. */
  private double shellAllowableStressMpa;
  /** Shell longitudinal joint efficiency. */
  private double shellJointEfficiency;
  /** Whether the latest design calculation completed successfully. */
  private boolean calculated;
  /** Calculated packed-bed height, in metres. */
  private double packingHeight;
  /** Identifier of the hydraulically governing tower section. */
  private String governingStage;
  /** Maximum predicted flooding at design throughput, in percent. */
  private double floodingPercent;
  /** Whether the packing wetting-rate requirement is satisfied. */
  private boolean wettingAdequate;
  /** Calculated pressure drop across the packed bed, in pascals. */
  private double packedBedPressureDropPa;

  /**
   * Restores a sizing basis for serialized designs created before packed tower settings were recorded.
   *
   * @param input object input stream
   * @throws java.io.IOException if the stream cannot be read
   * @throws ClassNotFoundException if a serialized class cannot be resolved
   */
  private void readObject(java.io.ObjectInputStream input) throws java.io.IOException, ClassNotFoundException {
    input.defaultReadObject();
    if (packingPreset == null) {
      packingPreset = "Mellapak-250Y";
      hetpM = 0.60;
      designFloodFraction = 0.70;
      endAllowanceM = 2.0;
      designFlowFactor = 1.10;
    }
  }

  /**
   * Creates a mechanical design reading the gas and liquid outlets of the solved absorber.
   *
   * @param equipment absorber or stripping column
   */
  public AbsorberMechanicalDesign(ProcessEquipmentInterface equipment) {
    super(equipment);
    costEstimate = new AbsorberCostEstimate(this);
  }

  /**
   * Represents one physical tower modelled using a series of solved equilibrium separators. Each entry represents one
   * equilibrium stage. The returned design is independent of the stage vessels' geometry.
   *
   * @param equilibriumStages ordered unique stages in the same physical tower
   * @return configurable design; call {@link #calcDesign()} after configuring the project basis
   * @throws IllegalArgumentException if the stage list is empty or contains a missing or repeated stage
   */
  public static AbsorberMechanicalDesign forEquilibriumStages(List<? extends Separator> equilibriumStages) {
    if (equilibriumStages == null || equilibriumStages.isEmpty()) {
      throw new IllegalArgumentException("A physical packed tower requires an ordered list of distinct stages");
    }
    Set<Separator> distinct = Collections.newSetFromMap(new IdentityHashMap<Separator, Boolean>());
    for (Separator stage : equilibriumStages) {
      if (stage == null || !distinct.add(stage)) {
        throw new IllegalArgumentException("Missing or repeated equilibrium stage in physical tower");
      }
    }
    AbsorberMechanicalDesign design = new AbsorberMechanicalDesign(equilibriumStages.get(0));
    design.stages = new ArrayList<Separator>(equilibriumStages);
    return design;
  }

  /**
   * Sets the packing and process sizing basis. The specified HETP must be appropriate for the solute, solvent and
   * packing at the design conditions.
   *
   * @param preset registered metal packing name
   * @param heightEquivalentM height per theoretical stage, metres
   * @param floodFraction allowed fraction of the predicted flooding velocity
   * @param endAllowance total tangent-to-tangent space outside the packed bed, metres
   * @throws IllegalArgumentException for an unknown or unsupported packing, or invalid project basis
   */
  public void configurePacking(String preset, double heightEquivalentM, double floodFraction, double endAllowance) {
    PackingSpecification specification = PackingSpecificationLibrary.require(preset);
    if (!"metal".equalsIgnoreCase(specification.getMaterial()) || !(heightEquivalentM > 0.0)
        || !Double.isFinite(heightEquivalentM) || !(floodFraction > 0.0 && floodFraction < 1.0)
        || !(endAllowance >= 0.0) || !Double.isFinite(endAllowance)) {
      throw new IllegalArgumentException(
          "Select metal packing, positive HETP, a flood fraction in (0,1) and finite end space");
    }
    calculated = false;
    if (getProcessEquipment() instanceof RateBasedPackedColumn && !specification.getName()
        .equalsIgnoreCase(((RateBasedPackedColumn) getProcessEquipment()).getPackingSpecification().getName())) {
      throw new IllegalArgumentException("Set the packing on the rate-based process model and solve its profile first");
    }
    packingPreset = specification.getName();
    hetpM = heightEquivalentM;
    designFloodFraction = floodFraction;
    endAllowanceM = endAllowance;
  }

  /**
   * Sets the throughput allowance applied to both phase rates in the hydraulic sizing case.
   *
   * @param factor design-to-operating flow ratio, dimensionless and at least one
   * @throws IllegalArgumentException if the factor is invalid
   */
  public void setDesignFlowFactor(double factor) {
    if (!Double.isFinite(factor) || factor < 1.0) {
      throw new IllegalArgumentException("Design flow factor must be finite and at least one");
    }
    calculated = false;
    designFlowFactor = factor;
  }

  /**
   * Uses the project plate allowable stress at design temperature and weld joint efficiency in the code shell check.
   *
   * @param allowableStressMpa positive allowable stress at design temperature, MPa
   * @param efficiency weld joint efficiency in (0,1]
   * @throws IllegalArgumentException if either material input is outside its domain
   */
  public void setShellMaterialBasis(double allowableStressMpa, double efficiency) {
    if (!finitePositive(allowableStressMpa) || !(efficiency > 0.0 && efficiency <= 1.0)) {
      throw new IllegalArgumentException("Positive plate allowable in MPa and joint efficiency in (0,1] are required");
    }
    shellAllowableStressMpa = allowableStressMpa;
    shellJointEfficiency = efficiency;
    calculated = false;
  }

  /**
   * Sets a minimum internal design pressure, in addition to the operating pressure and project margin.
   *
   * @param pressureBarg minimum differential design pressure in barg
   * @throws IllegalArgumentException for negative or non-finite pressure
   */
  public void setMinimumDesignPressureBarg(double pressureBarg) {
    if (pressureBarg < 0.0 || !Double.isFinite(pressureBarg)) {
      throw new IllegalArgumentException("Minimum design pressure must be finite and non-negative in barg");
    }
    minimumDesignPressureBara = new PressureUnit(pressureBarg, "barg").getValue("bara");
    calculated = false;
  }

  /** {@inheritDoc} */
  @Override
  public double getMaxDesignPressure() {
    return Math.max(super.getMaxDesignPressure(), minimumDesignPressureBara);
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    calculated = false;
    ProcessEquipmentInterface equipment = getProcessEquipment();
    PackingSpecification packing = equipment instanceof RateBasedPackedColumn
        ? ((RateBasedPackedColumn) equipment).getPackingSpecification()
        : PackingSpecificationLibrary.require(packingPreset);
    if (!"metal".equalsIgnoreCase(packing.getMaterial())) {
      throw new IllegalStateException("Packed tower mechanical estimate requires metal packing");
    }
    double height = requiredPackingHeight();
    List<HydraulicSection> sections = hydraulicSections(packing);
    double diameter = 0.0;
    double maxPressure = 0.0;
    for (HydraulicSection section : sections) {
      section.rating.setDesignFloodFraction(designFloodFraction);
      section.rating.setPackedHeight(height / sections.size());
      diameter = Math.max(diameter, section.rating.sizeColumnDiameter());
      maxPressure = Math.max(maxPressure, section.pressureBara);
    }
    double highestFlood = 0.0;
    String limitingStage = null;
    double pressureDrop = 0.0;
    boolean wetting = true;
    for (HydraulicSection section : sections) {
      PackingHydraulicsCalculator rating = section.rating;
      rating.setColumnDiameter(diameter);
      rating.calculate();
      double flood = rating.getPercentFlood();
      if (!(flood > 0.0) || !Double.isFinite(flood) || flood > 100.0 * designFloodFraction + 1e-8
          || !Double.isFinite(rating.getTotalPressureDrop())) {
        throw new IllegalStateException("Invalid packing hydraulic result at " + section.name);
      }
      if (flood > highestFlood) {
        highestFlood = flood;
        limitingStage = section.name;
      }
      pressureDrop += rating.getTotalPressureDrop();
      wetting &= rating.isWettingOk();
    }
    setMaxOperationPressure(maxPressure);
    if (!isHasSetCompanySpecificDesignStandards()) {
      setCompanySpecificDesignStandards("default");
    }
    PressureVesselDesignStandard code = (PressureVesselDesignStandard) getDesignStandard()
        .get("pressure vessel design code");
    if (shellAllowableStressMpa > 0.0) {
      ((MaterialPlateDesignStandard) getDesignStandard().get("material plate design codes"))
          .setDivisionClass(shellAllowableStressMpa);
      ((JointEfficiencyPlateStandard) getDesignStandard().get("plate Joint Efficiency design codes"))
          .setJEFactor(shellJointEfficiency);
    }
    double pressureBarg = getMaxDesignPressure("barg");
    if (pressureBarg < 0.0 || !Double.isFinite(pressureBarg)) {
      throw new IllegalStateException("External pressure requires a separate buckling design");
    }
    if (code.getStandardName().startsWith("ASME")) {
      double stress = ((MaterialPlateDesignStandard) getDesignStandard().get("material plate design codes"))
          .getDivisionClass();
      double efficiency = ((JointEfficiencyPlateStandard) getDesignStandard()
          .get("plate Joint Efficiency design codes")).getJEFactor();
      if (pressureBarg / 10.0 >= 0.385 * stress * efficiency) {
        throw new IllegalStateException("Differential pressure exceeds the thin-shell internal-pressure sizing range");
      }
    }
    double pressureThickness = code.calcWallThickness(diameter, pressureBarg);
    if (pressureThickness < getCorrosionAllowance() / 1000.0 || !Double.isFinite(pressureThickness)) {
      throw new IllegalStateException("Pressure or material data outside the shell sizing range");
    }
    double thickness = Math.ceil(1000.0 * Math.max(pressureThickness, minimumPracticalWallThickness(diameter)))
        / 1000.0;
    double length = height + endAllowanceM;
    double shellArea = Math.PI * (diameter + thickness) * length;
    // Combined surface of two 2:1 ellipsoidal heads is 2.76035 times the equatorial cross-sectional area.
    double crossSection = Math.PI * diameter * diameter / 4.0;
    double shellAndHeads = (shellArea + 2.76035 * crossSection) * thickness * 7850.0;
    double voidFraction = equipment instanceof RateBasedAbsorber
        ? ((RateBasedAbsorber) equipment).getPackingVoidFraction()
        : packing.getVoidFraction();
    double packingWeight = crossSection * height * (1.0 - voidFraction) * 7850.0;
    double supportWeight = shellAndHeads * 0.10;
    packingPreset = packing.getName();
    packingHeight = height;
    governingStage = limitingStage;
    floodingPercent = highestFlood;
    packedBedPressureDropPa = pressureDrop;
    wettingAdequate = wetting;
    setInnerDiameter(diameter);
    setTantanLength(length);
    setWallThickness(thickness);
    setOuterDiameter(diameter + 2.0 * thickness);
    setWeigthVesselShell(shellAndHeads);
    setWeigthInternals(packingWeight);
    setWeightStructualSteel(supportWeight);
    setWeightTotal(shellAndHeads + packingWeight + supportWeight);
    setVolumeTotal(crossSection * length);
    setModuleWidth(getOuterDiameter());
    setModuleLength(getOuterDiameter());
    setModuleHeight(length + diameter / 2.0);
    AbsorberCostEstimate estimator = (AbsorberCostEstimate) getCostEstimate();
    estimator.setAbsorberType("packed");
    estimator.setPackingType(packing.getCategory());
    estimator.setColumnDiameter(diameter);
    estimator.setColumnHeight(length);
    estimator.setPackingHeight(height);
    estimator.setDesignPressure(pressureBarg);
    calculated = true;
  }

  /**
   * Supplies the internal design loads and active bed height of a lumped amine regenerator. The dry acid gas after its
   * overhead condenser cannot represent the internal steam and acid-gas traffic.
   *
   * @param vapor flowing internal vapour design stream including stripping steam
   * @param liquid flowing internal liquid stream including reflux where applicable
   * @param packedHeightM required mass-transfer packing height in metres
   * @throws IllegalArgumentException if the internal basis is missing
   */
  @SuppressFBWarnings(value = "EI_EXPOSE_REP2", justification = "The regenerator must rate the connected internal streams at their current solved loads on each design run.")
  public void configureRegeneratorLoads(StreamInterface vapor, StreamInterface liquid, double packedHeightM) {
    if (!(getProcessEquipment() instanceof SimpleAmineRegenerator) || vapor == null || liquid == null
        || !Double.isFinite(packedHeightM) || packedHeightM <= 0.0) {
      throw new IllegalArgumentException("Amine regenerator sizing requires internal vapour, liquid and packed height");
    }
    regeneratorVaporLoad = vapor;
    regeneratorLiquidLoad = liquid;
    regeneratorBedHeight = packedHeightM;
    calculated = false;
  }

  /**
   * Uses actual bed height for a rate-based column and equilibrium-stage count only for staged models.
   *
   * @return active bed height in metres
   * @throws IllegalStateException when the process basis does not determine a bed height
   */
  private double requiredPackingHeight() {
    double height;
    if (stages != null) {
      height = stages.size() * hetpM;
    } else if (getProcessEquipment() instanceof RateBasedPackedColumn) {
      height = ((RateBasedPackedColumn) getProcessEquipment()).getPackedHeight();
    } else if (getProcessEquipment() instanceof SimpleAmineRegenerator) {
      height = regeneratorBedHeight;
    } else if (getProcessEquipment() instanceof RateBasedAbsorber) {
      height = ((RateBasedAbsorber) getProcessEquipment()).getPackedHeight();
    } else if (getProcessEquipment() instanceof SimpleAmineAbsorber) {
      height = ((SimpleAmineAbsorber) getProcessEquipment()).getRequiredPackingHeight();
    } else if (getProcessEquipment() instanceof SimpleAbsorber) {
      height = ((SimpleAbsorber) getProcessEquipment()).getNumberOfTheoreticalStages() * hetpM;
    } else if (getProcessEquipment() instanceof Separator) {
      height = hetpM;
    } else {
      throw new IllegalStateException("Packed tower sizing requires an absorber or declared packed column");
    }
    if (!Double.isFinite(height) || height <= 0.0) {
      throw new IllegalStateException("A packed height or positive theoretical stage basis is required; "
          + "for a lumped amine regenerator supply the internal loads and bed height");
    }
    return height;
  }

  /** Hydraulic state of one segment, including the highest absolute pressure used for its shell design. */
  private static final class HydraulicSection {
    /** Section or stage identifier. */
    private final String name;
    /** Highest absolute pressure used for shell design, in bara. */
    private final double pressureBara;
    /** Hydraulic rating for the section's simultaneous phase loads. */
    private final PackingHydraulicsCalculator rating;

    /**
     * Creates one station of the packed bed.
     *
     * @param name stage identifier
     * @param pressureBara highest stream pressure at the station, bara
     * @param rating hydraulic rating with design flows
     */
    HydraulicSection(String name, double pressureBara, PackingHydraulicsCalculator rating) {
      this.name = name;
      this.pressureBara = pressureBara;
      this.rating = rating;
    }
  }

  /**
   * Returns each solved segment's own simultaneous gas and liquid loads.
   *
   * @param packing physical packing from the model or mechanical basis
   * @return hydraulic sections
   */
  private List<HydraulicSection> hydraulicSections(PackingSpecification packing) {
    ProcessEquipmentInterface equipment = getProcessEquipment();
    List<HydraulicSection> sections = new ArrayList<HydraulicSection>();
    if (equipment instanceof RateBasedPackedColumn) {
      RateBasedPackedColumn column = (RateBasedPackedColumn) equipment;
      List<RateBasedPackedColumn.SegmentResult> segments = column.getSegmentResults();
      if (segments.size() != column.getNumberOfSegments() || !Double.isFinite(column.getLastConvergenceResidual())
          || column.getLastConvergenceResidual() > column.getConvergenceTolerance()) {
        throw new IllegalStateException("Re-run the rate-based column to obtain a converged segment profile");
      }
      for (RateBasedPackedColumn.SegmentResult segment : segments) {
        PackingHydraulicsCalculator rating = rating(packing, segment.getGasMassFlowKgPerSec(),
            segment.getLiquidMassFlowKgPerSec(), segment.getGasDensity(), segment.getLiquidDensity(),
            segment.getGasViscosity(), segment.getLiquidViscosity());
        sections.add(new HydraulicSection("Segment " + segment.getSegmentNumber(),
            Math.max(segment.getGasPressureBar(), segment.getLiquidPressureBar()), rating));
      }
    } else if (equipment instanceof RateBasedAbsorber) {
      RateBasedAbsorber column = (RateBasedAbsorber) equipment;
      if (column.getStageResults().isEmpty() || !finitePositive(column.getPackingSpecificArea())
          || !(column.getPackingVoidFraction() > 0.0 && column.getPackingVoidFraction() < 1.0)) {
        throw new IllegalStateException(
            "Rate-based absorber requires a solved profile and positive physical packing data");
      }
      for (RateBasedAbsorber.StageResult stage : column.getStageResults()) {
        PackingHydraulicsCalculator rating = rating(packing, stage.gasMassFlowKgPerSec, stage.liquidMassFlowKgPerSec,
            stage.gasDensityKgPerM3, stage.liquidDensityKgPerM3, stage.gasViscosityPaS, stage.liquidViscosityPaS);
        rating.setSpecificSurfaceArea(column.getPackingSpecificArea());
        rating.setVoidFraction(column.getPackingVoidFraction());
        sections.add(new HydraulicSection("Segment " + stage.getStageNumber(), stage.getPressure() / 1e5, rating));
      }
    } else if (equipment instanceof SimpleAmineAbsorber) {
      SimpleAmineAbsorber column = (SimpleAmineAbsorber) equipment;
      sections.add(
          fromStreams("Gas inlet / rich amine", column.getSourGasInStream(), column.getRichAmineOutStream(), packing));
      sections.add(fromStreams("Sweet gas / solvent inlet", column.getSweetGasOutStream(),
          column.getLeanAmineInStream(), packing));
    } else if (equipment instanceof SimpleAmineRegenerator) {
      sections.add(fromStreams(equipment.getName(), regeneratorVaporLoad, regeneratorLiquidLoad, packing));
    } else {
      List<Separator> vessels = stages == null ? Collections.singletonList((Separator) equipment) : stages;
      for (Separator stage : vessels) {
        sections.add(fromStreams(stage.getName(), gasStream(stage), liquidStream(stage), packing));
      }
    }
    return sections;
  }

  /**
   * Reads individual outlet phases without changing operating fluid states.
   *
   * @param name bed station name
   * @param vapor vapour stream
   * @param liquid liquid stream
   * @param packing selected packing
   * @return hydraulic and pressure data
   */
  private HydraulicSection fromStreams(String name, StreamInterface vapor, StreamInterface liquid,
      PackingSpecification packing) {
    PhaseLoad gas = phaseLoad(vapor, true, name);
    PhaseLoad liquidLoad = phaseLoad(liquid, false, name);
    PackingHydraulicsCalculator rating = rating(packing, gas.massRate, liquidLoad.massRate, gas.density,
        liquidLoad.density, gas.viscosity, liquidLoad.viscosity);
    return new HydraulicSection(name, Math.max(vapor.getPressure("bara"), liquid.getPressure("bara")), rating);
  }

  /**
   * Creates the hydraulic case with simultaneous positive phase flow rates.
   *
   * @param packing registered packing specification
   * @param vaporRate vapour flow in kg/s
   * @param liquidRate liquid flow in kg/s
   * @param gasDensity vapour density in kg/m3
   * @param liquidDensity liquid density in kg/m3
   * @param gasViscosity dynamic vapour viscosity in Pa.s
   * @param liquidViscosity dynamic liquid viscosity in Pa.s
   * @return hydraulic case at the design throughput
   */
  private PackingHydraulicsCalculator rating(PackingSpecification packing, double vaporRate, double liquidRate,
      double gasDensity, double liquidDensity, double gasViscosity, double liquidViscosity) {
    if (!(liquidDensity > gasDensity) || !finitePositive(gasDensity) || !finitePositive(liquidDensity)
        || !finitePositive(vaporRate) || !finitePositive(liquidRate) || !finitePositive(gasViscosity)
        || !finitePositive(liquidViscosity)) {
      throw new IllegalStateException("Valid simultaneous gas and liquid hydraulic loads are required");
    }
    PackingHydraulicsCalculator rating = new PackingHydraulicsCalculator();
    rating.setPackingSpecification(packing);
    rating.setVaporMassFlow(vaporRate * designFlowFactor);
    rating.setLiquidMassFlow(liquidRate * designFlowFactor);
    rating.setVaporDensity(gasDensity);
    rating.setLiquidDensity(liquidDensity);
    rating.setVaporViscosity(gasViscosity);
    rating.setLiquidViscosity(liquidViscosity);
    return rating;
  }

  /**
   * Checks a positive hydraulic quantity.
   *
   * @param value quantity in its declared unit
   * @return true for a finite, positive number
   */
  private static boolean finitePositive(double value) {
    return value > 0.0 && Double.isFinite(value);
  }

  /**
   * Returns the vapour-bearing product stream, including the legacy loading model.
   *
   * @param stage modelled separator or absorber
   * @return product stream
   */
  private static StreamInterface gasStream(Separator stage) {
    return stage.getClass().equals(SimpleAbsorber.class) ? ((SimpleAbsorber) stage).getOutletStream(0)
        : stage.getGasOutStream();
  }

  /**
   * Returns the liquid-bearing product stream, including the legacy loading model.
   *
   * @param stage modelled separator or absorber
   * @return product stream
   */
  private static StreamInterface liquidStream(Separator stage) {
    return stage.getClass().equals(SimpleAbsorber.class) ? ((SimpleAbsorber) stage).getOutletStream(1)
        : stage.getLiquidOutStream();
  }

  /**
   * Selects one flowing phase on a private fluid copy and reads its initialized hydraulic properties.
   *
   * @param stream solved outlet
   * @param gas true for vapour
   * @param stageName stage identifier for errors
   * @return mass rate, density and viscosity at the solved conditions
   * @throws IllegalStateException if a required flowing phase is missing or ambiguous
   */
  private static PhaseLoad phaseLoad(StreamInterface stream, boolean gas, String stageName) {
    if (stream == null || stream.getFluid() == null) {
      throw new IllegalStateException("Missing solved outlet for packed tower at " + stageName);
    }
    SystemInterface fluid = stream.getFluid().clone();
    fluid.initPhysicalProperties();
    PhaseInterface result = null;
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      PhaseInterface candidate = fluid.getPhase(i);
      if ((gas ? candidate.getType() == PhaseType.GAS : StateOfMatter.isLiquid(candidate.getType()))
          && candidate.getFlowRate("kg/sec") > 0.0) {
        if (result != null) {
          throw new IllegalStateException("Multiple liquid phases require a specific hydraulic model at " + stageName
              + " (" + result.getType() + " " + result.getFlowRate("kg/sec") + " and " + candidate.getType() + " "
              + candidate.getFlowRate("kg/sec") + " kg/s)");
        }
        result = candidate;
      }
    }
    if (result == null) {
      throw new IllegalStateException("A flowing " + (gas ? "gas" : "liquid") + " phase is required at " + stageName);
    }
    return new PhaseLoad(result.getFlowRate("kg/sec"), result.getDensity("kg/m3"), result.getViscosity("Pas"));
  }

  /** Flow and transport properties read together from the initialized hydraulic design phase. */
  private static final class PhaseLoad {
    /** Phase mass flow rate, in kilograms per second. */
    private final double massRate;
    /** Phase density, in kilograms per cubic metre. */
    private final double density;
    /** Phase dynamic viscosity, in pascal seconds. */
    private final double viscosity;

    /**
     * Records the phase load for one packed-bed section.
     *
     * @param massRate phase flow in kg/s
     * @param density phase density in kg/m3
     * @param viscosity dynamic viscosity in Pa s
     */
    private PhaseLoad(double massRate, double density, double viscosity) {
      this.massRate = massRate;
      this.density = density;
      this.viscosity = viscosity;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setDesign() {
    if (stages != null) {
      throw new UnsupportedOperationException(
          "A physical tower cannot set the shell geometry of individual equilibrium stages");
    }
    if (!calculated) {
      throw new IllegalStateException("Calculate the packed tower size before applying it");
    }
    if (getProcessEquipment() instanceof RateBasedPackedColumn) {
      ((RateBasedPackedColumn) getProcessEquipment()).setColumnDiameter(getInnerDiameter());
    } else if (getProcessEquipment() instanceof Separator) {
      if (getProcessEquipment() instanceof RateBasedAbsorber) {
        ((RateBasedAbsorber) getProcessEquipment()).setColumnDiameter(getInnerDiameter());
      }
      Separator tower = (Separator) getProcessEquipment();
      tower.setInternalDiameter(getInnerDiameter());
      tower.setSeparatorLength(getTantanLength());
      tower.setGeometrySpecified(false, false);
      tower.setOrientation("vertical");
    }
  }

  /** {@inheritDoc} */
  @Override
  public void calculateCostEstimate() {
    if (!calculated) {
      throw new IllegalStateException("Calculate the packed column geometry before estimating its purchase cost");
    }
    super.calculateCostEstimate();
  }

  /**
   * Returns whether the latest calculation completed for the selected packing and throughput.
   *
   * @return {@code true} if the current design basis has been calculated
   */
  public boolean isCalculated() {
    return calculated;
  }

  /** {@inheritDoc} */
  @Override
  public neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesignResponse getResponse() {
    neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesignResponse response = new neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesignResponse();
    response.populateFromMechanicalDesign(this);
    response.setEquipmentType("Packed tower");
    if (getDesignStandard().get("pressure vessel design code") != null) {
      response.setDesignStandard(getDesignStandard().get("pressure vessel design code").getStandardName());
    }
    return response;
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    com.google.gson.JsonObject result = com.google.gson.JsonParser
        .parseString(new neqsim.process.mechanicaldesign.MechanicalDesignResponse(this).toJson()).getAsJsonObject();
    result.addProperty("equipmentType", "Packed tower");
    com.google.gson.JsonObject packed = new com.google.gson.JsonObject();
    packed.addProperty("status", calculated ? "SIZED" : "NOT_SIZED");
    packed.addProperty("packing", packingPreset);
    if (stages != null
        || (getProcessEquipment() instanceof SimpleAbsorber && !(getProcessEquipment() instanceof RateBasedAbsorber)
            && !(getProcessEquipment() instanceof SimpleAmineAbsorber))) {
      packed.addProperty("bedHeightBasis", "theoretical stages times service HETP");
      packed.addProperty("hetp_m", hetpM);
    } else {
      packed.addProperty("bedHeightBasis", "specified physical bed height");
    }
    packed.addProperty("designFloodFraction", designFloodFraction);
    packed.addProperty("designFlowFactor", designFlowFactor);
    packed.addProperty("endAllowance_m", endAllowanceM);
    if (calculated) {
      packed.addProperty("packingHeight_m", packingHeight);
      packed.addProperty("governingStage", governingStage);
      packed.addProperty("designFlood_percent", floodingPercent);
      packed.addProperty("designWettingAdequate", wettingAdequate);
      packed.addProperty("designBedPressureDrop_Pa", packedBedPressureDropPa);
    }
    result.add("packedTower", packed);
    return result.toString();
  }

  /**
   * Returns the registered metal packing name.
   *
   * @return registered metal packing name
   */
  public String getPackingPreset() {
    return packingPreset;
  }

  /**
   * Returns the active packed height.
   *
   * @return active packed height in metres
   */
  public double getPackingHeight() {
    return packingHeight;
  }

  /**
   * Returns the model name of the stage with the highest flood fraction at the selected diameter.
   *
   * @return name of the hydraulically governing stage
   */
  public String getGoverningStage() {
    return governingStage;
  }

  /**
   * Returns the maximum percent flooding at design throughput.
   *
   * @return maximum flooding in percent
   */
  public double getFloodingPercent() {
    return floodingPercent;
  }

  /**
   * Returns whether every stage meets the packing model minimum wetting rate at design throughput.
   *
   * @return {@code true} when all stages meet the minimum wetting rate
   */
  public boolean isWettingAdequate() {
    return wettingAdequate;
  }

  /**
   * Returns the cumulative packing-only pressure loss at design throughput.
   *
   * @return pressure loss in pascals
   */
  public double getPackedBedPressureDropPa() {
    return packedBedPressureDropPa;
  }
}

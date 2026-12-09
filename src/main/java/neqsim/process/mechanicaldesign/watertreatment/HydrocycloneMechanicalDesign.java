package neqsim.process.mechanicaldesign.watertreatment;

import java.util.LinkedHashMap;
import java.util.Map;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.watertreatment.Hydrocyclone;
import neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesign;
import neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesignResponse;

/**
 * Mechanical design for de-oiling hydrocyclone packages.
 *
 * <p>
 * Provides pressure vessel sizing, wall thickness calculation, nozzle sizing, weight estimation, and cost estimation
 * for multi-liner hydrocyclone packages used in produced water treatment.
 * </p>
 *
 * <h2>Design Standards</h2>
 * <table>
 * <caption>Applicable standards for hydrocyclone mechanical design</caption>
 * <tr>
 * <th>Standard</th>
 * <th>Scope</th>
 * </tr>
 * <tr>
 * <td>ASME VIII Div 1</td>
 * <td>Pressure vessel shell and head design</td>
 * </tr>
 * <tr>
 * <td>NORSOK P-001</td>
 * <td>Process design requirements</td>
 * </tr>
 * <tr>
 * <td>NORSOK M-001</td>
 * <td>Material selection</td>
 * </tr>
 * <tr>
 * <td>API RP 14E</td>
 * <td>Nozzle velocity limits</td>
 * </tr>
 * </table>
 *
 * <h2>Vessel Sizing Approach</h2>
 *
 * <p>
 * A hydrocyclone package consists of one or more pressure vessels, each housing multiple liner inserts. The vessel
 * inner diameter is sized to accommodate the liners in a circular arrangement. Key design equations:
 * </p>
 *
 * <pre>
 * Wall thickness (ASME VIII Div 1, UG-27):
 *   t = (P * R) / (S * E - 0.6 * P) + CA
 *
 * Vessel ID from liner packing:
 *   D_vessel = f(liner_diameter, liners_per_vessel)
 *
 * Nozzle velocity (API RP 14E):
 *   V_nozzle = Q / A_nozzle  &lt; V_erosional
 * </pre>
 *
 * @author esol
 * @version 1.0
 */
public class HydrocycloneMechanicalDesign extends SeparatorMechanicalDesign {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1001L;

  // ---------------------------------------------------------------------------
  // DESIGN PARAMETERS
  // ---------------------------------------------------------------------------

  /** Design pressure margin factor (e.g. 1.10 for 10% above max operating). */
  private double designPressureMarginFactor = 1.10;

  /** Design temperature margin above max operating (Celsius). */
  private double designTemperatureMarginC = 25.0;

  /** Minimum design temperature (Celsius), material-driven. */
  private double minDesignTemperatureC = -46.0;

  /** Corrosion allowance for produced water service (mm). */
  private double corrosionAllowanceMm = 3.0;

  /** Joint efficiency for welded vessel (1.0 = full radiography). */
  private double vesselJointEfficiency = 1.0;

  /** Material allowable stress at design temperature (MPa). SA-316L typical. */
  private double allowableStressMPa = 115.0;

  /** Material grade designation. */
  private String materialGrade = "SA-316L";

  /** Design code reference. */
  private String designCode = "ASME VIII Div 1";

  // ---------------------------------------------------------------------------
  // NOZZLE SIZING
  // ---------------------------------------------------------------------------

  /** Maximum inlet nozzle velocity (m/s). API RP 14E erosional limit. */
  private double maxInletVelocity = 3.0;

  /** Maximum overflow (clean water) nozzle velocity (m/s). */
  private double maxOverflowVelocity = 3.0;

  /** Maximum reject (oil-rich) nozzle velocity (m/s). */
  private double maxRejectVelocity = 5.0;

  // ---------------------------------------------------------------------------
  // CALCULATED RESULTS
  // ---------------------------------------------------------------------------

  /** Vessel inner diameter (m) per vessel. */
  private double vesselInnerDiameterM = 0.0;

  /** Vessel wall thickness (mm), calculated. */
  private double vesselWallThicknessMm = 0.0;

  /** Vessel tangent-to-tangent length (m). */
  private double vesselLengthM = 0.0;

  /** Number of vessels. */
  private int numberOfVessels = 1;

  /** Number of active liners per vessel. */
  private int linersPerVessel = 6;

  /** Liner diameter (mm). */
  private double linerDiameterMm = 35.0;

  /** Total number of active liners. */
  private int totalActiveLiners = 1;

  /** Number of spare liners. */
  private int spareLiners = 0;

  /** Head type for vessel ends. */
  private String headType = "2:1 ellipsoidal";

  /** Head thickness (mm). */
  private double headThicknessMm = 0.0;

  /** Inlet nozzle ID (mm). */
  private double inletNozzleIdMm = 0.0;

  /** Overflow (clean water) nozzle ID (mm). */
  private double overflowNozzleIdMm = 0.0;

  /** Reject (oil-rich) nozzle ID (mm). */
  private double rejectNozzleIdMm = 0.0;

  /** Empty vessel weight per vessel (kg). */
  private double emptyVesselWeightKg = 0.0;

  /** Total liner insert weight per vessel (kg). */
  private double linerWeightPerVesselKg = 0.0;

  /** Design pressure (barg). */
  private double designPressureBarg = 0.0;

  /** Design temperature high (Celsius). */
  private double designTemperatureHighC = 0.0;

  /** Design temperature low (Celsius). */
  private double designTemperatureLowC = 0.0;

  /** Operating pressure (barg). */
  private double operatingPressureBarg = 0.0;

  /** Operating temperature (Celsius). */
  private double operatingTemperatureC = 0.0;

  // ---------------------------------------------------------------------------
  // CONSTRUCTOR
  // ---------------------------------------------------------------------------

  /**
   * Creates a hydrocyclone mechanical design for the given equipment.
   *
   * @param equipment the hydrocyclone process equipment
   */
  public HydrocycloneMechanicalDesign(ProcessEquipmentInterface equipment) {
    super(equipment);
  }

  // ---------------------------------------------------------------------------
  // DESIGN CALCULATION
  // ---------------------------------------------------------------------------

  /** Vendor-rated feed volumetric throughput per active liner at the stated pressure drop, m3/h. */
  private double ratedLiquidFlowPerLinerM3h;
  private double minimumInletToUnderflowDropBar;
  private double designRejectFraction;
  private double maximumFreeGasFraction;
  private double linerFlowFactor = 1.0;
  private double operatingLiquidFlowM3h;
  private double availablePressureDropBar;
  private double inletFreeGasFraction;

  /**
   * Sets the liner selection basis for the separator-package hydrocyclone model. The water-treatment model supplies its
   * own liner configuration. The allowable free-gas volume fraction defaults to zero.
   *
   * @param coneDiameterMm liner cone diameter, mm
   * @param ratedLiquidFlowM3h design liquid capacity per active liner, actual m3/h
   * @param minimumDropBar minimum upstream-to-underflow differential for that rating, bar
   * @param rejectFraction liquid fraction allowed for the reject nozzle
   * @param maxSlotsPerVessel maximum number of active plus spare liner slots in one housing
   * @param standbyLiners installed spare liners across the package
   */
  public void setLinerDesignBasis(double coneDiameterMm, double ratedLiquidFlowM3h, double minimumDropBar,
      double rejectFraction, int maxSlotsPerVessel, int standbyLiners) {
    if (!(getProcessEquipment() instanceof neqsim.process.equipment.separator.Hydrocyclone)) {
      throw new IllegalStateException("Set the liner configuration on the water-treatment process model");
    }
    if (!(coneDiameterMm > 0.0 && ratedLiquidFlowM3h > 0.0 && minimumDropBar > 0.0) || !Double.isFinite(coneDiameterMm)
        || !Double.isFinite(ratedLiquidFlowM3h) || !Double.isFinite(minimumDropBar)
        || !(rejectFraction > 0.0 && rejectFraction < 1.0) || maxSlotsPerVessel < 1 || standbyLiners < 0) {
      throw new IllegalArgumentException(
          "Provide positive vendor liner ratings, a reject fraction in (0,1) and valid slot counts");
    }
    linerDiameterMm = coneDiameterMm;
    ratedLiquidFlowPerLinerM3h = ratedLiquidFlowM3h;
    minimumInletToUnderflowDropBar = minimumDropBar;
    designRejectFraction = rejectFraction;
    linersPerVessel = maxSlotsPerVessel;
    spareLiners = standbyLiners;
  }

  /**
   * Applies a design flow multiplier to the solved liquid duty, including nozzle sizing.
   *
   * @param factor finite multiplier of one or greater
   */
  public void setLinerFlowFactor(double factor) {
    if (!Double.isFinite(factor) || factor < 1.0) {
      throw new IllegalArgumentException("Liner flow multiplier must be finite and at least 1.0");
    }
    linerFlowFactor = factor;
  }

  /**
   * Specifies the qualified gas tolerance for the supplied liquid-liner rating.
   *
   * @param fraction maximum inlet free gas fraction by actual volume in [0,1)
   */
  public void setMaxFreeGasVolumeFraction(double fraction) {
    if (!(fraction >= 0.0 && fraction < 1.0)) {
      throw new IllegalArgumentException("Maximum free gas volume fraction must be in [0,1)");
    }
    maximumFreeGasFraction = fraction;
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    prepareVesselDesign();
    double operatingPressureBara;
    double feedFlowM3h;
    double rejectRatio;
    if (getProcessEquipment() instanceof neqsim.process.equipment.separator.Hydrocyclone) {
      neqsim.process.equipment.separator.Hydrocyclone unit = (neqsim.process.equipment.separator.Hydrocyclone) getProcessEquipment();
      if (unit.getCalculationIdentifier() == null || !(ratedLiquidFlowPerLinerM3h > 0.0)) {
        throw new IllegalStateException(
            "Solve the hydrocyclone and supply its liner rating and minimum pressure differential");
      }
      StreamInterface inlet = unit.getCycloneFeed();
      operatingPressureBara = inlet.getPressure("bara");
      availablePressureDropBar = operatingPressureBara - unit.getUnderflowPressureBara();
      if (!(availablePressureDropBar >= minimumInletToUnderflowDropBar)) {
        throw new IllegalStateException("Inlet-to-underflow pressure drop is below the supplied liner rating");
      }
      operatingTemperatureC = inlet.getTemperature("C");
      SystemInterface fluid = inlet.getThermoSystem();
      double waterFlow = fluid.hasPhaseType("aqueous") ? fluid.getPhase("aqueous").getFlowRate("m3/hr") : 0.0;
      double oilFlow = fluid.hasPhaseType("oil") ? fluid.getPhase("oil").getFlowRate("m3/hr") : 0.0;
      double gasFlow = fluid.hasPhaseType("gas") ? fluid.getPhase("gas").getFlowRate("m3/hr") : 0.0;
      feedFlowM3h = oilFlow + waterFlow;
      inletFreeGasFraction = gasFlow / (gasFlow + feedFlowM3h);
      if (!(waterFlow > 0.0 && feedFlowM3h > 0.0) || !Double.isFinite(feedFlowM3h)
          || !(inletFreeGasFraction <= maximumFreeGasFraction)) {
        throw new IllegalStateException(
            "Liquid liner sizing requires an aqueous feed within the vendor free-gas limit");
      }
      operatingLiquidFlowM3h = feedFlowM3h;
      feedFlowM3h *= linerFlowFactor;
      double required = Math.ceil(feedFlowM3h / ratedLiquidFlowPerLinerM3h);
      if (required > Integer.MAX_VALUE - spareLiners) {
        throw new IllegalArgumentException("Liner count outside supported range");
      }
      totalActiveLiners = (int) required;
      numberOfVessels = (int) Math.ceil((totalActiveLiners + spareLiners) / (double) linersPerVessel);
      rejectRatio = designRejectFraction;
    } else {
      Hydrocyclone hc = (Hydrocyclone) getProcessEquipment();
      linerDiameterMm = hc.getLinerDiameterMm();
      totalActiveLiners = hc.getNumberOfLiners();
      spareLiners = hc.getNumberOfSpareLiners();
      linersPerVessel = hc.getLinersPerVessel();
      numberOfVessels = hc.getNumberOfVessels();
      operatingPressureBara = hc.getLiquidOutStream().getPressure("bara");
      operatingTemperatureC = hc.getLiquidOutStream().getTemperature("C");
      feedFlowM3h = hc.getFeedFlowM3h();
      rejectRatio = hc.getRejectRatio();
    }
    operatingPressureBarg = operatingPressureBara - 1.01325;

    // --- Design conditions ---
    designPressureBarg = operatingPressureBarg * designPressureMarginFactor;
    designTemperatureHighC = operatingTemperatureC + designTemperatureMarginC;
    designTemperatureLowC = minDesignTemperatureC;

    setMaxOperationPressure(operatingPressureBara);
    setMaxOperationTemperature(operatingTemperatureC + 273.15);

    // --- Vessel sizing ---
    calcVesselDimensions();

    // --- Wall thickness (ASME VIII Div 1, UG-27 circumferential stress) ---
    calcWallThickness();

    // --- Nozzle sizing ---
    calcNozzleSizes(feedFlowM3h, rejectRatio);

    // --- Weight estimation ---
    calcWeights();

    // --- Populate base class fields ---
    populateBaseFields();
  }

  /**
   * Calculates vessel inner diameter and length based on liner packing.
   *
   * <p>
   * The vessel must accommodate the liners plus header/manifold space. The diameter is estimated from the number of
   * liners per vessel packed in a circular cross-section. The vessel length depends on the liner effective length plus
   * inlet/outlet header space.
   * </p>
   */
  private void calcVesselDimensions() {
    int totalLinersInVessel = (int) Math.ceil((totalActiveLiners + (double) spareLiners) / numberOfVessels);

    // Each liner has an outer tube diameter approximately 2x the cone diameter
    double linerOuterDiameterM = (linerDiameterMm * 2.0) / 1000.0;

    // Packing factor: for circular arrangement, vessel ID ~ linerOD * sqrt(n) * 1.3
    // This accounts for the circular packing geometry and annular clearance
    vesselInnerDiameterM = linerOuterDiameterM * Math.sqrt(totalLinersInVessel) * 1.3;
    // Minimum vessel ID for access (man-way requirement)
    if (vesselInnerDiameterM < 0.4) {
      vesselInnerDiameterM = 0.4;
    }

    // Vessel length: liner length + inlet header + outlet header
    double linerEffectiveLengthM = 0.50 * (linerDiameterMm / 35.0);
    double headerSpaceM = 0.4; // inlet + outlet manifold headers
    vesselLengthM = linerEffectiveLengthM + headerSpaceM;
    if (vesselLengthM < 1.0) {
      vesselLengthM = 1.0;
    }
  }

  /**
   * Calculates required wall thickness per ASME VIII Div 1 UG-27.
   *
   * <p>
   * For cylindrical shells under internal pressure:
   * </p>
   *
   * <pre>
   * t = (P * R) / (S * E - 0.6 * P) + CA
   * </pre>
   *
   * <p>
   * where P = design pressure (MPa), R = inside radius (mm), S = allowable stress (MPa), E = joint efficiency, CA =
   * corrosion allowance (mm).
   * </p>
   */
  private void calcWallThickness() {
    double designPressureMPa = designPressureBarg * 0.1; // barg -> MPa
    double insideRadiusMm = vesselInnerDiameterM * 1000.0 / 2.0;

    double tRequired = (designPressureMPa * insideRadiusMm)
        / (allowableStressMPa * vesselJointEfficiency - 0.6 * designPressureMPa) + corrosionAllowanceMm;

    // Round up to nearest 0.5 mm
    vesselWallThicknessMm = Math.ceil(tRequired * 2.0) / 2.0;

    // Minimum wall thickness 3 mm
    if (vesselWallThicknessMm < 3.0) {
      vesselWallThicknessMm = 3.0;
    }

    // Head thickness (2:1 ellipsoidal per ASME UG-32)
    headThicknessMm = (designPressureMPa * insideRadiusMm * 2.0)
        / (2.0 * allowableStressMPa * vesselJointEfficiency - 0.2 * designPressureMPa) + corrosionAllowanceMm;
    headThicknessMm = Math.ceil(headThicknessMm * 2.0) / 2.0;
    if (headThicknessMm < vesselWallThicknessMm) {
      headThicknessMm = vesselWallThicknessMm;
    }
  }

  /**
   * Calculates nozzle internal diameters from flow rates and velocity limits.
   *
   * @param feedFlowM3h actual liquid feed rate in m3/h
   * @param rejectRatio design reject fraction
   */
  private void calcNozzleSizes(double feedFlowM3h, double rejectRatio) {
    // Feed flow per vessel (m3/s)
    double feedPerVesselM3s = feedFlowM3h / Math.max(1, numberOfVessels) / 3600.0;

    // Inlet nozzle: full feed flow
    double areaInlet = feedPerVesselM3s / maxInletVelocity;
    inletNozzleIdMm = Math.sqrt(4.0 * areaInlet / Math.PI) * 1000.0;
    inletNozzleIdMm = roundUpToStandardNozzle(inletNozzleIdMm);

    // Overflow nozzle: (1 - rejectRatio) * feed
    double overflowM3s = feedPerVesselM3s * (1.0 - rejectRatio);
    double areaOverflow = overflowM3s / maxOverflowVelocity;
    overflowNozzleIdMm = Math.sqrt(4.0 * areaOverflow / Math.PI) * 1000.0;
    overflowNozzleIdMm = roundUpToStandardNozzle(overflowNozzleIdMm);

    // Reject nozzle: rejectRatio * feed
    double rejectM3s = feedPerVesselM3s * rejectRatio;
    double areaReject = rejectM3s / maxRejectVelocity;
    rejectNozzleIdMm = Math.sqrt(4.0 * areaReject / Math.PI) * 1000.0;
    rejectNozzleIdMm = roundUpToStandardNozzle(rejectNozzleIdMm);

    // Minimum nozzle size 25 mm (1 inch)
    if (rejectNozzleIdMm < 25.0) {
      rejectNozzleIdMm = 25.0;
    }
  }

  /**
   * Rounds up a nozzle ID to the nearest standard pipe size.
   *
   * @param idMm calculated nozzle ID in mm
   * @return next standard pipe size in mm
   */
  private double roundUpToStandardNozzle(double idMm) {
    // Standard pipe NPS sizes in mm (approximate ID)
    double[] standardSizes = {25.0, 40.0, 50.0, 80.0, 100.0, 150.0, 200.0, 250.0, 300.0, 350.0, 400.0};
    for (double size : standardSizes) {
      if (size >= idMm) {
        return size;
      }
    }
    return standardSizes[standardSizes.length - 1];
  }

  /**
   * Calculates vessel and package weights.
   */
  private void calcWeights() {
    // Shell weight: pi * D * L * t * density_steel
    double steelDensity = 7850.0; // kg/m3 for stainless steel
    double shellThicknessM = vesselWallThicknessMm / 1000.0;
    double shellWeight = Math.PI * vesselInnerDiameterM * vesselLengthM * shellThicknessM * steelDensity;

    // Head weight (two 2:1 ellipsoidal heads)
    // Approximate: head weight ~ 0.5 * shell diameter * head thickness * density
    double headThicknessM = headThicknessMm / 1000.0;
    double headWeight = 2.0 * 0.9 * Math.PI * Math.pow(vesselInnerDiameterM / 2.0, 2.0) * headThicknessM * steelDensity;

    emptyVesselWeightKg = shellWeight + headWeight;

    // Liner inserts: each liner is approximately 3 kg per 35mm, scales with diameter
    double linerWeightKg = 3.0 * Math.pow(linerDiameterMm / 35.0, 2.0);
    double averageLinersPerVessel = (totalActiveLiners + (double) spareLiners) / numberOfVessels;
    linerWeightPerVesselKg = linerWeightKg * averageLinersPerVessel;

    // Nozzle weight (approximate: 15% of vessel weight)
    double nozzleWeight = emptyVesselWeightKg * 0.15;

    // Piping weight (approximate: 40% of vessel weight)
    double pipingWeight = emptyVesselWeightKg * 0.40;

    // Structural support + skid
    double structuralWeight = (emptyVesselWeightKg + linerWeightPerVesselKg) * 0.10;

    // E&I weight
    double eiWeight = (emptyVesselWeightKg + linerWeightPerVesselKg) * 0.08;

    // Per-vessel totals
    double perVesselTotal = emptyVesselWeightKg + linerWeightPerVesselKg + nozzleWeight + pipingWeight
        + structuralWeight + eiWeight;

    // Total package weight (all vessels)
    double totalWeight = perVesselTotal * numberOfVessels;

    // Store in base class fields
    setWeigthVesselShell(emptyVesselWeightKg * numberOfVessels);
    setWeigthInternals(linerWeightPerVesselKg * numberOfVessels);
    setWeightNozzle(nozzleWeight * numberOfVessels);
    setWeightPiping(pipingWeight * numberOfVessels);
    setWeightStructualSteel(structuralWeight * numberOfVessels);
    setWeightElectroInstrument(eiWeight * numberOfVessels);
    setWeightTotal(totalWeight);

    // Module dimensions (footprint for all vessels side by side)
    double vesselOuterDiameterM = vesselInnerDiameterM + 2.0 * shellThicknessM;
    setModuleWidth(vesselOuterDiameterM * numberOfVessels + 0.5 * (numberOfVessels - 1));
    setModuleLength(vesselLengthM + 1.0); // vessel + piping space
    setModuleHeight(vesselOuterDiameterM + 1.0); // vessel + supports + access
  }

  /**
   * Populates base class fields from calculated results.
   */
  private void populateBaseFields() {
    innerDiameter = vesselInnerDiameterM;
    outerDiameter = vesselInnerDiameterM + 2.0 * vesselWallThicknessMm / 1000.0;
    wallThickness = vesselWallThicknessMm / 1000.0; // base class uses meters
    tantanLength = vesselLengthM;
    setCorrosionAllowance(corrosionAllowanceMm);
    setJointEfficiency(vesselJointEfficiency);
    setConstrutionMaterial(materialGrade);
    setTensileStrength(allowableStressMPa * 3.5); // reverse from allowable
  }

  // ---------------------------------------------------------------------------
  // JSON REPORTING
  // ---------------------------------------------------------------------------

  /** {@inheritDoc} */
  @Override
  public SeparatorMechanicalDesignResponse getResponse() {
    SeparatorMechanicalDesignResponse response = super.getResponse();
    response.setEquipmentType("Hydrocyclone");
    response.setDesignStandard(designCode);

    if (ratedLiquidFlowPerLinerM3h > 0.0) {
      for (Map.Entry<String, Object> entry : linerBasis().entrySet()) {
        response.addSpecificParameter(entry.getKey(), entry.getValue());
      }
    }
    // Add hydrocyclone-specific parameters
    response.addSpecificParameter("designPressureBarg", designPressureBarg);
    response.addSpecificParameter("designTemperatureHighC", designTemperatureHighC);
    response.addSpecificParameter("designTemperatureLowC", designTemperatureLowC);
    response.addSpecificParameter("operatingPressureBarg", operatingPressureBarg);
    response.addSpecificParameter("operatingTemperatureC", operatingTemperatureC);
    response.addSpecificParameter("materialGrade", materialGrade);
    response.addSpecificParameter("designCode", designCode);
    response.addSpecificParameter("headType", headType);
    response.addSpecificParameter("numberOfVessels", numberOfVessels);
    response.addSpecificParameter("linersPerVessel", linersPerVessel);
    response.addSpecificParameter("totalActiveLiners", totalActiveLiners);
    response.addSpecificParameter("spareLiners", spareLiners);
    response.addSpecificParameter("linerDiameterMm", linerDiameterMm);
    response.addSpecificParameter("vesselInnerDiameterMm", vesselInnerDiameterM * 1000.0);
    response.addSpecificParameter("vesselWallThicknessMm", vesselWallThicknessMm);
    response.addSpecificParameter("headThicknessMm", headThicknessMm);
    response.addSpecificParameter("vesselLengthM", vesselLengthM);
    response.addSpecificParameter("inletNozzleIdMm", inletNozzleIdMm);
    response.addSpecificParameter("overflowNozzleIdMm", overflowNozzleIdMm);
    response.addSpecificParameter("rejectNozzleIdMm", rejectNozzleIdMm);
    response.addSpecificParameter("emptyVesselWeightKg", emptyVesselWeightKg);
    response.addSpecificParameter("linerWeightPerVesselKg", linerWeightPerVesselKg);
    response.addSpecificParameter("corrosionAllowanceMm", corrosionAllowanceMm);
    response.addSpecificParameter("jointEfficiency", vesselJointEfficiency);
    response.addSpecificParameter("allowableStressMPa", allowableStressMPa);

    return response;
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return getResponse().toJson();
  }

  // ---------------------------------------------------------------------------
  // GETTERS AND SETTERS
  // ---------------------------------------------------------------------------

  /**
   * Gets the vessel inner diameter.
   *
   * @return diameter in meters
   */
  public double getVesselInnerDiameterM() {
    return vesselInnerDiameterM;
  }

  /**
   * Gets the vessel wall thickness.
   *
   * @return thickness in mm
   */
  public double getVesselWallThicknessMm() {
    return vesselWallThicknessMm;
  }

  /**
   * Gets the vessel tangent-to-tangent length.
   *
   * @return length in meters
   */
  public double getVesselLengthM() {
    return vesselLengthM;
  }

  /**
   * Gets the number of vessels.
   *
   * @return number of pressure housings
   */
  public int getNumberOfVessels() {
    return numberOfVessels;
  }

  /**
   * Gets the inlet nozzle internal diameter.
   *
   * @return nozzle ID in mm
   */
  public double getInletNozzleIdMm() {
    return inletNozzleIdMm;
  }

  /**
   * Gets the overflow nozzle internal diameter.
   *
   * @return nozzle ID in mm
   */
  public double getOverflowNozzleIdMm() {
    return overflowNozzleIdMm;
  }

  /**
   * Gets the reject nozzle internal diameter.
   *
   * @return nozzle ID in mm
   */
  public double getRejectNozzleIdMm() {
    return rejectNozzleIdMm;
  }

  /**
   * Gets the empty vessel weight (per vessel).
   *
   * @return weight in kg
   */
  public double getEmptyVesselWeightKg() {
    return emptyVesselWeightKg;
  }

  /**
   * Gets the total liner weight per vessel.
   *
   * @return weight in kg
   */
  public double getLinerWeightPerVesselKg() {
    return linerWeightPerVesselKg;
  }

  /**
   * Gets the design pressure.
   *
   * @return pressure in barg
   */
  public double getDesignPressureBarg() {
    return designPressureBarg;
  }

  /**
   * Gets the high design temperature.
   *
   * @return temperature in Celsius
   */
  public double getDesignTemperatureHighC() {
    return designTemperatureHighC;
  }

  /**
   * Gets the low design temperature.
   *
   * @return temperature in Celsius
   */
  public double getDesignTemperatureLowC() {
    return designTemperatureLowC;
  }

  /**
   * Gets the head thickness.
   *
   * @return thickness in mm
   */
  public double getHeadThicknessMm() {
    return headThicknessMm;
  }

  /**
   * Sets the material grade and updates allowable stress.
   *
   * @param grade material designation (e.g. "SA-316L", "SA-316", "22Cr Duplex")
   */
  public void setMaterialGrade(String grade) {
    this.materialGrade = grade;
    // Update allowable stress for common grades
    if ("SA-316L".equals(grade) || "SA-316".equals(grade)) {
      allowableStressMPa = 115.0;
    } else if ("22Cr Duplex".equals(grade) || "SA-790".equals(grade)) {
      allowableStressMPa = 207.0;
    } else if ("SA-516-70".equals(grade)) {
      allowableStressMPa = 138.0;
    }
  }

  /**
   * Gets the material grade.
   *
   * @return material designation string
   */
  public String getMaterialGrade() {
    return materialGrade;
  }

  /**
   * Sets the corrosion allowance.
   *
   * @param caMm corrosion allowance in mm
   */
  public void setCorrosionAllowanceMm(double caMm) {
    this.corrosionAllowanceMm = caMm;
  }

  /**
   * Gets the corrosion allowance.
   *
   * @return corrosion allowance in mm
   */
  public double getCorrosionAllowanceMm() {
    return corrosionAllowanceMm;
  }

  /**
   * Sets the design pressure margin factor.
   *
   * @param factor margin factor (e.g. 1.10 for 10%)
   */
  public void setDesignPressureMarginFactor(double factor) {
    this.designPressureMarginFactor = factor;
  }

  /**
   * Sets the allowable stress at design temperature.
   *
   * @param stressMPa allowable stress in MPa
   */
  public void setAllowableStressMPa(double stressMPa) {
    this.allowableStressMPa = stressMPa;
  }

  /**
   * Gets the allowable stress.
   *
   * @return stress in MPa
   */
  public double getAllowableStressMPa() {
    return allowableStressMPa;
  }

  /**
   * Gets a summary map of the hydrocyclone mechanical design results.
   *
   * @return map of design parameter names to values
   */
  public Map<String, Object> getHydrocycloneDesignSummary() {
    Map<String, Object> summary = new LinkedHashMap<String, Object>();
    summary.put("designCode", designCode);
    summary.put("materialGrade", materialGrade);
    summary.put("designPressureBarg", designPressureBarg);
    summary.put("designTemperatureHighC", designTemperatureHighC);
    summary.put("designTemperatureLowC", designTemperatureLowC);
    summary.put("numberOfVessels", numberOfVessels);
    summary.put("linersPerVessel", linersPerVessel);
    summary.put("totalActiveLiners", totalActiveLiners);
    summary.put("spareLiners", spareLiners);
    summary.put("vesselInnerDiameterMm", vesselInnerDiameterM * 1000.0);
    summary.put("vesselWallThicknessMm", vesselWallThicknessMm);
    summary.put("headThicknessMm", headThicknessMm);
    summary.put("vesselLengthM", vesselLengthM);
    summary.put("inletNozzleIdMm", inletNozzleIdMm);
    summary.put("overflowNozzleIdMm", overflowNozzleIdMm);
    summary.put("rejectNozzleIdMm", rejectNozzleIdMm);
    summary.put("emptyVesselWeightKg", emptyVesselWeightKg);
    summary.put("totalPackageWeightKg", getWeightTotal());
    if (ratedLiquidFlowPerLinerM3h > 0.0) {
      summary.putAll(linerBasis());
    }
    return summary;
  }

  /**
   * Returns the rated liquid-liner basis and the operating point used for the selection.
   *
   * @return unit-labelled design parameters
   */
  private Map<String, Object> linerBasis() {
    Map<String, Object> basis = new java.util.LinkedHashMap<String, Object>();
    basis.put("operatingLiquidFlowM3h", operatingLiquidFlowM3h);
    basis.put("designLiquidFlowM3h", operatingLiquidFlowM3h * linerFlowFactor);
    basis.put("ratedLiquidFlowPerLinerM3h", ratedLiquidFlowPerLinerM3h);
    basis.put("availablePressureDropBar", availablePressureDropBar);
    basis.put("minimumPressureDropBar", minimumInletToUnderflowDropBar);
    basis.put("inletFreeGasVolumeFraction", inletFreeGasFraction);
    basis.put("maximumFreeGasVolumeFraction", maximumFreeGasFraction);
    basis.put("designRejectFraction", designRejectFraction);
    return basis;
  }

}

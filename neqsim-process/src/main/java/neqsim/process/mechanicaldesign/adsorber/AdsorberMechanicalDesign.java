package neqsim.process.mechanicaldesign.adsorber;

import neqsim.process.costestimation.adsorber.PSACostEstimate;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.adsorber.AdsorptionBed;
import neqsim.process.equipment.adsorber.PressureSwingAdsorptionBed;
import neqsim.process.equipment.adsorber.SimpleAdsorber;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.MechanicalDesign;
import neqsim.process.mechanicaldesign.designstandards.PressureVesselDesignStandard;

/**
 * Preliminary vessel sizing for a single adsorption bed. Uses its configured packed geometry, or active transfer height
 * and a specified superficial velocity for the simplified contact model.
 *
 * @author Even Solbraa
 * @version 2.0
 */
public class AdsorberMechanicalDesign extends MechanicalDesign {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Required pressure difference across the shell, in bar. */
  private double differentialPressureBar;
  /** Vessel length allowance outside the active bed, in metres. */
  private double endAllowanceM;
  /** Design superficial gas velocity for the simplified contact model, in m/s. */
  private double designVelocity;

  /**
   * Binds this design and its single-bed cost model to the process unit.
   *
   * @param equipment adsorption bed or simplified adsorber
   */
  public AdsorberMechanicalDesign(ProcessEquipmentInterface equipment) {
    super(equipment);
    PSACostEstimate estimate = new PSACostEstimate(this);
    estimate.setNumberOfBeds(1);
    costEstimate = estimate;
  }

  /**
   * Sets the design basis for the vessel shell.
   *
   * @param differentialPressureBar internal design pressure above external pressure in bar
   * @param endAllowanceM total tangent length in addition to the active bed, m
   */
  public void setVesselBasis(double differentialPressureBar, double endAllowanceM) {
    if (!(differentialPressureBar > 0.0 && endAllowanceM >= 0.0) || !Double.isFinite(differentialPressureBar)
        || !Double.isFinite(endAllowanceM)) {
      throw new IllegalArgumentException("Positive design pressure and non-negative end allowance required");
    }
    this.differentialPressureBar = differentialPressureBar;
    this.endAllowanceM = endAllowanceM;
  }

  /**
   * Sets the inlet superficial gas velocity for the simplified transfer-unit model.
   *
   * @param velocity project hydraulic basis in m/s at actual inlet conditions
   */
  public void setDesignSuperficialVelocity(double velocity) {
    if (!Double.isFinite(velocity) || velocity <= 0.0) {
      throw new IllegalArgumentException("Positive finite superficial velocity required in m/s");
    }
    designVelocity = velocity;
  }

  /**
   * Applies the legacy separator geometry when this design is attached to a separator.
   *
   * <p>
   * For adsorption equipment, retains the inherited design-specification behavior.
   */
  @Override
  public void setDesign() {
    if (getProcessEquipment() instanceof Separator) {
      Separator separator = (Separator) getProcessEquipment();
      separator.setInternalDiameter(innerDiameter);
      separator.setSeparatorLength(tantanLength);
      separator.setGeometrySpecified(false, false);
    } else {
      super.setDesign();
    }
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    super.calcDesign();
    StreamInterface feed;
    double diameter;
    double packedHeight;
    double adsorbentMass = 0.0;
    ProcessEquipmentInterface equipment = getProcessEquipment();
    if (equipment instanceof AdsorptionBed) {
      AdsorptionBed bed = (AdsorptionBed) equipment;
      feed = bed.getInletStream();
      diameter = bed.getBedDiameter();
      packedHeight = bed.getBedLength();
      adsorbentMass = bed.getAdsorbentMass();
    } else {
      SimpleAdsorber unit = (SimpleAdsorber) equipment;
      feed = unit.getInStream(0);
      if (feed == null || !(designVelocity > 0.0) || feed.getThermoSystem().getNumberOfPhases() != 1
          || !feed.getThermoSystem().hasPhaseType("gas")) {
        throw new IllegalStateException(
            "The simplified adsorber needs a single-gas-phase inlet and design superficial velocity");
      }
      diameter = Math.sqrt(4.0 * feed.getFlowRate("m3/sec") / (Math.PI * designVelocity));
      packedHeight = unit.getHTU() * unit.getNTU();
    }
    if (feed == null || differentialPressureBar <= 0.0 || differentialPressureBar < feed.getPressure("bara") - 1.01325
        || !Double.isFinite(packedHeight) || packedHeight <= 0.0 || !Double.isFinite(adsorbentMass)
        || adsorbentMass < 0.0) {
      throw new IllegalStateException(
          "Specify a bed geometry and vessel pressure basis covering the operating condition");
    }
    PressureVesselDesignStandard standard = (PressureVesselDesignStandard) getDesignStandard()
        .get("pressure vessel design code");
    double thickness = standard.calcWallThickness(diameter, differentialPressureBar);
    double length = packedHeight + endAllowanceM;
    double shell = PressureVesselDesignStandard.estimateShellAndHeadsMass(diameter, length, thickness, 7850.0);
    innerDiameter = diameter;
    outerDiameter = diameter + 2.0 * thickness;
    tantanLength = length;
    wallThickness = thickness;
    setWeigthVesselShell(shell);
    setWeightTotal(shell + adsorbentMass);
    setVolumeTotal(Math.PI / 4.0 * diameter * diameter * length);
    if (equipment instanceof AdsorptionBed) {
      PSACostEstimate estimate = (PSACostEstimate) costEstimate;
      estimate.setSorbentMassPerBedKg(adsorbentMass);
      if (equipment instanceof PressureSwingAdsorptionBed) {
        estimate.setSorbent(((PressureSwingAdsorptionBed) equipment).getSorbent());
      }
    }
  }
}

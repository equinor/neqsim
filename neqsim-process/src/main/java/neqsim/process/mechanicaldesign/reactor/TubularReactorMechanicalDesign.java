package neqsim.process.mechanicaldesign.reactor;

import java.util.Locale;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.reactor.ReactorTubeGeometry;
import neqsim.process.mechanicaldesign.EquipmentBoundMechanicalDesign;
import neqsim.process.mechanicaldesign.PartialEquipmentDesign;

/**
 * Active reaction volume, heat-transfer area and optional alloy takeoff for parallel reactor tubes. The reported
 * diameter and length apply to one tube. The volume, area and mass cover all tubes.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public class TubularReactorMechanicalDesign extends EquipmentBoundMechanicalDesign implements PartialEquipmentDesign {
  private static final long serialVersionUID = 1000L;
  private int tubeCount;
  private double insideAreaM2;
  private double stockThicknessM;
  private double stockDensityKgM3;

  /**
   * Connects the design to the tube geometry used in the process calculation.
   *
   * @param unit equipment implementing the process tube geometry
   * @throws IllegalArgumentException if the equipment does not provide parallel tube geometry
   */
  public TubularReactorMechanicalDesign(ProcessEquipmentInterface unit) {
    super(requireTubeGeometry(unit));
    setVolumeTotal(0.0);
  }

  /**
   * Validates the equipment before the superclass constructor initializes design data.
   *
   * @param unit candidate process equipment
   * @return validated process equipment
   * @throws IllegalArgumentException if the equipment does not provide parallel tube geometry
   */
  private static ProcessEquipmentInterface requireTubeGeometry(ProcessEquipmentInterface unit) {
    if (!(unit instanceof ReactorTubeGeometry)) {
      throw new IllegalArgumentException("Parallel reactor tube geometry is required");
    }
    return unit;
  }

  /**
   * Supplies the selected tube stock for a metal takeoff. High-temperature stress and creep qualification are separate
   * design inputs.
   *
   * @param thicknessMm nominal wall thickness in mm
   * @param densityKgM3 alloy density in kg/m3
   */
  public void setTubeStock(double thicknessMm, double densityKgM3) {
    requirePositive(thicknessMm, "tube stock thickness");
    requirePositive(densityKgM3, "tube stock density");
    stockThicknessM = thicknessMm / 1000.0;
    stockDensityKgM3 = densityKgM3;
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    setInnerDiameter(0.0);
    setOuterDiameter(0.0);
    setTantanLength(0.0);
    setWallThickness(0.0);
    setWeightTotal(0.0);
    setVolumeTotal(0.0);
    insideAreaM2 = 0.0;
    tubeCount = 0;
    ReactorTubeGeometry tubes = (ReactorTubeGeometry) getProcessEquipment();
    double diameter = tubes.getTubeInsideDiameterM();
    double length = tubes.getTubeLengthM();
    int count = tubes.getNumberOfTubes();
    requirePositive(diameter, "tube inside diameter");
    requirePositive(length, "active tube length");
    requirePositive(count, "parallel tube count");
    tubeCount = count;
    setInnerDiameter(diameter);
    setTantanLength(length);
    insideAreaM2 = count * Math.PI * diameter * length;
    setVolumeTotal(insideAreaM2 * diameter / 4.0);
    if (stockThicknessM > 0.0) {
      setWallThickness(stockThicknessM);
      setOuterDiameter(diameter + 2.0 * stockThicknessM);
      setWeightTotal(count * Math.PI * (diameter + stockThicknessM) * stockThicknessM * length * stockDensityKgM3);
    }
  }

  /**
   * Determines the minimum parallel count for the specified active volume at the current tube size. Leaves the
   * configured flowsheet unchanged.
   *
   * @param requiredVolumeM3 total active reaction volume in cubic metres
   * @return rounded-up number of parallel tubes
   */
  public int tubesForRequiredVolume(double requiredVolumeM3) {
    requirePositive(requiredVolumeM3, "required volume");
    ReactorTubeGeometry tubes = (ReactorTubeGeometry) getProcessEquipment();
    double diameter = tubes.getTubeInsideDiameterM();
    double length = tubes.getTubeLengthM();
    requirePositive(diameter, "tube inside diameter");
    requirePositive(length, "active tube length");
    double count = Math.ceil(requiredVolumeM3 / (Math.PI * diameter * diameter * length / 4.0));
    if (count > Integer.MAX_VALUE) {
      throw new IllegalArgumentException("Required tube count exceeds supported range");
    }
    return (int) count;
  }

  /**
   * Returns the total inside lateral heat-transfer area.
   *
   * @return inside area of the active tubes in square metres
   */
  public double getInsideAreaM2() {
    return insideAreaM2;
  }

  /**
   * Checks positive finite design quantities.
   *
   * @param value candidate scalar
   * @param name quantity for diagnostics
   */
  private static void requirePositive(double value, String name) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(name + " must be finite and positive");
    }
  }

  /** {@inheritDoc} */
  @Override
  public String getScopeDescription() {
    return "Active reactor tubes only. Headers, supports, shell, refractory, burners, creep design and installed package weight and price require separate engineering.";
  }

  /** {@inheritDoc} */
  @Override
  public String getSizeDescription() {
    if (insideAreaM2 <= 0.0) {
      return "";
    }
    return String.format(Locale.ROOT, "%d tubes, %.3g m ID x %.3g m active length, %.3g m2 inside area", tubeCount,
        getInnerDiameter(), getTantanLength(), insideAreaM2);
  }
}

package neqsim.process.mechanicaldesign.separator;

import neqsim.blackoil.BlackOilFlashResult;
import neqsim.process.equipment.blackoil.BlackOilSeparator;
import neqsim.process.fielddevelopment.evaluation.SeparatorSizingCalculator;
import neqsim.process.mechanicaldesign.EquipmentBoundMechanicalDesign;
import neqsim.process.mechanicaldesign.designstandards.PressureVesselDesignStandard;

/**
 * Hydraulic and shell screening for a horizontal black-oil separator. Gas area at half-full conditions and summed
 * oil/water residence inventories independently constrain a cylindrical barrel with the selected L/D. Dry weight covers
 * the shell and two 2:1 ellipsoidal heads at estimated shell thickness.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class BlackOilSeparatorMechanicalDesign extends EquipmentBoundMechanicalDesign {
  /** Serialization version identifier. */
  private static final long serialVersionUID = 1000L;

  /** Time basis represented by the black-oil standard volumes, in seconds. */
  private double periodSeconds;

  /** Souders-Brown gas-load factor used for gas-capacity screening, in m/s. */
  private double gasLoadFactor;

  /** Required oil-phase residence time, in seconds. */
  private double oilResidenceSeconds;

  /** Required water-phase residence time, in seconds. */
  private double waterResidenceSeconds;

  /** Ratio of vessel tangent length to internal diameter. */
  private double lengthToDiameter;

  /** Internal design differential pressure, in bar. */
  private double designDifferentialBar;

  /**
   * Constructs a design bound to a black-oil separator.
   *
   * @param separator process model supplying the flashed phase volumes and densities
   */
  public BlackOilSeparatorMechanicalDesign(BlackOilSeparator separator) {
    super(separator);
  }

  /**
   * Supplies the volume time basis and hydraulic criteria. Black-oil flash results are inventories, so a time basis is
   * needed to derive actual volumetric rates.
   *
   * @param periodSeconds seconds represented by the standard volumes entered into the black-oil model
   * @param gasLoadFactor Souders-Brown gas load factor for the service and internals, m/s
   * @param oilResidenceSeconds oil-phase design residence time, seconds
   * @param waterResidenceSeconds water-phase design residence time, seconds
   * @param lengthToDiameter tangent length divided by internal diameter
   * @param designDifferentialBar internal design pressure above external pressure in bar
   */
  public void setSizingBasis(double periodSeconds, double gasLoadFactor, double oilResidenceSeconds,
      double waterResidenceSeconds, double lengthToDiameter, double designDifferentialBar) {
    for (double value : new double[] {periodSeconds, gasLoadFactor, oilResidenceSeconds, waterResidenceSeconds,
        lengthToDiameter, designDifferentialBar}) {
      if (!Double.isFinite(value) || value <= 0.0) {
        throw new IllegalArgumentException("Black-oil sizing inputs must be finite and positive");
      }
    }
    this.periodSeconds = periodSeconds;
    this.gasLoadFactor = gasLoadFactor;
    this.oilResidenceSeconds = oilResidenceSeconds;
    this.waterResidenceSeconds = waterResidenceSeconds;
    this.lengthToDiameter = lengthToDiameter;
    this.designDifferentialBar = designDifferentialBar;
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    super.calcDesign();
    BlackOilSeparator unit = (BlackOilSeparator) getProcessEquipment();
    BlackOilFlashResult flash = unit.getLastFlashResult();
    if (periodSeconds <= 0.0 || flash == null) {
      throw new IllegalStateException("Run the black-oil separator and supply its hydraulic and pressure design basis");
    }
    if (designDifferentialBar < unit.getOutletPressure() - 1.01325) {
      throw new IllegalArgumentException("Design differential pressure below the separator operating gauge pressure");
    }
    double liquidDensity = flash.V_o > 0.0 ? flash.rho_o : flash.rho_w;
    if (flash.V_w > 0.0) {
      liquidDensity = Math.min(liquidDensity, flash.rho_w);
    }
    if (!(flash.V_o + flash.V_w > 0.0 && flash.V_g > 0.0 && liquidDensity > flash.rho_g && flash.rho_g > 0.0)) {
      throw new IllegalStateException("The horizontal separation screen requires positive gas and liquid loads");
    }
    double gasVelocity = new SeparatorSizingCalculator().soudersbrownGasVelocity(gasLoadFactor, liquidDensity,
        flash.rho_g);
    double gasArea = flash.V_g / periodSeconds / gasVelocity;
    double gasDiameter = Math.sqrt(8.0 * gasArea / Math.PI);
    double inventory = (flash.V_o * oilResidenceSeconds + flash.V_w * waterResidenceSeconds) / periodSeconds;
    double liquidDiameter = Math.cbrt(8.0 * inventory / (Math.PI * lengthToDiameter));
    double diameter = Math.max(gasDiameter, liquidDiameter);
    double length = lengthToDiameter * diameter;
    PressureVesselDesignStandard standard = (PressureVesselDesignStandard) getDesignStandard()
        .get("pressure vessel design code");
    double thickness = standard.calcWallThickness(diameter, designDifferentialBar);
    if (!(diameter > 0.0 && thickness > 0.0) || !Double.isFinite(diameter) || !Double.isFinite(thickness)) {
      throw new IllegalStateException("Black-oil separator geometry or shell thickness outside the design range");
    }
    innerDiameter = diameter;
    outerDiameter = diameter + 2.0 * thickness;
    tantanLength = length;
    wallThickness = thickness;
    double steelMass = PressureVesselDesignStandard.estimateShellAndHeadsMass(diameter, length, thickness, 7850.0);
    setWeigthVesselShell(steelMass);
    setWeightTotal(steelMass);
    setVolumeTotal(Math.PI / 4.0 * diameter * diameter * length);
  }
}

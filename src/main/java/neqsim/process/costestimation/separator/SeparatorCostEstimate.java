package neqsim.process.costestimation.separator;

import neqsim.process.costestimation.CostEstimationCalculator;
import neqsim.process.costestimation.UnitCostEstimateBaseClass;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesign;

/**
 * Cost estimation class for separators.
 *
 * <p>
 * This class provides separator-specific cost estimation methods using chemical engineering cost correlations for
 * pressure vessels.
 * </p>
 *
 * @author ESOL
 * @version 2.0
 */
public class SeparatorCostEstimate extends UnitCostEstimateBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1001L;

  /**
   * Constructor for SeparatorCostEstimate.
   *
   * @param mechanicalEquipment a {@link neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesign} object
   */
  public SeparatorCostEstimate(SeparatorMechanicalDesign mechanicalEquipment) {
    super(mechanicalEquipment);
    setEquipmentType("vessel");
  }

  /** {@inheritDoc} */
  @Override
  protected double calcPurchasedEquipmentCost() {
    if (mechanicalEquipment == null) {
      return 0.0;
    }

    SeparatorMechanicalDesign sepMecDesign = (SeparatorMechanicalDesign) mechanicalEquipment;

    // Use the vessel internal volume (m3) as the Turton capacity basis. Feeding shell
    // weight (kg) into the vertical-vessel coefficients over-estimates large vessels by
    // an order of magnitude, so derive the volume from the sized diameter and length.
    double diameter = sepMecDesign.getInnerDiameter();
    double length = sepMecDesign.getTantanLength();
    double volume = 0.0;
    if (diameter > 0 && length > 0) {
      volume = Math.PI * Math.pow(diameter / 2.0, 2.0) * length;
    }
    if (volume <= 0) {
      volume = sepMecDesign.getVolumeTotal();
    }
    if (volume <= 0) {
      return 0.0;
    }

    Separator separator = (Separator) sepMecDesign.getProcessEquipment();
    if ("horizontal".equalsIgnoreCase(separator.getOrientation())) {
      return getCostCalculator().calcHorizontalVesselCostByVolume(volume);
    }
    return getCostCalculator().calcVerticalVesselCostByVolume(volume);
  }

  /**
   * Returns the Turton bare-module cost of the vessel with the horizontal or vertical vessel constants B1 and B2. The
   * pressure factor is the ratio of the designed wall (actual material allowable stress and joint efficiency) to
   * Turton's 6.3 mm base wall; without a designed wall, Turton's factor from design pressure and diameter is used.
   *
   * @param purchasedCost carbon-steel purchased cost at ambient pressure
   * @param designPressure design pressure in bara
   * @return bare-module cost
   */
  @Override
  protected double calcBareModuleCost(double purchasedCost, double designPressure) {
    SeparatorMechanicalDesign sepMecDesign = (SeparatorMechanicalDesign) mechanicalEquipment;
    boolean horizontal = false;
    if (sepMecDesign.getProcessEquipment() instanceof Separator) {
      horizontal = "horizontal".equalsIgnoreCase(((Separator) sepMecDesign.getProcessEquipment()).getOrientation());
    }
    double wall = sepMecDesign.getWallThickness();
    if (wall > 0 && !Double.isNaN(wall)) {
      double fp = CostEstimationCalculator.getVesselPressureFactorFromWall(wall);
      return getCostCalculator().calcBareModuleCost(purchasedCost, fp, getCostCalculator().getMaterialFactor(),
          horizontal ? 1.49 : 2.25, horizontal ? 1.52 : 1.82);
    }
    return getCostCalculator().calcVesselBareModuleCost(purchasedCost, designPressure - 1.01325,
        sepMecDesign.getInnerDiameter(), horizontal);
  }

  /** {@inheritDoc} */
  @Override
  public double getTotalCost() {
    if (totalModuleCost > 0) {
      return totalModuleCost;
    }

    SeparatorMechanicalDesign sepMecDesign = (SeparatorMechanicalDesign) mechanicalEquipment;

    sepMecDesign.getWeightTotal();
    sepMecDesign.getVolumeTotal();

    // Calculate cost estimate if not already done
    if (purchasedEquipmentCost <= 0) {
      calculateCostEstimate();
    }

    return totalModuleCost;
  }
}

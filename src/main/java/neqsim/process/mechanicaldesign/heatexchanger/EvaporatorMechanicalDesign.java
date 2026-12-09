package neqsim.process.mechanicaldesign.heatexchanger;

import neqsim.process.equipment.heatexchanger.MultiEffectEvaporator;
import neqsim.process.mechanicaldesign.MechanicalDesign;

/**
 * Required heat-transfer surface for the effects of a multi-effect evaporator. This preliminary thermal calculation
 * requires effect duties and corrected driving temperatures. A pressure boundary design, an installed tube layout and a
 * supplier bid require additional information.
 *
 * @author NeqSim team
 * @version 1.0
 */
public class EvaporatorMechanicalDesign extends MechanicalDesign {
  private static final long serialVersionUID = 1000L;

  /**
   * Connects the design to the evaporator and its configured thermal basis.
   *
   * @param evaporator process equipment being sized
   */
  public EvaporatorMechanicalDesign(MultiEffectEvaporator evaporator) {
    super(evaporator);
  }

  /** {@inheritDoc} */
  @Override
  public double getHeatTransferArea() {
    return ((MultiEffectEvaporator) getProcessEquipment()).getTotalHeatTransferArea();
  }

  /**
   * Checks the effect duty and driving-temperature basis before issuing a thermal design.
   *
   * @throws IllegalStateException if no finite positive area can be obtained from the basis
   */
  @Override
  public void calcDesign() {
    double area = getHeatTransferArea();
    if (!Double.isFinite(area) || area <= 0.0) {
      throw new IllegalStateException("Specify duty and effective temperature approach for every evaporator effect");
    }
    super.calcDesign();
  }
}

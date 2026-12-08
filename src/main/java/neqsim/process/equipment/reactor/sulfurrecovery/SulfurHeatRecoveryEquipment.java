package neqsim.process.equipment.reactor.sulfurrecovery;

import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.heatexchanger.UtilityStreamSpecification;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.heatexchanger.HeatExchangerMechanicalDesign;

/**
 * Sulfur-service tubular exchanger with an independently configured utility-side sizing basis.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public abstract class SulfurHeatRecoveryEquipment extends TwoPortEquipment {
  private static final long serialVersionUID = 1L;
  private UtilityStreamSpecification utilitySpecification;
  private HeatExchangerMechanicalDesign mechanicalDesign;

  /**
   * Creates an unconnected heat-recovery unit.
   *
   * @param name equipment name
   */
  protected SulfurHeatRecoveryEquipment(String name) {
    super(name);
  }

  /**
   * Creates a heat-recovery unit with a process inlet.
   *
   * @param name equipment name
   * @param inlet process inlet
   */
  protected SulfurHeatRecoveryEquipment(String name, StreamInterface inlet) {
    super(name, inlet);
  }

  /**
   * Returns the signed duty from the last process solution, negative for heat removal.
   *
   * @param unit W, kW or MW
   * @return signed process heat duty in the requested units
   */
  public abstract double getHeatDuty(String unit);

  /**
   * Accesses the utility-side supply/return temperatures and overall service heat transfer coefficient.
   *
   * @return persistent user sizing basis
   */
  public UtilityStreamSpecification getUtilitySpecification() {
    if (utilitySpecification == null) {
      utilitySpecification = new UtilityStreamSpecification();
    }
    return utilitySpecification;
  }

  /** {@inheritDoc} */
  @Override
  public HeatExchangerMechanicalDesign getMechanicalDesign() {
    initMechanicalDesign();
    return mechanicalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    if (mechanicalDesign == null) {
      mechanicalDesign = new HeatExchangerMechanicalDesign(this);
    }
  }
}

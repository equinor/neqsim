package neqsim.process.equipment.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.splitter.Splitter;

/**
 * Withdraws the fuel gas demand of a {@link FuelGasSystem} from the process.
 *
 * <p>
 * The fuel is taken from one outlet of a splitter. The amount depends on turbine load, and the load depends on the gas
 * that is left for compression, so the withdrawal is a loop in the flowsheet. This unit sets the splitter flow to the
 * demand on each pass, and {@link neqsim.process.processmodel.ProcessSystem} repeats the passes until the flow is
 * settled, as for any {@link Adjuster}. The withdrawal is only a few percent of the gas, so a few passes are enough.
 * </p>
 *
 * <p>
 * In a dynamic run the withdrawal follows the demand from the previous time step. Use a splitter in
 * {@link Splitter.TransientSplitMode#PRESCRIBED_SPLIT} mode, or leave it in steady-state calculation.
 * </p>
 *
 * <pre>{@code
 * Splitter takeOff = new Splitter("fuel take-off", exportGas, 2);
 * FuelGasSystem fuel = new FuelGasSystem("fuel gas", takeOff.getSplitStream(1));
 * GasTurbineUnit turbine = new GasTurbineUnit("GT", fuel.getOutletStream(), GasTurbineCatalog.get("LM2500"));
 * turbine.addPowerConsumer(compressor);
 * fuel.addConsumer(turbine);
 * FuelGasBalance balance = new FuelGasBalance("fuel balance", fuel, takeOff, 1);
 * }</pre>
 *
 * @author neqsim
 * @version 1.0
 */
public class FuelGasBalance extends Adjuster {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Withdrawal used on the first pass, before any demand has been calculated, as fraction of the splitter inlet. */
  private static final double INITIAL_FRACTION = 0.01;
  /** Flow kept when no fuel is used, so that the fuel gas state stays defined, in kg/hr. */
  private static final double MINIMUM_FLOW = 1.0e-3;

  private final FuelGasSystem fuelGasSystem;
  private final Splitter splitter;
  private final int outletIndex;
  private double shortfall = 0.0;

  /**
   * Create a fuel gas balance.
   *
   * @param name unit name
   * @param fuelGasSystem fuel system fed from the splitter outlet
   * @param splitter splitter in the process gas line; one with more than two outlets needs prescribed flow rates
   * @param outletIndex splitter outlet that feeds the fuel system
   */
  public FuelGasBalance(String name, FuelGasSystem fuelGasSystem, Splitter splitter, int outletIndex) {
    super(name);
    if (outletIndex < 0 || outletIndex >= splitter.getSplitNumber()
        || fuelGasSystem.getInletStream() != splitter.getSplitStream(outletIndex)) {
      throw new IllegalArgumentException(
          "The fuel gas system must be fed from outlet " + outletIndex + " of splitter " + splitter.getName());
    }
    if (splitter.getFlowRates() == null && splitter.getSplitNumber() != 2) {
      throw new IllegalArgumentException("Set flow rates on splitter " + splitter.getName()
          + " first; only a splitter with two outlets has a defined remainder");
    }
    this.fuelGasSystem = fuelGasSystem;
    this.splitter = splitter;
    this.outletIndex = outletIndex;
    fuelGasSystem.setInletFlowControlled(true);
    setTargetEquipment(fuelGasSystem);
    setAdjustedEquipment(splitter);
    setTolerance(1.0e-5);
    if (splitter.getFlowRates() == null) {
      double[] factors = new double[2];
      factors[outletIndex] = INITIAL_FRACTION;
      factors[1 - outletIndex] = 1.0 - INITIAL_FRACTION;
      splitter.setSplitFactors(factors);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    if (!isActive()) {
      setCalculationIdentifier(id);
      return;
    }
    double demand = fuelGasSystem.getRequiredInletFlow();
    double withdrawn = splitter.getSplitStream(outletIndex).getFlowRate("kg/hr");
    double available = splitter.getInletStream().getFlowRate("kg/hr");
    shortfall = Math.max(0.0, demand - available);
    double target = Math.min(Math.max(demand, MINIMUM_FLOW), available);
    setError((target - withdrawn) / Math.max(1.0, target));

    double[] flows = splitter.getFlowRates();
    String unit = splitter.getFlowUnit();
    if (flows == null) {
      flows = new double[splitter.getSplitNumber()];
      Arrays.fill(flows, Splitter.REMAINDER);
      unit = "kg/hr";
    } else if (!"kg/hr".equals(unit)) {
      // Other prescribed outlets keep their flow; only the unit is converted.
      double kgPerUnit = available / splitter.getInletStream().getFlowRate(unit);
      for (int i = 0; i < flows.length; i++) {
        flows[i] = flows[i] == Splitter.REMAINDER ? Splitter.REMAINDER : flows[i] * kgPerUnit;
      }
      unit = "kg/hr";
    }
    if (!solved()) {
      flows[outletIndex] = target;
      splitter.setFlowRates(flows, unit);
    }
    setCalculationIdentifier(id);
  }

  /** {@inheritDoc} */
  @Override
  public List<ProcessEquipmentInterface> getSignalSources() {
    // The demand is known after the turbines have run.
    return new ArrayList<ProcessEquipmentInterface>(fuelGasSystem.getTurbines());
  }

  /**
   * Get demand that the splitter inlet flow cannot cover.
   *
   * @return missing gas in kg/hr
   */
  public double getShortfall() {
    return shortfall;
  }

  /**
   * Get the gas withdrawn from the process.
   *
   * @return flow in kg/hr
   */
  public double getWithdrawnFlow() {
    return splitter.getSplitStream(outletIndex).getFlowRate("kg/hr");
  }

  /** {@inheritDoc} */
  @Override
  public neqsim.util.validation.ValidationResult validateSetup() {
    // The constructor has already checked the connections that a general adjuster needs to validate.
    return new neqsim.util.validation.ValidationResult(getName());
  }
}

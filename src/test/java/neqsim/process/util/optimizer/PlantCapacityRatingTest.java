package neqsim.process.util.optimizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.fielddevelopment.integrated.SupplyCapacityBalance;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.optimizer.PlantCapacityRating.Capacity;
import neqsim.process.util.optimizer.PlantCapacityRating.Status;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Tests the plant rating against direct process solutions. */
class PlantCapacityRatingTest {
  private ProcessSystem plant;
  private Stream feed;
  private ThrottlingValve inlet;
  private Compressor compressor;
  private Pump pump;

  /** Builds a separator with a gas compressor and an oil pump. */
  @BeforeEach
  void buildPlant() {
    SystemInterface fluid = new SystemSrkEos(323.15, 60.0);
    fluid.addComponent("methane", 0.70);
    fluid.addComponent("propane", 0.10);
    fluid.addComponent("n-heptane", 0.20);
    fluid.setMixingRule("classic");
    feed = new Stream("feed", fluid);
    feed.setFlowRate(100000.0, "kg/hr");
    inlet = new ThrottlingValve("inlet valve", feed);
    inlet.setOutletPressure(30.0);
    Separator separator = new Separator("HP separator", inlet.getOutletStream());
    compressor = new Compressor("gas compressor", separator.getGasOutStream());
    compressor.setOutletPressure(90.0);
    pump = new Pump("oil pump", separator.getLiquidOutStream());
    pump.setOutletPressure(50.0);
    plant = new ProcessSystem();
    plant.add(feed);
    plant.add(inlet);
    plant.add(separator);
    plant.add(compressor);
    plant.add(pump);
    plant.run();
    limitTo(compressor, "driver power", () -> compressor.getPower("kW"), 1.4 * compressor.getPower("kW"));
    limitTo(pump, "pump flow", this::oilFlow, 1.7 * oilFlow());
  }

  /**
   * Leaves one enabled maximum constraint on a unit.
   *
   * @param unit equipment
   * @param name constraint name
   * @param value current value
   * @param limit design value
   */
  private static void limitTo(ProcessEquipmentInterface unit, String name, DoubleSupplier value, double limit) {
    for (CapacityConstraint constraint : unit.getCapacityConstraints().values()) {
      constraint.setEnabled(false);
    }
    unit.addCapacityConstraint(
        new CapacityConstraint(name, "", ConstraintType.DESIGN).setDesignValue(limit).setValueSupplier(value));
  }

  /**
   * Reads the compressed gas flow.
   *
   * @return gas flow in Sm3/day
   */
  private double gasFlow() {
    return compressor.getOutletStream().getFlowRate("Sm3/day");
  }

  /**
   * Reads the pumped oil flow.
   *
   * @return oil flow in kg/hr
   */
  private double oilFlow() {
    return pump.getOutletStream().getFlowRate("kg/hr");
  }

  /**
   * Creates a rating of the gas and oil services.
   *
   * @return rating
   */
  private PlantCapacityRating rating() {
    return new PlantCapacityRating(plant).addFeed(feed).addService("gas", this::gasFlow, "gas compressor")
        .addService("oil", this::oilFlow, "oil pump");
  }

  /** Power and flow are proportional to the feed at fixed pressures, so the capacities are known. */
  @Test
  void eachServiceIsRatedOnItsOwnEquipment() {
    double gas = gasFlow();
    double oil = oilFlow();
    Map<String, Capacity> capacities = rating().rate();
    Capacity gasCapacity = capacities.get("gas");
    assertEquals(Status.LIMITED, gasCapacity.getStatus());
    assertEquals(1.4 * gas, gasCapacity.getFlow(), 2.0e-3 * gas);
    assertEquals("gas compressor", gasCapacity.getLimitingEquipment());
    assertEquals("driver power", gasCapacity.getLimitingConstraint());
    assertTrue(gasCapacity.getUtilization() <= 1.0);
    assertEquals(1.7 * oil, capacities.get("oil").getFlow(), 2.0e-3 * oil);
    assertEquals(1.7, capacities.get("oil").getFeedScale(), 2.0e-3);
    assertEquals(100000.0, feed.getFlowRate("kg/hr"), 1.0e-6);
    assertEquals(gas, gasFlow(), 1.0e-6 * gas);
  }

  /** An overloaded plant is rated below its present feed. */
  @Test
  void overloadedPlantIsRatedDownwards() {
    feed.setFlowRate(250000.0, "kg/hr");
    plant.run();
    Capacity capacity = new PlantCapacityRating(plant).addFeed(feed).addService("plant", this::gasFlow).rate()
        .get("plant");
    assertEquals(140000.0 / 250000.0, capacity.getFeedScale(), 1.0e-3);
    assertEquals("gas compressor", capacity.getLimitingEquipment());
  }

  /** A minimum-flow limit that is broken at the present feed is cleared at a higher feed. */
  @Test
  void minimumFlowLimitIsClearedUpwards() {
    compressor.addCapacityConstraint(new CapacityConstraint("minimum flow", "kg/hr", ConstraintType.HARD)
        .setMinValue(115000.0).setValueSupplier(() -> feed.getFlowRate("kg/hr")));
    Capacity capacity = rating().rate().get("gas");
    assertEquals(Status.LIMITED, capacity.getStatus());
    assertEquals(1.4, capacity.getFeedScale(), 2.0e-3);
    assertEquals("driver power", capacity.getLimitingConstraint());
  }

  /** A higher separator pressure saves compression, and the curve works in the supply balance. */
  @Test
  void capacityFollowsSeparatorPressure() {
    double[] pressures = {20.0, 30.0, 40.0};
    List<Map<String, Capacity>> ratings = rating().rate(inlet::setOutletPressure, pressures);
    double[] gas = new double[pressures.length];
    for (int i = 0; i < gas.length; i++) {
      gas[i] = ratings.get(i).get("gas").getFlow();
    }
    assertTrue(gas[0] < gas[1] && gas[1] < gas[2]);
    // Direct check: at 20 bara the rated feed uses the full driver.
    inlet.setOutletPressure(20.0);
    feed.setFlowRate(100000.0 * ratings.get(0).get("gas").getFeedScale(), "kg/hr");
    plant.run();
    assertEquals(1.0, compressor.getMaxUtilization(), 2.0e-3);
    SupplyCapacityBalance.Result balance = SupplyCapacityBalance.maximiseRate(p -> 2.0 * gas[1] * (1.0 - p / 60.0),
        new SupplyCapacityBalance.PressureCapacityCurve(pressures, gas), 20.0, 40.0);
    assertEquals(gas[1], balance.getRate(), 1.0e-6 * gas[1]);
    assertEquals(30.0, balance.getPressure(), 1.0e-6);
  }

  /** Results without a constraint at 100 % say so. */
  @Test
  void unlimitedSurgeLimitedAndFailedCasesAreReported() {
    Capacity open = rating().setScaleRange(0.5, 1.2).rate().get("gas");
    assertEquals(Status.ABOVE_RANGE, open.getStatus());
    assertEquals(1.2, open.getFeedScale(), 1.0e-12);

    pump.addCapacityConstraint(new CapacityConstraint("minimum flow", "kg/hr", ConstraintType.HARD).setMinValue(1.0e9)
        .setValueSupplier(this::oilFlow));
    Capacity surge = rating().setScaleRange(0.5, 1.2).rate().get("oil");
    assertEquals(Status.NO_CAPACITY, surge.getStatus());
    assertTrue(Double.isNaN(surge.getFlow()));
    assertEquals("minimum flow", surge.getLimitingConstraint());

    limitTo(compressor, "no value", () -> feed.getFlowRate("kg/hr") > 125000.0 ? Double.NaN : 0.5, 1.0);
    Capacity failed = rating().rate().get("gas");
    assertEquals(Status.NOT_RESOLVED, failed.getStatus());
    assertEquals(1.25, failed.getFeedScale(), 1.0e-4);
    assertEquals("no value", failed.getLimitingConstraint());
  }

  /** Setup errors are refused before the plant is changed. */
  @Test
  void refusesInvalidSetup() {
    assertThrows(IllegalArgumentException.class,
        () -> new PlantCapacityRating(plant).addService("gas", this::gasFlow, "missing unit"));
    assertThrows(IllegalStateException.class, () -> new PlantCapacityRating(plant).rate());
    assertThrows(IllegalArgumentException.class, () -> new PlantCapacityRating(plant).setScaleRange(0.0, 2.0));
  }
}

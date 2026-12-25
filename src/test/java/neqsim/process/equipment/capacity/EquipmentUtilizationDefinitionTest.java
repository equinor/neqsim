package neqsim.process.equipment.capacity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.ejector.Ejector;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.powergeneration.GasTurbine;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.tank.Tank;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks that equipment capacity utilization is defined so that 100 % means "at the limit".
 *
 * @author neqsim
 * @version 1.0
 */
public class EquipmentUtilizationDefinitionTest {

  /**
   * Creates a run stream.
   *
   * @param name stream name
   * @param temperature temperature in Celsius
   * @param pressure pressure in bara
   * @param methane methane mole fraction
   * @param heavy nC10 mole fraction
   * @return the run stream
   */
  private Stream createStream(String name, double temperature, double pressure, double methane, double heavy) {
    SystemInterface fluid = new SystemSrkEos(273.15 + temperature, pressure);
    fluid.addComponent("methane", methane);
    if (heavy > 0.0) {
      fluid.addComponent("nC10", heavy);
    }
    fluid.setMixingRule("classic");
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(10000.0, "kg/hr");
    stream.run();
    return stream;
  }

  /** Approach utilization is the minimum allowed approach divided by the actual approach. */
  @Test
  public void approachTemperatureUtilizationIsMinimumOverActual() {
    Stream hot = createStream("hot", 100.0, 50.0, 1.0, 0.0);
    Stream cold = createStream("cold", 20.0, 50.0, 1.0, 0.0);
    HeatExchanger exchanger = new HeatExchanger("hx", hot, cold);
    exchanger.setUAvalue(100.0);
    exchanger.run();
    exchanger.setMinApproachTemperature(5.0);

    CapacityConstraint constraint = exchanger.getCapacityConstraints().get("approachTemperature");
    double approach = constraint.getCurrentValue();
    assertTrue(approach > 5.0, "approach " + approach);
    assertEquals(5.0 / approach, constraint.getUtilization(), 1.0e-9);
    assertEquals(5.0, constraint.getDisplayDesignValue(), 1.0e-9);
  }

  /** Residence time is a minimum requirement: more residence time means lower utilization. */
  @Test
  public void tankResidenceTimeIsAMinimumConstraint() {
    Tank tank = new Tank("tank", createStream("feed", 25.0, 10.0, 0.2, 0.8));
    tank.run();
    tank.setDesignResidenceTime(300.0);
    CapacityConstraint constraint = tank.getCapacityConstraints().get("residenceTime");

    assertTrue(constraint.isMinimumConstraint());
    double residenceTime = constraint.getCurrentValue();
    assertEquals(Math.min(300.0 / residenceTime, 9.99), constraint.getUtilization(), 1.0e-9);
  }

  /** A tank without liquid throughput has unlimited residence time and is not overloaded. */
  @Test
  public void tankWithoutLiquidFlowIsNotOverloadedOnResidenceTime() {
    Tank tank = new Tank("idle tank");
    tank.setDesignResidenceTime(300.0);
    CapacityConstraint constraint = tank.getCapacityConstraints().get("residenceTime");

    assertEquals(0.0, constraint.getUtilization(), 1.0e-9);
    assertFalse(constraint.isViolated());
  }

  /** Volume utilization compares liquid holdup, not the whole vessel volume, with the holdup at the highest level. */
  @Test
  public void tankVolumeUtilizationFollowsLiquidHoldup() {
    Tank tank = new Tank("tank", createStream("feed", 25.0, 10.0, 0.2, 0.8));
    tank.run();
    tank.autoSize(1.2);
    tank.run();

    JsonObject report = JsonParser.parseString(tank.getSizingReportJson()).getAsJsonObject();
    double liquidVolume = report.getAsJsonObject("dimensions").get("liquidVolume_m3").getAsDouble();
    double designVolume = report.getAsJsonObject("designValues").get("designVolume_m3").getAsDouble();
    CapacityConstraint constraint = tank.getCapacityConstraints().get("volumeUtilization");

    assertEquals(liquidVolume, constraint.getCurrentValue(), 1.0e-9);
    assertEquals(designVolume * tank.getMaxLiquidLevel(), constraint.getDesignValue(), 1.0e-9);
    // The sized geometry survives a new run: the design level leaves a margin to the highest allowed level.
    double expected = tank.getDesignLiquidLevel() / tank.getMaxLiquidLevel();
    assertEquals(expected, constraint.getUtilization(), 0.05);
    assertEquals(expected, tank.getCapacityConstraints().get("liquidLevel").getUtilization(), 0.05);
  }

  /** Auto-sizing an ejector leaves the same margin on compression ratio as on the flow quantities. */
  @Test
  public void ejectorAutoSizeAppliesSafetyFactorToCompressionRatio() {
    Stream motive = createStream("motive", 30.0, 30.0, 1.0, 0.0);
    Stream suction = createStream("suction", 20.0, 3.0, 1.0, 0.0);
    suction.setFlowRate(2000.0, "kg/hr");
    suction.run();
    Ejector ejector = new Ejector("ejector", motive, suction);
    ejector.setDischargePressure(6.0);
    ejector.run();
    ejector.autoSize(1.25);

    assertEquals(1.0 / 1.25, ejector.getCapacityConstraints().get("compressionRatio").getUtilization(), 1.0e-9);
  }

  /** A disabled heater constraint is excluded from bottleneck, maximum utilization and limit checks. */
  @Test
  public void heaterIgnoresDisabledConstraints() {
    Heater heater = new Heater("heater", createStream("feed", 20.0, 50.0, 1.0, 0.0));
    heater.setOutTemperature(80.0, "C");
    heater.run();
    heater.setMaxDesignDuty(Math.abs(heater.getDuty()) / 2.0);

    assertTrue(heater.isCapacityExceeded());
    assertTrue(heater.isHardLimitExceeded() || heater.getMaxUtilization() > 1.0);

    heater.disableAllConstraints();

    assertNull(heater.getBottleneckConstraint());
    assertEquals(0.0, heater.getMaxUtilization(), 1.0e-9);
    assertFalse(heater.isCapacityExceeded());
    assertFalse(heater.isHardLimitExceeded());
  }

  /** A disabled gas turbine constraint is excluded from bottleneck, maximum utilization and limit checks. */
  @Test
  public void gasTurbineIgnoresDisabledConstraints() {
    GasTurbine turbine = new GasTurbine("turbine");
    turbine.setRatedPower(1000.0);
    turbine.addCapacityConstraint(new CapacityConstraint("custom", "-", CapacityConstraint.ConstraintType.HARD)
        .setDesignValue(1.0).setMaxValue(1.0).setCurrentValue(2.0));

    assertTrue(turbine.isCapacityExceeded());
    assertTrue(turbine.isHardLimitExceeded());

    turbine.disableAllConstraints();

    assertNull(turbine.getBottleneckConstraint());
    assertEquals(0.0, turbine.getMaxUtilization(), 1.0e-9);
    assertFalse(turbine.isCapacityExceeded());
    assertFalse(turbine.isHardLimitExceeded());
  }

  /** The K-factor fallback capacity is a Souders-Brown gas rate, consistent with the separator utilization. */
  @Test
  public void separatorFallbackCapacityUsesSoudersBrownVelocity() {
    Separator separator = new Separator("separator", createStream("feed", 25.0, 50.0, 0.9, 0.1));
    separator.setInternalDiameter(1.5);
    separator.setOrientation("vertical");
    separator.setDesignGasLoadFactor(0.1);
    separator.run();
    assertEquals(0.0, separator.getMechanicalDesign().getMaxDesignGassVolumeFlow(), 1.0e-12);

    SystemInterface fluid = separator.getThermoSystem();
    double gasDensity = fluid.getPhase("gas").getPhysicalProperties().getDensity();
    double liquidDensity = fluid.getPhase("oil").getPhysicalProperties().getDensity();
    double expected = 0.1 * Math.sqrt((liquidDensity - gasDensity) / gasDensity) * Math.PI * 0.75 * 0.75 * 3600.0;

    assertEquals(expected, separator.getCapacityMax(), expected * 1.0e-9);
  }
}

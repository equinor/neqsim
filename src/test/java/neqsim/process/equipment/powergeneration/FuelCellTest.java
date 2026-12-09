package neqsim.process.equipment.powergeneration;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

public class FuelCellTest extends neqsim.NeqSimTest {
  static Stream fuel;
  static Stream oxidant;

  @BeforeAll
  static void setUp() {
    SystemSrkEos fuelSys = new SystemSrkEos(298.15, 1.0);
    fuelSys.addComponent("hydrogen", 2.0);
    fuel = new Stream("fuel", fuelSys);
    fuel.setFlowRate(1.0, "kg/hr");
    fuel.setTemperature(298.15, "K");
    fuel.setPressure(1.0, "bara");

    SystemSrkEos oxSys = new SystemSrkEos(298.15, 1.0);
    oxSys.addComponent("oxygen", 1.0);
    oxidant = new Stream("oxidant", oxSys);
    oxidant.setFlowRate(1.0, "kg/hr");
    oxidant.setTemperature(298.15, "K");
    oxidant.setPressure(1.0, "bara");
  }

  @Test
  void testRun() {
    fuel.run();
    oxidant.run();

    FuelCell cell = new FuelCell("cell", fuel, oxidant);
    cell.setEfficiency(0.5);
    cell.run();

    double reactedHydrogenMolS = 2.0 * oxidant.getFlowRate("mole/sec");
    assertEquals(0.5 * reactedHydrogenMolS * 241826.0, cell.getPower(), 1e-6);
    assertEquals(cell.getPower(), cell.getHeatLoss(), 1e-6);
    assertTrue(cell.getEnergyStream().getDuty() < 0.0);
    assertTrue(cell.getOutletStream().getFluid().hasComponent("water"));
  }

  /** A pure hydrogen feed without oxidant cannot generate electrical power. */
  @Test
  void fuelWithoutOxidantMakesNoPower() {
    fuel.run();
    FuelCell cell = new FuelCell("unfed oxidant", fuel, null);
    cell.run();
    assertEquals(0.0, cell.getPower(), 0.0);
    assertEquals(0.0, cell.getHeatLoss(), 0.0);
  }
}

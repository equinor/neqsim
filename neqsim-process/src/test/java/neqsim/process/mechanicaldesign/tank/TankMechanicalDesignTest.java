package neqsim.process.mechanicaldesign.tank;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.tank.Tank;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for TankMechanicalDesign class.
 *
 * <p>
 * Tests preliminary tank sizing and its operating limits.
 * </p>
 *
 * @author NeqSim Development Team
 */
public class TankMechanicalDesignTest {
  private static final Logger logger = LogManager.getLogger(TankMechanicalDesignTest.class);
  private Tank tank;
  private TankMechanicalDesign mechDesign;

  @BeforeEach
  public void setUp() {
    // Create a test fluid
    SystemInterface fluid = new SystemSrkEos(298.15, 1.5);
    fluid.addComponent("n-heptane", 0.9);
    fluid.addComponent("n-octane", 0.1);
    fluid.setMixingRule("classic");

    Stream feedStream = new Stream("Feed", fluid);
    feedStream.setFlowRate(500.0, "kg/hr");
    feedStream.setTemperature(25.0, "C");
    feedStream.setPressure(1.5, "bara");
    feedStream.run();

    tank = new Tank("TestTank", feedStream);
    tank.run();

    mechDesign = tank.getMechanicalDesign();
    mechDesign.calcDesign();
  }

  @Test
  public void testTankDimensions() {
    double diameter = mechDesign.getTankDiameter();
    double height = mechDesign.getTankHeight();

    assertTrue(diameter > 0, "Tank diameter should be positive");
    assertTrue(height > 0, "Tank height should be positive");
    logger.info("Tank diameter: " + diameter + " m");
    logger.info("Tank height: " + height + " m");
  }

  @Test
  public void testShellThicknesses() {
    double[] thicknesses = mechDesign.getShellThicknesses();
    assertNotNull(thicknesses, "Shell thicknesses array should not be null");

    if (thicknesses.length > 0) {
      // Bottom course should be thickest
      double bottomCourse = thicknesses[0];
      assertTrue(bottomCourse > 0, "Bottom course should have positive thickness");

      // Each course should be >= the one above it
      for (int i = 1; i < thicknesses.length; i++) {
        assertTrue(thicknesses[i - 1] >= thicknesses[i], "Lower courses should be thicker or equal");
      }
      logger.info("Number of shell courses: " + thicknesses.length);
      logger.info("Bottom course thickness: " + bottomCourse + " mm");
    }
  }

  @Test
  public void testNominalCapacity() {
    double capacity = mechDesign.getNominalCapacity();
    assertTrue(capacity > 0, "Nominal capacity should be positive");
    logger.info("Nominal capacity: " + capacity + " m³");
  }

  @Test
  public void testFoundationLoad() {
    double load = mechDesign.getFoundationLoad();
    assertTrue(load > 0, "Foundation load should be positive");
    logger.info("Foundation load: " + load + " kN");
  }

  @Test
  public void testTankType() {
    TankMechanicalDesign.TankType tankType = mechDesign.getTankType();
    assertNotNull(tankType, "Tank type should be set");
    logger.info("Tank type: " + tankType);
  }

  @Test
  public void testRoofType() {
    TankMechanicalDesign.RoofType roofType = mechDesign.getRoofType();
    assertNotNull(roofType, "Roof type should be set");
    logger.info("Roof type: " + roofType);
  }

  @Test
  public void testWeight() {
    double weight = mechDesign.getShellWeight() + mechDesign.getBottomWeight() + mechDesign.getRoofWeight();
    assertTrue(weight > 0, "Weight should be positive");
    logger.info("Total weight: " + weight + " kg");
  }

  @Test
  public void testBottomThickness() {
    double bottomThickness = mechDesign.getBottomThickness();
    assertTrue(bottomThickness >= 6.0, "Bottom thickness should be at least 6mm per API 650");
    logger.info("Bottom thickness: " + bottomThickness + " mm");
  }

  @Test
  public void testRoofThickness() {
    double roofThickness = mechDesign.getRoofThickness();
    assertTrue(roofThickness > 0, "Roof thickness should be positive");
    logger.info("Roof thickness: " + roofThickness + " mm");
  }

  @Test
  public void testStructuralWeights() {
    double shellWeight = mechDesign.getShellWeight();
    double bottomWeight = mechDesign.getBottomWeight();
    double roofWeight = mechDesign.getRoofWeight();
    assertTrue(shellWeight >= 0, "Shell weight should be non-negative");
    assertTrue(bottomWeight >= 0, "Bottom weight should be non-negative");
    assertTrue(roofWeight >= 0, "Roof weight should be non-negative");
    logger.info("Shell: " + shellWeight + " kg, Bottom: " + bottomWeight + " kg, Roof: " + roofWeight + " kg");
  }

  /**
   * Build the pure-fluid storage cases from Colab issue 890.
   *
   * @param component fluid component
   * @param celsius temperature in degrees Celsius
   * @param pressure absolute pressure in bar
   * @return simulated tank
   */
  private Tank storageTank(String component, double celsius, double pressure) {
    SystemInterface fluid = new SystemSrkEos(celsius + 273.15, pressure);
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule("classic");
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(100000.0, "kg/hr");
    stream.run();
    Tank storage = new Tank("storage", stream);
    storage.setVolume(1000.0);
    storage.run();
    return storage;
  }

  /** A pressure vessel needs a different design calculation. */
  @Test
  void rejectsPressurizedStorage() {
    Tank propane = storageTank("propane", 20.0, 10.0);
    Tank ethane = storageTank("ethane", 0.0, 40.0);
    for (Tank storage : new Tank[] {propane, ethane}) {
      IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
          () -> storage.getMechanicalDesign().calcDesign());
      assertTrue(error.getMessage().contains("pressure vessel"));
    }
  }

  /** Invalid capacities must never produce a default tank. */
  @Test
  void rejectsInvalidVolume() {
    for (double volume : new double[] {0.0, -5.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      tank.setVolume(volume);
      assertThrows(IllegalArgumentException.class, mechDesign::calcDesign);
    }
  }

  /** An empty outlet should not imply zero inventory mass. */
  @Test
  void pureHeptaneHasLiquidHeadAndFoundationLoad() {
    Tank storage = storageTank("n-heptane", 20.0, 1.013);
    storage.setVolume(10000.0);
    TankMechanicalDesign design = storage.getMechanicalDesign();
    design.calcDesign();
    assertEquals(1.03, design.getDesignPressure(), 1e-6);
    assertTrue(design.getShellThicknesses()[0] >= 12.0);
    double density = (design.getFoundationLoad() * 1000.0 / 9.81 - design.getWeightTotal())
        / design.getWorkingCapacity();
    assertTrue(density > 600.0 && density < 750.0, "Heptane density in kg/m3 was " + density);
  }

  /** A hydrostatic check beyond the last stock plate must not clip the requirement. */
  @Test
  void largeStorageRetainsFullShellRequirement() {
    Tank storage = storageTank("n-heptane", 20.0, 1.013);
    storage.setVolume(150000.0);
    TankMechanicalDesign design = storage.getMechanicalDesign();
    design.calcDesign();
    assertTrue(design.getShellThicknesses()[0] >= 71.5);
    assertTrue(design.getShellThicknesses()[design.getNumberOfCourses() - 1] >= 10.0);
  }

  /** Keep the specified roof and reject unsupported geometries. */
  @Test
  void honorsExplicitGeometry() {
    tank.setVolume(1000.0);
    mechDesign.setTankType(TankMechanicalDesign.TankType.FIXED_DOME_ROOF);
    mechDesign.calcDesign();
    assertEquals(TankMechanicalDesign.RoofType.DOME, mechDesign.getRoofType());
    assertTrue(mechDesign.getDesignPressure() > 1.5);
    mechDesign.setTankType(TankMechanicalDesign.TankType.SPHERICAL);
    assertThrows(IllegalArgumentException.class, mechDesign::calcDesign);
  }

  /** Water at the design fill needs over 40 mm for this diameter even with a light product. */
  @Test
  void waterTestControlsLightOilTank() {
    Tank storage = storageTank("n-heptane", 20.0, 1.013);
    storage.setVolume(60000.0);
    TankMechanicalDesign design = storage.getMechanicalDesign();
    design.calcDesign();
    assertEquals(50.5, design.getTankDiameter(), 1e-8);
    assertEquals(45.0, design.getShellThicknesses()[0], 1e-8);
  }

  /** A higher specified design pressure must be checked even if the operating pressure is low. */
  @Test
  void rejectsUnsupportedDesignBasis() {
    tank.getDesignConditions().setDesignPressure(10.0);
    assertThrows(IllegalArgumentException.class, mechDesign::calcDesign);
  }

  /** No liquid weight may be inferred from the density of a vapour. */
  @Test
  void rejectsGasOnlyInventory() {
    Tank gas = storageTank("methane", 20.0, 1.013);
    assertThrows(IllegalArgumentException.class, () -> gas.getMechanicalDesign().calcDesign());
  }
}

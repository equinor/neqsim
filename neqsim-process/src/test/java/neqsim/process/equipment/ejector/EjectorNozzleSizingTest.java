package neqsim.process.equipment.ejector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.mechanicaldesign.ejector.EjectorMechanicalDesign;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;

/**
 * Tests of the motive nozzle throat and exit areas of {@link Ejector}.
 *
 * @author esol
 * @version 1.0
 */
class EjectorNozzleSizingTest {
  private static final double MOTIVE_FLOW = 20000.0;
  private static final double SQUARE_CM = 1.0e-4;

  /**
   * Creates a stream of a lean natural gas.
   *
   * @param name stream name
   * @param temperature temperature in C
   * @param pressure pressure in bara
   * @param flow flow in kg/hr
   * @return stream, not run
   */
  private static Stream naturalGas(String name, double temperature, double pressure, double flow) {
    SystemInterface fluid = new SystemPrEos(273.15 + temperature, pressure);
    fluid.addComponent("nitrogen", 0.010);
    fluid.addComponent("CO2", 0.015);
    fluid.addComponent("methane", 0.900);
    fluid.addComponent("ethane", 0.045);
    fluid.addComponent("propane", 0.020);
    fluid.addComponent("n-butane", 0.010);
    fluid.setMixingRule("classic");
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(flow, "kg/hr");
    return stream;
  }

  /**
   * Creates an ejector with 20 000 kg/h motive gas at 40 C and 6 000 kg/h suction gas at 30 C.
   *
   * @param motivePressure motive pressure in bara
   * @param suctionPressure suction pressure in bara
   * @param dischargePressure discharge pressure in bara
   * @return ejector, not run
   */
  private static Ejector ejector(double motivePressure, double suctionPressure, double dischargePressure) {
    Ejector ejector = new Ejector("EJ-100", naturalGas("motive", 40.0, motivePressure, MOTIVE_FLOW),
        naturalGas("suction", 30.0, suctionPressure, 6000.0));
    ejector.setDischargePressure(dischargePressure);
    return ejector;
  }

  @Test
  void losslessNozzleHasTheSonicThroatOfTheIsentrope() {
    Ejector ejector = ejector(120.0, 25.0, 35.0);
    ejector.setEfficiencyIsentropic(1.0);
    ejector.run();

    // Separate PS flashes along the isentrope gave a highest mass flux of 24 130 kg/m2s, see issue 1140.
    double expected = MOTIVE_FLOW / 3600.0 / 24130.0;
    assertEquals(expected, ejector.getMechanicalDesign().getMotiveNozzleThroatArea(), 2.0e-3 * expected);
  }

  @Test
  void chokedNozzleReportsThroatAndExitSeparately() {
    Ejector ejector = ejector(120.0, 25.0, 35.0);
    ejector.run();
    EjectorMechanicalDesign design = ejector.getMechanicalDesign();

    assertTrue(ejector.isMotiveChoked());
    assertEquals(2.774 * SQUARE_CM, design.getMotiveNozzleThroatArea(), 0.005 * SQUARE_CM);
    assertEquals(4.257 * SQUARE_CM, design.getMotiveNozzleExitArea(), 0.005 * SQUARE_CM);
    assertEquals(Math.sqrt(4.0 * design.getMotiveNozzleThroatArea() / Math.PI), design.getMotiveNozzleDiameter(),
        1.0e-12);
    assertEquals(Math.sqrt(4.0 * design.getMotiveNozzleExitArea() / Math.PI), design.getMotiveNozzleExitDiameter(),
        1.0e-12);
    assertEquals(design.getMixingChamberArea() / design.getMotiveNozzleThroatArea(), ejector.getAreaRatio(), 1.0e-12);
  }

  @ParameterizedTest
  @CsvSource({"120.0, 25.0, 35.0", "60.0, 25.0, 30.0", "200.0, 1.0, 2.0"})
  void fixedGeometryWithTheReportedThroatTakesTheMotiveFlow(double motivePressure, double suctionPressure,
      double dischargePressure) {
    Ejector sized = ejector(motivePressure, suctionPressure, dischargePressure);
    sized.run();
    EjectorMechanicalDesign design = sized.getMechanicalDesign();

    Ejector fixed = ejector(motivePressure, suctionPressure, dischargePressure);
    fixed.setFixedGeometry(design.getMotiveNozzleThroatArea(), design.getMixingChamberArea());
    fixed.run();

    assertEquals(MOTIVE_FLOW, fixed.getMotiveFlowCapacity() * 3600.0, 1.0e-3 * MOTIVE_FLOW);
    EjectorMechanicalDesign fixedDesign = fixed.getMechanicalDesign();
    assertEquals(design.getMotiveNozzleThroatArea(), fixedDesign.getMotiveNozzleThroatArea(), 1.0e-15);
    assertTrue(fixedDesign.getMotiveNozzleExitArea() > fixedDesign.getMotiveNozzleThroatArea());
    assertEquals(fixedDesign.getMotiveNozzleExitArea(), fixed.getOperatingPoint().toMap().get("nozzleExitArea_m2"));
  }

  @Test
  void throatIsTheExitWhenTheNozzleDoesNotChoke() {
    Ejector ejector = ejector(30.0, 25.0, 26.0);
    ejector.run();
    EjectorMechanicalDesign design = ejector.getMechanicalDesign();

    assertFalse(ejector.isMotiveChoked());
    assertTrue(design.getMotiveNozzleThroatArea() > 0.0);
    assertEquals(design.getMotiveNozzleExitArea(), design.getMotiveNozzleThroatArea(), 1.0e-12);
  }

  @Test
  void throatAreaIsRefusedWhenTheFluxIsNotANumber() {
    Stream motive = naturalGas("motive", 40.0, 120.0, MOTIVE_FLOW);
    motive.run();
    EjectorFixedGeometrySolver solver = new EjectorFixedGeometrySolver(Double.NaN, 0.9, 0.85, 0.8);

    assertThrows(RuntimeException.class, () -> solver.throatArea(motive.getThermoSystem(), 5.0, 24.0, 13000.0));
  }

  @Test
  void resetClearsTheNozzleAreas() {
    Ejector ejector = ejector(120.0, 25.0, 35.0);
    ejector.run();
    EjectorMechanicalDesign design = ejector.getMechanicalDesign();
    design.resetDesign();

    assertEquals(0.0, design.getMotiveNozzleThroatArea());
    assertEquals(0.0, design.getMotiveNozzleExitArea());
  }

  @Test
  void criticalBackPressureIsBetweenMixingAndMotivePressure() {
    Ejector ejector = ejector(120.0, 25.0, 35.0);
    ejector.run();

    // Issue 1137: release 3.32.0 gave 196 bara for this case, above the motive pressure.
    assertTrue(ejector.getCriticalBackPressure() > ejector.getMechanicalDesign().getMixingPressure());
    assertEquals(35.7, ejector.getCriticalBackPressure(), 0.5);
  }
}

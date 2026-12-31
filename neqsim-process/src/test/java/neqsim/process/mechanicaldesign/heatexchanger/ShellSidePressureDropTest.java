package neqsim.process.mechanicaldesign.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.mechanicaldesign.heatexchanger.ThermalDesignCalculator.ShellSideMethod;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks the shell-side pressure drop of shell-and-tube exchangers against published and independent values.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
class ShellSidePressureDropTest {

  /** Pascal in one psi. */
  private static final double PA_PER_PSI = 6894.757;

  /**
   * Kern's method must give the published example: f = 0.2448 and 1.4 psi, or 1.2 psi when the published friction
   * factor is put into the equation (NPTEL Chemical Engineering Design II, module 1, pages 19 to 26).
   */
  @Test
  void kernMatchesPublishedExample() {
    double equivalentDiameter = 0.0251;
    double viscosity = 2.0e-4;
    double reynolds = 36275.0;
    double massFlux = reynolds * viscosity / equivalentDiameter;

    assertEquals(0.2448, BellDelawareMethod.calcKernFrictionFactor(reynolds), 0.02448);
    double drop = BellDelawareMethod.calcKernShellSidePressureDrop(massFlux, equivalentDiameter, 0.7874, 18, 739.3,
        viscosity, viscosity) / PA_PER_PSI;
    assertTrue(drop > 1.2 * 0.9 && drop < 1.4 * 1.1, "Kern pressure drop in psi: " + drop);
  }

  /** The Kern factor must stay close to Kern's chart, here as digitized in the Python library ht 1.2.0. */
  @Test
  void kernFollowsChartFromLaminarToTurbulentFlow() {
    double[][] chart = {{10.0, 6.016}, {60.0, 1.194}, {100.0, 0.926}, {200.0, 0.666}, {400.0, 0.548}, {900.0, 0.455},
        {2000.0, 0.435}, {1.0e4, 0.333}, {36275.0, 0.219}, {1.0e5, 0.201}, {1.0e6, 0.129}};
    for (double[] point : chart) {
      assertEquals(point[1], BellDelawareMethod.calcKernFrictionFactor(point[0]), 0.13 * point[1], "Re " + point[0]);
    }
  }

  /** Neither method may jump where one correlation takes over from another. */
  @Test
  void pressureDropHasNoJumpBetweenFlowRanges() {
    for (double limit : new double[] {50.0, 400.0, 1000.0}) {
      double below = BellDelawareMethod.calcKernFrictionFactor(limit * 0.9999);
      assertEquals(below, BellDelawareMethod.calcKernFrictionFactor(limit * 1.0001), 0.001 * below, "Kern Re " + limit);
    }
    for (int angle : new int[] {30, 45, 60, 90}) {
      for (double limit : new double[] {10.0, 100.0, 1.0e3, 1.0e4}) {
        double below = BellDelawareMethod.calcIdealCrossflowFrictionFactor(limit * 0.9999, angle, 1.25);
        double above = BellDelawareMethod.calcIdealCrossflowFrictionFactor(limit * 1.0001, angle, 1.25);
        assertEquals(below, above, 0.01 * below, angle + " degrees, Re " + limit);
      }
    }
  }

  /**
   * Ideal crossflow over ten rows of 19.05 mm tubes on 23.8 mm triangular pitch, against the Zukauskas correlation in
   * ht 1.2.0. The two methods are independent and differ by up to 32 % at Re = 1e5.
   */
  @Test
  void idealCrossflowAgreesWithZukauskas() {
    double[][] reference = {{1100.0, 4.319, 0.25}, {2000.0, 12.50, 0.25}, {1.0e4, 223.4, 0.25}, {3.0e4, 1939.0, 0.25},
        {1.0e5, 11921.7, 0.33}};
    for (double[] point : reference) {
      double massFlux = point[0] * 5.0e-4 / 0.01905;
      double drop = BellDelawareMethod.calcIdealCrossflowDP(10, massFlux, 800.0, point[0], 30, 0.0238 / 0.01905);
      assertEquals(point[1], drop, point[2] * point[1], "Re " + point[0]);
    }
  }

  /** The overload without a pitch ratio must use 1.25 and the matching layout. */
  @Test
  void crossflowWithoutPitchRatioUsesTemaMinimum() {
    assertEquals(BellDelawareMethod.calcIdealCrossflowDP(10, 262.5, 800.0, 1.0e4, 30, 1.25),
        BellDelawareMethod.calcIdealCrossflowDP(10, 262.5, 800.0, 1.0e4, true), 1.0e-9);
    assertEquals(BellDelawareMethod.calcIdealCrossflowDP(10, 262.5, 800.0, 1.0e4, 90, 1.25),
        BellDelawareMethod.calcIdealCrossflowDP(10, 262.5, 800.0, 1.0e4, false), 1.0e-9);
  }

  /** With a baffle cut of 50 % the window is half the shell, so all areas can be calculated by hand. */
  @Test
  void leakageAndWindowAreasFollowTheShellDiameter() {
    double halfCircleGap = Math.PI * 1.0 * 0.004 / 2.0 / 2.0;
    assertEquals(halfCircleGap, BellDelawareMethod.calcShellToBaffleLeakageArea(0.004, 1.0, 0.5), 1.0e-12);
    assertEquals(Math.PI / 8.0, BellDelawareMethod.calcNetWindowArea(1.0, 0.5, 0, 0.02), 1.0e-12);
    // 70 % of the tubes stand between the baffle tips at 25 % cut, so 85 % of them pass through one baffle.
    assertEquals(100 * 0.85 * Math.PI * 0.02 * 0.0004 / 2.0,
        BellDelawareMethod.calcTubeToBaffleLeakageArea(0.0004, 100, 0.02, 0.25), 1.0e-12);
  }

  /** J_l must agree with Bell's leakage chart, here as digitized in ht 1.2.0 for the same areas. */
  @Test
  void leakageFactorForHeatTransferAgreesWithBellChart() {
    double area = BellDelawareMethod.calcCrossflowArea(0.53975, 0.1605, 0.01905, 0.02381);
    double factor = BellDelawareMethod.calcJl(0.0004, 0.003, area, 346, 0.01905, 0.53975, 0.25);
    assertEquals(0.6856, factor, 0.05 * 0.6856);
  }

  /**
   * The total Bell-Delaware pressure drop must equal a separate evaluation of Taborek's equations in Python, for a
   * liquid and a gas and for both triangular and square pitch.
   */
  @Test
  void bellDelawareTotalMatchesIndependentCalculation() {
    assertEquals(0.2423, liquidCase(ShellSideMethod.BELL_DELAWARE, 30).getShellSidePressureDropBar(), 0.0015);
    assertEquals(0.2149, liquidCase(ShellSideMethod.BELL_DELAWARE, 90).getShellSidePressureDropBar(), 0.0015);
    assertEquals(0.4137, gasCase(30).getShellSidePressureDropBar(), 0.0025);
    assertEquals(0.3348, gasCase(90).getShellSidePressureDropBar(), 0.0025);
  }

  /** The layout angle must change the pressure drop, and 60 degrees must follow 30 degrees. */
  @Test
  void layoutAngleChangesBellDelawarePressureDrop() {
    double triangular = liquidCase(ShellSideMethod.BELL_DELAWARE, 30).getShellSidePressureDrop();
    double square = liquidCase(ShellSideMethod.BELL_DELAWARE, 90).getShellSidePressureDrop();
    double rotatedSquare = liquidCase(ShellSideMethod.BELL_DELAWARE, 45).getShellSidePressureDrop();
    assertEquals(triangular, liquidCase(ShellSideMethod.BELL_DELAWARE, 60).getShellSidePressureDrop(), 1.0e-9);
    assertTrue(rotatedSquare > 1.1 * square, "45 degrees has 41 % more rows than 90: " + rotatedSquare + ", " + square);

    ThermalDesignCalculator calculator = new ThermalDesignCalculator();
    assertThrows(IllegalArgumentException.class, () -> calculator.setTubeLayoutAngle(50));
  }

  /** A cold wall makes the fluid thicker there, which must raise the pressure drop by (mu_w / mu)^0.14. */
  @Test
  void wallViscosityRaisesBothMethods() {
    for (ShellSideMethod method : ShellSideMethod.values()) {
      ThermalDesignCalculator calculator = liquidCase(method, 30);
      double bulk = calculator.getShellSidePressureDrop();
      calculator.setShellViscosityWall(8.8e-4);
      calculator.calculate();
      double ratio = calculator.getShellSidePressureDrop() / bulk;
      assertTrue(ratio > 1.03 && ratio <= Math.pow(4.0, 0.14) + 1.0e-9, method + " ratio " + ratio);
    }
  }

  /** Input that has no physical meaning must give an error or zero flow resistance, never a plausible number. */
  @Test
  void impossibleInputIsRefused() {
    assertEquals(0.0, BellDelawareMethod.calcKernShellSidePressureDrop(0.0, 0.0138, 0.8, 20, 800.0, 5e-4, 5e-4));
    assertEquals(0.0, BellDelawareMethod.calcIdealCrossflowDP(10, 0.0, 800.0, 0.0, 30, 1.25));
    assertThrows(IllegalArgumentException.class, () -> BellDelawareMethod.calcKernFrictionFactor(0.0));
    assertThrows(IllegalArgumentException.class, () -> BellDelawareMethod.calcKernFrictionFactor(Double.NaN));
    assertThrows(IllegalArgumentException.class,
        () -> BellDelawareMethod.calcIdealCrossflowFrictionFactor(1.0e4, 35, 1.25));
    assertThrows(IllegalArgumentException.class,
        () -> BellDelawareMethod.calcIdealCrossflowFrictionFactor(1.0e4, 30, 1.0));
    // Baffle cut in percent instead of a fraction, and more tubes than the shell has room for.
    assertThrows(IllegalArgumentException.class, () -> BellDelawareMethod.calcNetWindowArea(0.5, 25.0, 100, 0.01905));
    assertThrows(IllegalArgumentException.class, () -> BellDelawareMethod.calcNetWindowArea(0.5, 0.25, 2000, 0.01905));
  }

  /** The stream that leaves a rated exchanger must carry the corrected pressure drop. */
  @Test
  void ratedExchangerGivesKernPressureDropToTheOutletStream() {
    Stream water = stream("water", "water", 30.0, 10.0, 60000.0);
    Stream decane = stream("decane", "nC10", 150.0, 6.0, 40000.0);
    HeatExchanger exchanger = new HeatExchanger("cooler", water, decane);
    ThermalDesignCalculator calculator = new ThermalDesignCalculator();
    setGeometry(calculator, 0.53975, 0.1778, 37, 346);
    exchanger.setRatingCalculator(calculator);
    exchanger.setRatingArea(Math.PI * 0.01905 * 6.096 * 346);
    exchanger.setUseRatingPressureDrop(true);
    water.run();
    decane.run();
    exchanger.run();

    // Kern by hand with the properties of the inlet stream
    SystemInterface fluid = decane.getThermoSystem();
    fluid.initProperties();
    double massFlux = 40000.0 / 3600.0 / BellDelawareMethod.calcCrossflowArea(0.53975, 0.1778, 0.01905, 0.02381);
    double diameter = 4.0 * (Math.sqrt(3.0) / 4.0 * 0.02381 * 0.02381 - Math.PI / 8.0 * 0.01905 * 0.01905)
        / (Math.PI * 0.01905 / 2.0);
    double friction = Math.exp(0.576 - 0.19 * Math.log(massFlux * diameter / fluid.getViscosity("kg/msec")));
    double expected = friction * 0.53975 * 38 * massFlux * massFlux / (2.0 * fluid.getDensity("kg/m3") * diameter)
        / 1.0e5;

    double drop = decane.getPressure("bara") - exchanger.getOutStream(1).getPressure("bara");
    assertEquals(expected, drop, 0.02 * expected);
    assertTrue(drop > 0.8 && drop < 1.2, "Pressure drop was 0.2 bar with the old friction factor: " + drop);
  }

  /**
   * Creates a stream with one component.
   *
   * @param name stream name
   * @param component component name
   * @param temperature temperature in Celsius
   * @param pressure pressure in bara
   * @param flow mass flow in kg/hr
   * @return stream that has not been run
   */
  private static Stream stream(String name, String component, double temperature, double pressure, double flow) {
    SystemInterface fluid = new SystemSrkEos(273.15 + temperature, pressure);
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule("classic");
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(flow, "kg/hr");
    return stream;
  }

  /**
   * Sets 19.05 mm tubes on 23.81 mm triangular pitch with 25 % baffle cut.
   *
   * @param calculator calculator to change
   * @param shellDiameter shell inside diameter in m
   * @param baffleSpacing baffle spacing in m
   * @param baffles number of baffles
   * @param tubes number of tubes
   */
  private static void setGeometry(ThermalDesignCalculator calculator, double shellDiameter, double baffleSpacing,
      int baffles, int tubes) {
    calculator.setTubeODm(0.01905);
    calculator.setTubeIDm(0.01483);
    calculator.setTubePitchm(0.02381);
    calculator.setTubeLengthm(6.096);
    calculator.setTubeCount(tubes);
    calculator.setTubePasses(2);
    calculator.setShellIDm(shellDiameter);
    calculator.setBaffleSpacingm(baffleSpacing);
    calculator.setBaffleCount(baffles);
    calculator.setBaffleCut(0.25);
  }

  /**
   * Calculates an exchanger with hydrocarbon liquid on the shell side.
   *
   * @param method shell-side method
   * @param layoutAngle tube layout angle in degrees
   * @return calculator with results
   */
  private static ThermalDesignCalculator liquidCase(ShellSideMethod method, int layoutAngle) {
    ThermalDesignCalculator calculator = new ThermalDesignCalculator();
    setGeometry(calculator, 0.53975, 0.1605, 37, 346);
    calculator.setTubeLayoutAngle(layoutAngle);
    calculator.setShellSideFluid(620.0, 2.2e-4, 2600.0, 0.10, 40.0 / 3.6);
    calculator.setShellSideMethod(method);
    calculator.calculate();
    return calculator;
  }

  /**
   * Calculates an exchanger with gas on the shell side, with the Bell-Delaware method.
   *
   * @param layoutAngle tube layout angle in degrees
   * @return calculator with results
   */
  private static ThermalDesignCalculator gasCase(int layoutAngle) {
    ThermalDesignCalculator calculator = new ThermalDesignCalculator();
    setGeometry(calculator, 0.5, 0.2, 10, 300);
    calculator.setTubeLayoutAngle(layoutAngle);
    calculator.setShellSideFluid(20.0, 1.2e-5, 2300.0, 0.035, 5.0);
    calculator.setShellSideMethod(ShellSideMethod.BELL_DELAWARE);
    calculator.calculate();
    return calculator;
  }
}

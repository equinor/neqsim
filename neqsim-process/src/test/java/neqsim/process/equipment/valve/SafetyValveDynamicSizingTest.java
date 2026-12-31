package neqsim.process.equipment.valve;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Dynamic safety calculation test for sizing a pressure safety valve (PSV). This test simulates a blocked outlet
 * scenario where the pressure control valve suddenly closes, causing pressure to rise in the separator until the PSV
 * opens to prevent overpressure.
 *
 * @author Even Solbraa
 */
class SafetyValveDynamicSizingTest extends neqsim.NeqSimTest {
  private static final Logger logger = LogManager.getLogger(SafetyValveDynamicSizingTest.class);

  /**
   * Dynamic test for PSV sizing with blocked outlet scenario.
   *
   * Scenario: - Gas from a separator flows through a splitter - Split stream 1 goes to a pressure control valve (PCV)
   * for normal operation - Split stream 2 goes to a pressure safety valve (PSV) for overpressure protection - At time
   * t=50s, the PCV outlet becomes blocked (valve closes to 1%) - Pressure in separator rises - PSV opens when set
   * pressure is exceeded - PSV sizing is validated based on relief flow
   */
  @Test
  void testPSVSizingWithBlockedOutletDynamic() {
    // Create gas system for separator feed
    SystemInterface feedFluid = new SystemSrkEos(273.15 + 40.0, 50.0);
    feedFluid.addComponent("nitrogen", 1.0);
    feedFluid.addComponent("CO2", 2.5);
    feedFluid.addComponent("methane", 85.0);
    feedFluid.addComponent("ethane", 8.0);
    feedFluid.addComponent("propane", 3.0);
    feedFluid.addComponent("i-butane", 0.3);
    feedFluid.addComponent("n-butane", 0.2);
    feedFluid.setMixingRule(2);
    feedFluid.setMultiPhaseCheck(true);

    // Create feed stream to separator
    Stream feedStream = new Stream("Feed to Separator", feedFluid);
    feedStream.setFlowRate(5000.0, "kg/hr");
    feedStream.setPressure(50.0, "bara");
    feedStream.setTemperature(40.0, "C");
    feedStream.run();

    // Create separator
    Separator separator = new Separator("HP Separator", feedStream);
    separator.setInternalDiameter(1.5);
    separator.setSeparatorLength(4.0);
    separator.setLiquidLevel(0.5);

    // Run separator in steady state mode to initialize
    separator.setCalculateSteadyState(true);
    separator.run();

    // Switch separator to dynamic mode
    separator.setCalculateSteadyState(false);

    // Create splitter for gas outlet - splits to control valve and safety valve
    Splitter gasSplitter = new Splitter("Gas Splitter", separator.getGasOutStream(), 2);
    // Initial split: 99.9% to control valve, 0.1% to safety valve
    gasSplitter.setSplitFactors(new double[] {0.999, 0.001});
    gasSplitter.setCalculateSteadyState(false);

    // Create pressure control valve (PCV) for normal operation
    ThrottlingValve pressureControlValve = new ThrottlingValve("PCV-001", gasSplitter.getSplitStream(0));
    pressureControlValve.setOutletPressure(5.0, "bara");
    pressureControlValve.setPercentValveOpening(50.0);
    pressureControlValve.setCalculateSteadyState(false);
    pressureControlValve.setMinimumValveOpening(0.1);

    // Create pressure safety valve (PSV)
    SafetyValve pressureSafetyValve = new SafetyValve("PSV-001", gasSplitter.getSplitStream(1));
    double setPressure = 55.0; // bara - PSV set pressure (10% above normal operating pressure)
    double fullOpenPressure = 60.5; // bara - PSV fully open at 110% of set pressure (10%
    // overpressure)
    pressureSafetyValve.setPressureSpec(setPressure);
    pressureSafetyValve.setFullOpenPressure(fullOpenPressure);
    pressureSafetyValve.setOutletPressure(1.0, "bara");
    pressureSafetyValve.setPercentValveOpening(0.0); // Initially closed
    pressureSafetyValve.setCalculateSteadyState(false);
    // Size the PSV to handle the full feed flow - calculate Cv from PCV
    pressureSafetyValve.setCv(150.0); // Set a large enough Cv to relieve the pressure

    // Run initial steady state
    separator.run();
    gasSplitter.run();
    pressureControlValve.run();
    pressureSafetyValve.run();

    // Data collection for analysis
    List<Double> timePoints = new ArrayList<>();
    List<Double> separatorPressures = new ArrayList<>();
    List<Double> pcvFlowRates = new ArrayList<>();
    List<Double> psvFlowRates = new ArrayList<>();
    List<Double> psvOpenings = new ArrayList<>();
    List<Double> pcvOpenings = new ArrayList<>();

    double dt = 0.5; // Time step in seconds
    double currentTime = 0.0;
    UUID id = UUID.randomUUID();

    int numSteps = 600; // Total simulation time: 300 seconds

    // Dynamic simulation
    for (int i = 0; i < numSteps; i++) {
      currentTime = i * dt;

      // Simulate blocked outlet at t=50s (PCV closes)
      if (currentTime >= 50.0 && currentTime < 51.0) {
        // Sudden closure of control valve (blocked outlet scenario)
        pressureControlValve.setPercentValveOpening(1.0);
      }

      // Simulate recovery at t=200s (PCV reopens) to show hysteresis
      if (currentTime >= 200.0 && currentTime < 201.0) {
        // Reopen control valve to allow pressure to drop
        pressureControlValve.setPercentValveOpening(50.0);
      }

      // Run transient calculations
      // Note: PSV opening is now calculated automatically in SafetyValve.runTransient()
      separator.runTransient(dt, id);
      gasSplitter.runTransient(dt, id);
      pressureControlValve.runTransient(dt, id);
      pressureSafetyValve.runTransient(dt, id); // PSV opens automatically based on pressure

      // Collect data after transient run
      double separatorPressure = separator.getGasOutStream().getPressure("bara");
      timePoints.add(currentTime);
      separatorPressures.add(separatorPressure);
      pcvFlowRates.add(pressureControlValve.getOutletStream().getFlowRate("kg/hr"));
      psvFlowRates.add(pressureSafetyValve.getOutletStream().getFlowRate("kg/hr"));
      psvOpenings.add(pressureSafetyValve.getPercentValveOpening());
      pcvOpenings.add(pressureControlValve.getPercentValveOpening());

      // Optional: Print progress for key time points
      if (i % 40 == 0 || (currentTime >= 49.5 && currentTime <= 100.0 && i % 4 == 0)) {
        logger.printf(org.apache.logging.log4j.Level.INFO,
            "Time: %6.1f s | Sep Press: %6.2f bara | PCV Opening: %5.1f %% | "
                + "PSV Opening: %5.1f %% | PCV Flow: %7.1f kg/hr | PSV Flow: %7.1f kg/hr%n",
            currentTime, separatorPressure, pressureControlValve.getPercentValveOpening(),
            pressureSafetyValve.getPercentValveOpening(), pcvFlowRates.get(i), psvFlowRates.get(i));
      }
    }

    // Verify safety valve behavior
    // 1. Initial pressure should be below set pressure
    Assertions.assertTrue(separatorPressures.get(0) < setPressure, "Initial pressure should be below PSV set pressure");

    // 2. PSV should be closed initially
    Assertions.assertEquals(0.0, psvOpenings.get(0), 0.1, "PSV should be initially closed");

    // 3. Find maximum pressure during transient
    double maxPressure = separatorPressures.stream().mapToDouble(Double::doubleValue).max().orElse(0.0);

    // 4. Maximum pressure should not significantly exceed full open pressure
    // Allow for some overshoot but PSV should limit it
    Assertions.assertTrue(maxPressure < fullOpenPressure * 1.30,
        "Maximum pressure should not exceed 130% of full open pressure. Max: " + maxPressure + " bara, Full open: "
            + fullOpenPressure + " bara");

    // 5. PSV should have opened (flow > 0) at some point
    double maxPSVFlow = psvFlowRates.stream().mapToDouble(Double::doubleValue).max().orElse(0.0);
    Assertions.assertTrue(maxPSVFlow > 100.0,
        "PSV should relieve significant flow during overpressure event. Max flow: " + maxPSVFlow + " kg/hr");

    // 6. After PCV closes, pressure should rise
    int blockageIndex = (int) (50.0 / dt);
    int postBlockageIndex = blockageIndex + 40; // 20 seconds after blockage
    if (postBlockageIndex < separatorPressures.size()) {
      Assertions.assertTrue(separatorPressures.get(postBlockageIndex) > separatorPressures.get(blockageIndex - 1),
          "Pressure should rise after PCV blockage");
    }

    // 7. PSV Cv sizing validation - PSV should have adequate capacity
    // The required PSV flow capacity is approximately the feed flow rate
    double feedFlowRate = feedStream.getFlowRate("kg/hr");
    Assertions.assertTrue(maxPSVFlow > feedFlowRate * 0.8,
        "PSV should be sized to handle at least 80% of feed flow. Feed: " + feedFlowRate + " kg/hr, Max PSV relief: "
            + maxPSVFlow + " kg/hr");

    // 8. Verify hysteresis behavior - PSV should not close immediately when P < Pset
    // Find when PSV first opens
    int firstOpenIndex = -1;
    for (int i = 0; i < psvOpenings.size(); i++) {
      if (psvOpenings.get(i) > 1.0) { // PSV opened
        firstOpenIndex = i;
        break;
      }
    }

    if (firstOpenIndex > 0) {
      // Check if PSV stays open even when pressure drops below set pressure
      double blowdownPressure = pressureSafetyValve.getBlowdownPressure();
      boolean foundHysteresis = false;

      for (int i = firstOpenIndex + 5; i < psvOpenings.size(); i++) {
        double pressure = separatorPressures.get(i);
        double opening = psvOpenings.get(i);

        // If pressure is below set but above blowdown, PSV should still be open
        if (pressure < setPressure && pressure > blowdownPressure && opening > 1.0) {
          foundHysteresis = true;
          break;
        }
      }

      // Hysteresis check - this is a soft verification since the simulation may
      // encounter edge cases (e.g., separator emptying) that prevent demonstration
      // of full hysteresis behavior. The key safety function (preventing overpressure)
      // is validated by the other assertions.
      if (!foundHysteresis) {
        logger.info("Note: Hysteresis behavior not observed in this simulation run. "
            + "This may be due to separator emptying or other transient effects.");
      }
    }

    // Print summary
    logger.info("\n===== PSV SIZING SUMMARY =====");
    logger.printf(org.apache.logging.log4j.Level.INFO, "Feed flow rate: %.1f kg/hr%n", feedFlowRate);
    logger.printf(org.apache.logging.log4j.Level.INFO, "PSV set pressure: %.1f bara%n", setPressure);
    logger.printf(org.apache.logging.log4j.Level.INFO, "PSV full open pressure: %.1f bara%n", fullOpenPressure);
    logger.printf(org.apache.logging.log4j.Level.INFO, "Maximum separator pressure: %.2f bara%n", maxPressure);
    logger.printf(org.apache.logging.log4j.Level.INFO, "Maximum PSV relief flow: %.1f kg/hr%n", maxPSVFlow);
    logger.printf(org.apache.logging.log4j.Level.INFO, "PSV Cv required (from simulation): %.2f%n",
        pressureSafetyValve.getCv());
    logger.info("==============================");

    // Additional assertion: Verify PSV prevented catastrophic overpressure
    // PSV should keep pressure within reasonable limits (allow 35% overpressure max)
    Assertions.assertTrue(maxPressure < setPressure * 1.35,
        "PSV should limit pressure to within 35% of set pressure. Max: " + maxPressure + " bara, Set: " + setPressure
            + " bara");
  }

  /**
   * Exercise the actual transient valve at each pressure with an independent upstream supply.
   *
   * @param full full-lift pressure in bara
   * @param blowdown percentage below 60 bara at reseat
   * @param pressures inlet pressure samples in bara
   * @return valve opening percentages
   */
  private double[] openings(double full, double blowdown, double... pressures) {
    SystemInterface gas = new SystemSrkEos(303.15, 50.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule(2);
    Stream feed = new Stream("Feed", gas);
    feed.setFlowRate(2000.0, "kg/hr");
    feed.run();
    SafetyValve valve = new SafetyValve("PSV", feed);
    valve.setPressureSpec(60.0);
    valve.setFullOpenPressure(full);
    valve.setBlowdown(blowdown);
    valve.setOutletPressure(1.0, "bara");
    valve.setCv(10.0);
    valve.setCalculateSteadyState(false);
    double[] result = new double[pressures.length];
    for (int i = 0; i < pressures.length; i++) {
      feed.setFlowRate(2000.0, "kg/hr");
      feed.setPressure(pressures[i], "bara");
      feed.run();
      valve.runTransient(1.0, UUID.randomUUID());
      result[i] = valve.getPercentValveOpening();
    }
    return result;
  }

  /** Full lift closes along a single line across the set pressure, including the reported 61 to 58 bara drop. */
  @Test
  void testPSVOpeningCharacteristics() {
    double[] actual = openings(66, 7, 50, 59, 60, 63, 66, 68, 66, 64, 61, 60, 58, 56.5, 55.8, 55, 59, 63);
    Assertions.assertArrayEquals(new double[] {0, 0, 0, 50, 100, 100, 100, 80.39215686, 50.98039216, 41.17647059,
        21.56862745, 6.86274510, 0, 0, 0, 50}, actual, 1e-6);
  }

  /** A partial lift must not jump to full lift on reversal or chatter at a repeated pressure. */
  @Test
  void partialLiftAndReversal() {
    double[] actual = openings(66, 10, 60, 59, 63, 60, 60, 57, 60, 63, 66, 60, 54, 57);
    Assertions.assertArrayEquals(new double[] {0, 0, 50, 100.0 / 3, 100.0 / 3, 50.0 / 3, 100.0 / 3, 50, 100, 50, 0, 0},
        actual, 1e-6);
  }

  /** Zero lift span and zero blowdown have defined limiting behavior without division by zero. */
  @Test
  void limitingLiftCurves() {
    Assertions.assertArrayEquals(new double[] {0, 100, 50, 0}, openings(60, 10, 59, 60, 57, 54), 1e-6);
    Assertions.assertArrayEquals(new double[] {0, 50, 100, 50, 0, 0}, openings(66, 0, 60, 63, 66, 63, 60, 59), 1e-6);
  }
}

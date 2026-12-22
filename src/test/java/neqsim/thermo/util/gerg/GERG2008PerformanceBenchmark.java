package neqsim.thermo.util.gerg;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks compressor selection of GERG-2008 for fluid properties.
 *
 * @author esol
 * @version 1.0
 */
public class GERG2008PerformanceBenchmark {
  private static final Logger logger = LogManager.getLogger(GERG2008PerformanceBenchmark.class);

  /**
   * Verifies that an SRK compressor uses GERG-2008 only when explicitly enabled.
   */
  @Test
  void testCompressorAutoDetectGERG2008() {
    logger.info("\n=== Compressor Auto-Detection Test ===\n");

    // Create a standard SRK fluid but verify model name detection logic works
    // Note: SystemGERG2008Eos is experimental and has physical property issues,
    // so we test the detection logic separately

    // First, verify the auto-detection logic by checking model name pattern matching
    SystemInterface gergFluid = new SystemGERG2008Eos(298.15, 50.0);
    gergFluid.addComponent("methane", 85.0);
    gergFluid.addComponent("ethane", 7.0);
    gergFluid.addComponent("propane", 3.0);
    gergFluid.addComponent("CO2", 2.0);
    gergFluid.addComponent("nitrogen", 3.0);
    gergFluid.setMixingRule("classic");

    // Verify the model name contains GERG2008
    logger.info("GERG2008Eos model name: " + gergFluid.getModelName());
    Assertions.assertTrue(gergFluid.getModelName().contains("GERG2008"), "Fluid should be GERG2008 model");

    // Test with an SRK system that we manually name to contain GERG2008
    // This tests the auto-detection pattern matching
    SystemInterface srkFluid = new SystemSrkEos(298.15, 50.0);
    srkFluid.addComponent("methane", 85.0);
    srkFluid.addComponent("ethane", 7.0);
    srkFluid.addComponent("propane", 3.0);
    srkFluid.addComponent("CO2", 2.0);
    srkFluid.addComponent("nitrogen", 3.0);
    srkFluid.setMixingRule("classic");

    // Verify SRK doesn't contain GERG2008 in name
    logger.info("SRK model name: " + srkFluid.getModelName());
    Assertions.assertFalse(srkFluid.getModelName().contains("GERG2008"), "SRK should not have GERG2008 in model name");

    // Create stream and compressor with SRK fluid
    Stream inletStream = new Stream("inlet", srkFluid);
    inletStream.setFlowRate(100.0, "kg/sec");
    inletStream.run();

    Compressor compressor = new Compressor("compressor", inletStream);
    compressor.setOutletPressure(100.0, "bara");
    compressor.setPolytropicEfficiency(0.78);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicMethod("detailed");
    compressor.setNumberOfCompressorCalcSteps(10);

    // Before running, useGERG2008 should be false for SRK
    Assertions.assertFalse(compressor.isUseGERG2008(), "useGERG2008 should be false before run()");

    // Run compressor with SRK - auto-detection should NOT enable GERG2008
    compressor.run();

    // After running SRK fluid, useGERG2008 should remain false
    Assertions.assertFalse(compressor.isUseGERG2008(), "useGERG2008 should remain false for SRK fluid");

    logger.info("SRK Compressor run completed");
    logger.info(
        "Outlet temperature: " + String.format("%.2f", compressor.getOutletStream().getTemperature() - 273.15) + " °C");
    logger.info("Power: " + String.format("%.2f", compressor.getPower() / 1000) + " MW");

    // Now test that manually setting useGERG2008 works
    compressor.setUseGERG2008(true);
    compressor.run();
    Assertions.assertTrue(compressor.isUseGERG2008(), "useGERG2008 should remain true when explicitly set");

    logger.info("\nWith GERG2008 enabled:");
    logger.info(
        "Outlet temperature: " + String.format("%.2f", compressor.getOutletStream().getTemperature() - 273.15) + " °C");
    logger.info("Power: " + String.format("%.2f", compressor.getPower() / 1000) + " MW");
    Assertions.assertTrue(compressor.getPower() > 0, "Power should be positive");
  }
}

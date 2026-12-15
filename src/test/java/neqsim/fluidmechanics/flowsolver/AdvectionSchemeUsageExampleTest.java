package neqsim.fluidmechanics.flowsolver;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import neqsim.fluidmechanics.flowsystem.onephaseflowsystem.pipeflowsystem.PipeFlowSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Example demonstrating how to configure advection schemes for compositional tracking.
 *
 * <p>
 * This test serves as documentation and shows practical usage of the advection scheme API.
 * </p>
 *
 * @author ESOL
 */
public class AdvectionSchemeUsageExampleTest {
  private static final Logger logger = LogManager.getLogger(AdvectionSchemeUsageExampleTest.class);
  private SystemInterface naturalGas;
  private SystemInterface nitrogen;

  @BeforeEach
  void setUp() {
    // Create natural gas composition
    naturalGas = new SystemSrkEos(280.0, 50.0);
    naturalGas.addComponent("methane", 0.90);
    naturalGas.addComponent("ethane", 0.05);
    naturalGas.addComponent("propane", 0.03);
    naturalGas.addComponent("nitrogen", 0.02);
    naturalGas.createDatabase(true);
    naturalGas.setMixingRule("classic");
    naturalGas.init(0);
    naturalGas.init(1);

    // Create nitrogen for gas switching
    nitrogen = new SystemSrkEos(280.0, 50.0);
    nitrogen.addComponent("methane", 0.02);
    nitrogen.addComponent("ethane", 0.01);
    nitrogen.addComponent("propane", 0.00);
    nitrogen.addComponent("nitrogen", 0.97);
    nitrogen.createDatabase(true);
    nitrogen.setMixingRule("classic");
    nitrogen.init(0);
    nitrogen.init(1);
  }

  @Test
  @DisplayName("Example: Configure advection scheme for pipeline simulation")
  void demonstrateAdvectionSchemeConfiguration() {
    // Create a pipe flow system
    PipeFlowSystem pipe = new PipeFlowSystem();

    // Print available schemes and their properties
    logger.info("=== Available Advection Schemes ===\n");

    for (AdvectionScheme scheme : AdvectionScheme.values()) {
      logger.info(scheme.getDisplayName() + ":");
      logger.info("  Order of accuracy: " + scheme.getOrder());
      logger.info("  Max CFL: " + scheme.getMaxCFL());
      logger.info("  Uses TVD limiter: " + scheme.usesTVD());
      logger.info("  Dispersion reduction: " + String.format("%.0f×", 1.0 / scheme.getDispersionReductionFactor()));

    }

    // Example: Setting different schemes
    logger.info("=== Scheme Selection Examples ===\n");

    // Default scheme (most stable, highest dispersion)
    pipe.setAdvectionScheme(AdvectionScheme.FIRST_ORDER_UPWIND);
    logger.info("1. FIRST_ORDER_UPWIND (default)");
    logger.info("   Best for: Initial testing, very coarse grids, stability focus");
    logger.info("   Dispersion: High (front spreads ~40m over 100m pipe with 1m grid)\n");

    // Recommended scheme for compositional tracking
    pipe.setAdvectionScheme(AdvectionScheme.TVD_VAN_LEER);
    logger.info("2. TVD_VAN_LEER (recommended for compositional tracking)");
    logger.info("   Best for: General compositional tracking, gas switching scenarios");
    logger.info("   Dispersion: ~7× lower than first-order upwind");
    logger.info("   Properties: Monotone, never creates new extrema, smooth limiter\n");

    // Most accurate for sharp fronts
    pipe.setAdvectionScheme(AdvectionScheme.TVD_SUPERBEE);
    logger.info("3. TVD_SUPERBEE (sharpest front preservation)");
    logger.info("   Best for: Sharp composition fronts, phase transitions");
    logger.info("   Dispersion: ~12× lower than first-order upwind");
    logger.info("   Caution: May be too compressive for smooth solutions\n");

    // Most conservative TVD scheme
    pipe.setAdvectionScheme(AdvectionScheme.TVD_MINMOD);
    logger.info("4. TVD_MINMOD (most conservative TVD)");
    logger.info("   Best for: Problems with strong shocks, maximum stability with TVD");
    logger.info("   Dispersion: ~3× lower than first-order upwind\n");

    // High accuracy for smooth solutions
    pipe.setAdvectionScheme(AdvectionScheme.QUICK);
    logger.info("5. QUICK (highest formal accuracy)");
    logger.info("   Best for: Smooth composition profiles, high accuracy needs");
    logger.info("   Dispersion: ~20× lower than first-order upwind");
    logger.info("   Caution: May oscillate near discontinuities (not monotone)\n");
  }

}

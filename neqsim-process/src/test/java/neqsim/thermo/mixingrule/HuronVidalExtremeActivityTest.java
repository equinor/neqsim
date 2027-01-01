package neqsim.thermo.mixingrule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.List;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.ThermodynamicModelTest;
import neqsim.thermo.component.ComponentGEInterface;
import neqsim.thermo.phase.PhaseEos;
import neqsim.thermo.phase.PhaseEosInterface;
import neqsim.thermo.system.SystemFurstElectrolyteEos;
import neqsim.thermo.system.SystemFurstElectrolyteEosMod2004;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks the Huron-Vidal rule for ions whose activity coefficient is outside the range of a double.
 *
 * @author ESOL
 * @version 1.0
 */
class HuronVidalExtremeActivityTest extends neqsim.NeqSimTest {
  /** Temperature in kelvin. */
  private static final double TEMPERATURE = 303.15;
  /** Pressure in bara. */
  private static final double PRESSURE = 1.01325;
  /** Moles of water, which is one kilogram. */
  private static final double WATER_MOLES = 55.5;

  /**
   * Creates water, with a chloride salt if a cation is given.
   *
   * @param model "Furst" or "Mod2004"
   * @param cation divalent cation, or null for pure water
   * @param saltMoles moles of the salt
   * @return initialized fluid after a TP flash
   */
  private static SystemInterface flashedBrine(String model, String cation, double saltMoles) {
    SystemInterface fluid = model.equals("Furst") ? new SystemFurstElectrolyteEos(TEMPERATURE, PRESSURE)
        : new SystemFurstElectrolyteEosMod2004(TEMPERATURE, PRESSURE);
    fluid.addComponent("water", WATER_MOLES);
    if (cation != null) {
      fluid.addComponent(cation, saltMoles);
      fluid.addComponent("Cl-", 2.0 * saltMoles);
    }
    fluid.setMixingRule(4);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  /**
   * A trace of salt must not change the density of water.
   *
   * @param model equation of state
   * @param cation cation of the salt
   */
  @ParameterizedTest
  @CsvSource({"Furst, Ca++", "Furst, Mg++", "Furst, Sr++", "Mod2004, Ca++", "Mod2004, Mg++"})
  void traceOfSaltKeepsTheDensityOfWater(String model, String cation) {
    double water = flashedBrine(model, null, 0.0).getPhase(0).getPhysicalProperties().getDensity();
    SystemInterface brine = flashedBrine(model, cation, 1.0e-6);

    assertEquals(1, brine.getNumberOfPhases());
    assertEquals(water, brine.getPhase(0).getPhysicalProperties().getDensity(), 1.0e-4 * water);
    for (int i = 0; i < brine.getPhase(0).getNumberOfComponents(); i++) {
      assertTrue(Double.isFinite(brine.getPhase(0).getComponent(i).getLogFugacityCoefficient()),
          brine.getPhase(0).getComponent(i).getComponentName());
    }
  }

  /**
   * The calculated volume must be a root of the equation of state, also above trace concentrations.
   *
   * @param cation cation of the salt
   */
  @ParameterizedTest
  @ValueSource(strings = {"Ca++", "Mg++"})
  void volumeSolvesThePressureEquation(String cation) {
    for (double saltMoles : new double[] {1.0e-6, 1.0e-4, 1.0e-2, 0.1}) {
      SystemInterface brine = flashedBrine("Furst", cation, saltMoles);
      assertEquals(PRESSURE, ((PhaseEos) brine.getPhase(0)).calcPressure(), 1.0e-5, "salt moles " + saltMoles);
    }
  }

  /**
   * The derivatives of the fugacity coefficients agree with each other when ln(gamma) is used directly.
   */
  @Test
  void fugacityCoefficientsAreConsistent() {
    SystemInterface brine = flashedBrine("Furst", "Ca++", 1.0e-3);
    brine.init(3);
    ThermodynamicModelTest consistency = new ThermodynamicModelTest(brine);
    assertTrue(consistency.checkFugacityCoefficients());
    assertTrue(consistency.checkFugacityCoefficientsDP());
  }

  /**
   * A parameter that is not a number gives an error instead of the start value of the volume iteration.
   *
   * @param model equation of state
   */
  @ParameterizedTest
  @ValueSource(strings = {"Furst", "Mod2004"})
  void notANumberParameterIsRefused(String model) {
    SystemInterface brine = flashedBrine(model, "Ca++", 1.0e-3);
    HVMixingRulesInterface rule = (HVMixingRulesInterface) ((PhaseEosInterface) brine.getPhase(0)).getMixingRule();
    rule.setHVDijTParameter(0, 1, Double.NaN);
    assertThrows(RuntimeException.class, () -> brine.init(1));
  }

  /**
   * The stored logarithm replaces gamma only where gamma is not representable.
   */
  @Test
  void logarithmFallsBackOnlyOutsideTheRangeOfADouble() {
    assertEquals(Math.log(2.5), ComponentGEInterface.logActivityCoefficient(2.5, 7.0), 0.0);
    assertEquals(0.0, ComponentGEInterface.logActivityCoefficient(1.0, -30.0), 0.0);
    assertEquals(800.0, ComponentGEInterface.logActivityCoefficient(Math.exp(800.0), 800.0), 0.0);
    assertEquals(-2000.0, ComponentGEInterface.logActivityCoefficient(Math.exp(-2000.0), -2000.0), 0.0);
    assertEquals(-740.0, ComponentGEInterface.logActivityCoefficient(Math.exp(-740.0), -740.0), 0.0);
    assertTrue(Double.isNaN(ComponentGEInterface.logActivityCoefficient(Double.NaN, Double.NaN)));
  }

  /**
   * The user gets one warning for each ion with such parameters, and none for the other ions.
   */
  @Test
  void warnsOncePerIon() {
    List<String> warnings = new ArrayList<>();
    AbstractAppender appender = new AbstractAppender("extreme-activity", null, null, true, Property.EMPTY_ARRAY) {
      @Override
      public void append(LogEvent event) {
        warnings.add(event.getMessage().getFormattedMessage());
      }
    };
    Logger logger = (Logger) LogManager.getLogger(EosMixingRuleHandler.class.getName() + ".extremeActivity");
    Level original = logger.getLevel();
    EosMixingRuleHandler.REPORTED_EXTREME_ACTIVITIES.clear();
    appender.start();
    logger.addAppender(appender);
    logger.setLevel(Level.WARN);
    try {
      flashedBrine("Furst", "Mg++", 1.0e-3);
      flashedBrine("Furst", "Mg++", 1.0e-2);
      flashedBrine("Furst", "Sr++", 1.0e-3);
    } finally {
      logger.removeAppender(appender);
      logger.setLevel(original);
      appender.stop();
    }
    assertEquals(1, warnings.size(), warnings.toString());
    assertTrue(warnings.get(0).contains("Mg++"));
  }

  /**
   * A cubic equation of state keeps the gas phase and the density of water beside a trace of salt.
   */
  @Test
  void gasAndWaterKeepTwoPhasesWithSrk() {
    SystemInterface fluid = new SystemSrkEos(TEMPERATURE, 10.0);
    fluid.addComponent("methane", 1.0);
    fluid.addComponent("water", WATER_MOLES);
    fluid.addComponent("Ca++", 1.0e-6);
    fluid.addComponent("Cl-", 2.0e-6);
    fluid.setMixingRule(4);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    assertEquals(2, fluid.getNumberOfPhases());
    assertEquals(997.0, fluid.getPhase(1).getPhysicalProperties().getDensity(), 1.0);
  }
}

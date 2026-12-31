package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import neqsim.thermo.mixingrule.EosMixingRuleType;

/**
 * Checks warnings for model-specific binary interaction parameters.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class CpaMixingRuleDiagnosticTest {
  /** The warning is scoped to CPA and does not change the selected rule. */
  @Test
  void classicCpaWarnsOnceForRepeatedConfiguration() {
    List<String> warnings = new ArrayList<>();
    AbstractAppender appender = new AbstractAppender("cpa-selection", null, null, true, Property.EMPTY_ARRAY) {
      @Override
      public void append(LogEvent event) {
        warnings.add(event.getMessage().getFormattedMessage());
      }
    };
    appender.start();
    Logger logger = (Logger) LogManager.getLogger(SystemThermo.class.getName() + ".mixingRule");
    Level original = logger.getLevel();
    logger.addAppender(appender);
    logger.setLevel(Level.WARN);
    try {
      SystemSrkCPAstatoil cpa = new SystemSrkCPAstatoil(278.15, 100.0);
      cpa.addComponent("CO2", 0.9975);
      cpa.addComponent("water", 0.0025);
      cpa.setMixingRule(7);
      cpa.setMixingRule(9);
      cpa.setMixingRule(10);
      cpa.setMixingRule("classic");
      cpa.setMixingRule(2);
      cpa.setMixingRule(EosMixingRuleType.CLASSIC);
      assertEquals(EosMixingRuleType.CLASSIC, cpa.getMixingRule());
      SystemSrkEos control = new SystemSrkEos(278.15, 100.0);
      control.addComponent("CO2", 1.0);
      control.setMixingRule("classic");
    } finally {
      logger.removeAppender(appender);
      logger.setLevel(original);
      appender.stop();
    }
    assertEquals(1, warnings.size(), warnings.toString());
    assertTrue(warnings.get(0).contains("CLASSIC (2)"), warnings.get(0));
    assertTrue(warnings.get(0).contains("CLASSIC_TX_CPA (10)"), warnings.get(0));
  }
}

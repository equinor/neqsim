package neqsim.physicalproperties.interfaceproperties.surfacetension;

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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks the surface tension of salt solutions against measured values.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class BrineSurfaceTensionTest {
  /** Moles of water in one kilogram. */
  private static final double WATER_MOLES = 55.508;

  /**
   * Creates an empty fluid at atmospheric pressure.
   *
   * @param model model name
   * @param temperature temperature in kelvin
   * @return empty fluid
   */
  private static SystemInterface createFluid(String model, double temperature) {
    switch (model) {
    case "MM":
      return new SystemElectrolyteCPAMM(temperature, 1.01325);
    case "PITZER":
      return new SystemPitzer(temperature, 1.01325);
    default:
      return new SystemElectrolyteCPAstatoil(temperature, 1.01325);
    }
  }

  /**
   * Flashes one kilogram of water with nitrogen and dissolved ions.
   *
   * @param model model name
   * @param temperature temperature in kelvin
   * @param ions ion names and mole amounts, alternating
   * @return flashed fluid with gas and brine
   */
  private static SystemInterface brine(String model, double temperature, Object... ions) {
    SystemInterface fluid = createFluid(model, temperature);
    fluid.addComponent("nitrogen", 5.0);
    fluid.addComponent("water", WATER_MOLES);
    for (int i = 0; i < ions.length; i += 2) {
      fluid.addComponent((String) ions[i], ((Number) ions[i + 1]).doubleValue());
    }
    if ("PITZER".equals(model)) {
      fluid.setMixingRule("classic");
    } else {
      fluid.setMixingRule(10);
    }
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    assertEquals(2, fluid.getNumberOfPhases());
    return fluid;
  }

  /**
   * Gives the surface tension between gas and brine.
   *
   * @param fluid flashed fluid
   * @return surface tension in mN/m
   */
  private static double tension(SystemInterface fluid) {
    return fluid.getInterfacialTension(0, 1) * 1000.0;
  }

  /**
   * Compares with measured values: NaCl and NaI from Chen et al. (2017), doi:10.1021/acs.jced.7b00503, CaCl2 and Na2SO4
   * from Sadeghi et al. (2010), doi:10.1007/s10765-010-0725-9. The NaCl values were not used for the ion values.
   *
   * @param cation cation name
   * @param cationsPerSalt number of cations in the salt
   * @param anion anion name
   * @param anionsPerSalt number of anions in the salt
   * @param molality mol salt per kg water
   * @param temperature temperature in kelvin
   * @param measured measured surface tension in mN/m
   */
  @ParameterizedTest
  @CsvSource({"Na+,1,Cl-,1,1.901,298.15,74.90", "Na+,1,Cl-,1,5.704,298.15,81.41", "Na+,1,I-,1,2.858,298.15,74.90",
      "Ca++,1,Cl-,2,1.978,303.15,77.53", "Na+,2,SO4--,1,1.545,303.15,76.28"})
  void agreesWithMeasuredBrines(String cation, double cationsPerSalt, String anion, double anionsPerSalt,
      double molality, double temperature, double measured) {
    for (String model : new String[] {"STATOIL", "MM", "PITZER"}) {
      SystemInterface fluid = brine(model, temperature, cation, cationsPerSalt * molality, anion,
          anionsPerSalt * molality);
      assertEquals(measured, tension(fluid), 0.03 * measured, model);
    }
  }

  /** With less and less salt the value goes to that of water, and the order of the phases does not matter. */
  @Test
  void diluteBrineApproachesWater() {
    double water = tension(brine("MM", 298.15));
    SystemInterface dilute = brine("MM", 298.15, "Na+", 1.0e-4, "Cl-", 1.0e-4);
    assertEquals(water, tension(dilute), 0.01);
    assertEquals(water, tension(brine("MM", 298.15, "Na+", 1.0e-6, "Cl-", 1.0e-6)), 0.01);
    ParachorSurfaceTension model = new ParachorSurfaceTension(dilute);
    assertEquals(model.calcSurfaceTension(0, 1), model.calcSurfaceTension(1, 0), 1.0e-12);
  }

  /** An acid lowers the surface tension. */
  @Test
  void hydrochloricAcidLowersTension() {
    double water = tension(brine("STATOIL", 298.15));
    double acid = tension(brine("STATOIL", 298.15, "H3O+", 1.0, "Cl-", 1.0));
    assertEquals(-0.28, acid - water, 0.05);
  }

  /** The calculation works on a copy and leaves the brine as it was. */
  @Test
  void fluidIsNotChanged() {
    SystemInterface fluid = brine("STATOIL", 298.15, "K+", 2.0, "Cl-", 2.0);
    PhaseInterface aqueous = fluid.getPhase(1);
    double volume = aqueous.getMolarVolume();
    double density = aqueous.getPhysicalProperties().getDensity();
    double potassium = aqueous.getComponent("K+").getx();
    double moles = aqueous.getNumberOfMolesInPhase();
    double first = tension(fluid);
    assertEquals(first, tension(fluid), 0.0);
    assertEquals(volume, aqueous.getMolarVolume(), 0.0);
    assertEquals(density, aqueous.getPhysicalProperties().getDensity(), 0.0);
    assertEquals(potassium, aqueous.getComponent("K+").getx(), 0.0);
    assertEquals(moles, aqueous.getNumberOfMolesInPhase(), 0.0);
  }

  /** An ion without a known value is left out with one warning, and does not disturb the result. */
  @Test
  void unknownIonIsReportedOnce() {
    List<String> messages = new ArrayList<>();
    AbstractAppender appender = new AbstractAppender("ions", null, null, true, Property.EMPTY_ARRAY) {
      @Override
      public void append(LogEvent event) {
        messages.add(event.getMessage().getFormattedMessage());
      }
    };
    appender.start();
    Logger logger = (Logger) LogManager.getLogger(ParachorSurfaceTension.class);
    Level level = logger.getLevel();
    logger.addAppender(appender);
    logger.setLevel(Level.WARN);
    try {
      SystemInterface fluid = brine("STATOIL", 298.15, "Na+", 1.0, "HCO3-", 1.0);
      double tension = tension(fluid);
      assertEquals(tension, tension(fluid), 0.0);
      assertTrue(tension > 70.0 && tension < 76.0, "surface tension " + tension);
    } finally {
      logger.removeAppender(appender);
      logger.setLevel(level);
    }
    assertEquals(1, messages.size());
    assertTrue(messages.get(0).contains("HCO3-"), messages.get(0));
  }
}

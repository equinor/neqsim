package neqsim.thermo.mixingrule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.sql.ResultSet;
import org.h2.tools.Csv;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.ThermodynamicModelTest;
import neqsim.thermo.phase.PhaseEosInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks the composition-dependent rule when the two limits of a pair have their own temperature coefficients.
 *
 * <p>
 * The parameter values are synthetic. They exercise the equations and the database columns {@code cpakijxT_SRK} and
 * {@code cpakjixT_SRK}; they are not fitted to measurements.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ClassicTxDirectionalTemperatureTest {
  /** Phase amounts of the ternary fixture in mol. */
  private static final double[] MOLES = {0.6, 1.1, 0.3};
  /** Columns of a table from before the two temperature-coefficient columns. */
  private static final String LEGACY_COLUMNS = "COMP1,COMP2,cpakijT_SRK,cpakijx_SRK,cpakjix_SRK";
  /** Columns of the bundled table that the loader reads. */
  private static final String FULL_COLUMNS = LEGACY_COLUMNS + ",cpakijxT_SRK,cpakjixT_SRK";

  /**
   * The interaction parameter is the mole-weighted mean of the two limits, each evaluated at the temperature.
   *
   * @param temperatureType zero for linear T dependence, one for inverse T
   */
  @ParameterizedTest
  @ValueSource(ints = {0, 1})
  void interactionParameterWeighsTwoTemperatureDependentLimits(int temperatureType) {
    EosMixingRuleHandler.ClassicSRKT2x rule = directionalRule(temperatureType);
    double temperature = 370.0;
    PhaseInterface phase = phase(temperature, MOLES);
    double law = temperatureType == 1 ? 1.0 / temperature : temperature;
    for (int i = 0; i < 3; i++) {
      for (int j = 0; j < 3; j++) {
        if (i == j) {
          assertEquals(0.0, rule.getkij(phase, temperature, i, j), 0.0);
          continue;
        }
        double firstLimit = rule.getBinaryInteractionParameterij(i, j)
            + rule.getBinaryInteractionParameterijT1(i, j) * law;
        double secondLimit = rule.getBinaryInteractionParameterji(i, j)
            + rule.getBinaryInteractionParameterjiT1(i, j) * law;
        double expected = (MOLES[i] * firstLimit + MOLES[j] * secondLimit) / (MOLES[i] + MOLES[j]);
        assertEquals(expected, rule.getkij(phase, temperature, i, j), 1e-15);
        assertEquals(rule.getkij(phase, temperature, i, j), rule.getkij(phase, temperature, j, i), 1e-15);
      }
    }
  }

  /**
   * Temperature derivatives of the attraction follow finite differences when the two coefficients of a pair differ.
   *
   * @param temperatureType zero for linear T dependence, one for inverse T
   * @param scale total mole-count multiplier
   */
  @ParameterizedTest
  @CsvSource({"0,1", "0,5", "1,1", "1,5"})
  void temperatureDerivativesMatchFiniteDifferences(int temperatureType, double scale) {
    EosMixingRuleHandler.ClassicSRKT2x rule = directionalRule(temperatureType);
    double[] moles = scaled(scale);
    double temperature = 370.0;
    double step = 0.01;
    PhaseInterface center = phase(temperature, moles);
    PhaseInterface plus = phase(temperature + step, moles);
    PhaseInterface minus = phase(temperature - step, moles);
    double numerical = (rule.calcA(plus, temperature + step, 40, 3) - rule.calcA(minus, temperature - step, 40, 3))
        / (2 * step);
    assertEquals(numerical, firstTemperatureDerivative(rule, center), Math.abs(numerical) * 1e-7);
    double numericalSecond = (firstTemperatureDerivative(rule, plus) - firstTemperatureDerivative(rule, minus))
        / (2 * step);
    assertEquals(numericalSecond, rule.calcATT(center, temperature, 40, 3), Math.abs(numericalSecond) * 1e-7);
    for (int i = 0; i < 3; i++) {
      double partial = (rule.calcAi(i, plus, temperature + step, 40, 3)
          - rule.calcAi(i, minus, temperature - step, 40, 3)) / (2 * step);
      assertEquals(partial, rule.calcAiT(i, center, temperature, 40, 3), Math.abs(partial) * 1e-7);
    }
  }

  /**
   * First and second mole derivatives of the attraction follow finite differences when the two coefficients differ.
   *
   * @param temperatureType zero for linear T dependence, one for inverse T
   * @param scale total mole-count multiplier
   */
  @ParameterizedTest
  @CsvSource({"0,1", "0,5", "1,1", "1,5"})
  void compositionDerivativesMatchFiniteDifferences(int temperatureType, double scale) {
    EosMixingRuleHandler.ClassicSRKT2x rule = directionalRule(temperatureType);
    double[] moles = scaled(scale);
    double temperature = 370.0;
    PhaseInterface center = phase(temperature, moles);
    for (int j = 0; j < 3; j++) {
      double step = 1e-4 * moles[j];
      PhaseInterface plus = phase(temperature, shifted(moles, j, step));
      PhaseInterface minus = phase(temperature, shifted(moles, j, -step));
      double first = (rule.calcA(plus, temperature, 40, 3) - rule.calcA(minus, temperature, 40, 3)) / (2 * step);
      assertEquals(first, rule.calcAi(j, center, temperature, 40, 3), Math.abs(first) * 1e-7);
      for (int i = 0; i < 3; i++) {
        double second = (rule.calcAi(i, plus, temperature, 40, 3) - rule.calcAi(i, minus, temperature, 40, 3))
            / (2 * step);
        assertEquals(second, rule.calcAij(i, j, center, temperature, 40, 3), Math.abs(second) * 1e-6);
      }
    }
  }

  /**
   * Giving both limits the coefficient they already share must reproduce the earlier three-parameter rule exactly.
   *
   * @param temperatureType zero for linear T dependence, one for inverse T
   */
  @ParameterizedTest
  @ValueSource(ints = {0, 1})
  void equalCoefficientsReproduceTheSharedCoefficientExactly(int temperatureType) {
    double shared = temperatureType == 0 ? -0.0002 : 30.0;
    EosMixingRuleHandler.ClassicSRKT2x legacy = handler(temperatureType).new ClassicSRKT2x();
    EosMixingRuleHandler.ClassicSRKT2x directional = handler(temperatureType).new ClassicSRKT2x();
    for (int i = 0; i < 3; i++) {
      for (int j = i + 1; j < 3; j++) {
        setLimits(legacy, i, j);
        setLimits(directional, i, j);
        legacy.setBinaryInteractionParameterT1(i, j, shared);
        directional.setBinaryInteractionParameterijT1(i, j, shared);
        directional.setBinaryInteractionParameterjiT1(i, j, shared);
      }
    }
    double temperature = 370.0;
    PhaseInterface phase = phase(temperature, MOLES);
    assertEquals(legacy.calcA(phase, temperature, 40, 3), directional.calcA(phase, temperature, 40, 3), 0.0);
    assertEquals(legacy.calcATT(phase, temperature, 40, 3), directional.calcATT(phase, temperature, 40, 3), 0.0);
    for (int i = 0; i < 3; i++) {
      assertEquals(legacy.calcAi(i, phase, temperature, 40, 3), directional.calcAi(i, phase, temperature, 40, 3), 0.0);
      assertEquals(legacy.calcAiT(i, phase, temperature, 40, 3), directional.calcAiT(i, phase, temperature, 40, 3),
          0.0);
      for (int j = 0; j < 3; j++) {
        assertEquals(legacy.calcAij(i, j, phase, temperature, 40, 3),
            directional.calcAij(i, j, phase, temperature, 40, 3), 0.0);
      }
    }
  }

  /**
   * The shared setter keeps its meaning: one coefficient for both limits, replacing any directional values.
   */
  @Test
  void sharedSetterAppliesToBothLimits() {
    EosMixingRuleHandler.ClassicSRKT2x rule = directionalRule(0);
    assertNotEquals(rule.getBinaryInteractionParameterijT1(0, 1), rule.getBinaryInteractionParameterjiT1(0, 1));
    assertEquals(rule.getBinaryInteractionParameterijT1(0, 1), rule.getBinaryInteractionParameterjiT1(1, 0), 0.0);
    rule.setBinaryInteractionParameterT1(0, 1, 7.0e-4);
    assertEquals(7.0e-4, rule.getBinaryInteractionParameterT1(0, 1), 0.0);
    assertEquals(7.0e-4, rule.getBinaryInteractionParameterijT1(0, 1), 0.0);
    assertEquals(7.0e-4, rule.getBinaryInteractionParameterjiT1(0, 1), 0.0);
    assertEquals(7.0e-4, rule.getBinaryInteractionParameterijT1(1, 0), 0.0);
    assertEquals(7.0e-4, rule.getBinaryInteractionParameterjiT1(1, 0), 0.0);
  }

  /**
   * External mixing rules compiled against the shared-coefficient API inherit the new methods.
   *
   * @param direction suffix of the directional limit
   * @throws NoSuchMethodException if a method is removed or its signature changes
   */
  @ParameterizedTest
  @ValueSource(strings = {"ij", "ji"})
  void directionalMethodsRemainOptionalForExternalRules(String direction) throws NoSuchMethodException {
    Class<EosMixingRulesInterface> api = EosMixingRulesInterface.class;
    assertTrue(api.getMethod("getBinaryInteractionParameter" + direction, int.class, int.class).isDefault());
    assertTrue(api.getMethod("getBinaryInteractionParameter" + direction + "T1", int.class, int.class).isDefault());
    assertTrue(api.getMethod("setBinaryInteractionParameter" + direction + "T1", int.class, int.class, double.class)
        .isDefault());
  }

  /**
   * A table without the two columns, or a row that leaves them blank, gives both limits the shared coefficient.
   *
   * @param columns CSV schema
   * @throws Exception if the synthetic fixture cannot be read
   */
  @ParameterizedTest
  @ValueSource(strings = {LEGACY_COLUMNS, FULL_COLUMNS})
  void missingOrBlankColumnsUseTheSharedCoefficient(String columns) throws Exception {
    EosMixingRuleHandler handler = load(columns, "TEG,water,0.00044,-0.2459,-0.3435", false, 0.00044);
    EosMixingRulesInterface rule = handler.new ClassicVdW();
    assertEquals(0.00044, rule.getBinaryInteractionParameterijT1(0, 1), 0.0);
    assertEquals(0.00044, rule.getBinaryInteractionParameterjiT1(0, 1), 0.0);
    assertEquals(0.00044, rule.getBinaryInteractionParameterijT1(1, 0), 0.0);
    assertEquals(0.00044, rule.getBinaryInteractionParameterjiT1(1, 0), 0.0);
    // A legacy caller can edit the shared matrix directly. Both limits must still follow it.
    handler.intparamT[0][1] = 0.00073;
    assertEquals(0.00073, rule.getBinaryInteractionParameterijT1(0, 1), 0.0);
    assertEquals(0.00073, rule.getBinaryInteractionParameterjiT1(0, 1), 0.0);
  }

  /**
   * Populated columns belong to the row's COMP1-rich and COMP2-rich limits whatever the component order of the fluid.
   *
   * @param reversed whether the fluid component order is reversed relative to COMP1/COMP2
   * @throws Exception if the synthetic fixture cannot be read
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void populatedColumnsKeepTheirDirection(boolean reversed) throws Exception {
    EosMixingRuleHandler handler = load(FULL_COLUMNS, "TEG,water,0.00044,-0.2459,-0.3435,0.0003,-0.0007", reversed,
        0.00044);
    int teg = reversed ? 1 : 0;
    int water = reversed ? 0 : 1;
    EosMixingRulesInterface rule = handler.new ClassicVdW();
    assertEquals(0.0003, rule.getBinaryInteractionParameterijT1(teg, water), 0.0);
    assertEquals(0.0003, rule.getBinaryInteractionParameterjiT1(water, teg), 0.0);
    assertEquals(-0.0007, rule.getBinaryInteractionParameterjiT1(teg, water), 0.0);
    assertEquals(-0.0007, rule.getBinaryInteractionParameterijT1(water, teg), 0.0);
    assertEquals(0.00044, rule.getBinaryInteractionParameterT1(teg, water), 0.0);
  }

  /**
   * One populated column changes only its own limit.
   *
   * @throws Exception if the synthetic fixture cannot be read
   */
  @Test
  void singlePopulatedColumnLeavesTheOtherLimitShared() throws Exception {
    EosMixingRuleHandler handler = load(FULL_COLUMNS, "TEG,water,0.00044,-0.2459,-0.3435,,-0.0007", false, 0.00044);
    EosMixingRulesInterface rule = handler.new ClassicVdW();
    assertEquals(0.00044, rule.getBinaryInteractionParameterijT1(0, 1), 0.0);
    assertEquals(-0.0007, rule.getBinaryInteractionParameterjiT1(0, 1), 0.0);
  }

  /**
   * A populated coefficient that is not a finite number is an input error, not a silent fallback.
   *
   * @param invalidValue malformed coefficient
   */
  @ParameterizedTest
  @ValueSource(strings = {"NaN", "Infinity", "-Infinity", "not-a-number"})
  void rejectsInvalidCoefficient(String invalidValue) {
    assertThrows(IllegalArgumentException.class,
        () -> load(FULL_COLUMNS, "TEG,water,0.00044,-0.2459,-0.3435," + invalidValue + ",-0.0007", false, 0.00044));
  }

  /**
   * The bundled table leaves the two columns blank, so a bundled composition-dependent pair keeps one coefficient.
   */
  @Test
  void bundledTegWaterPairKeepsItsSharedCoefficient() {
    SystemInterface fluid = new SystemSrkCPAstatoil(298.15, 10.0);
    fluid.addComponent("TEG", 0.4);
    fluid.addComponent("water", 0.6);
    fluid.setMixingRule(10);
    EosMixingRulesInterface rule = ((PhaseEosInterface) fluid.getPhase(0)).getEosMixingRule();
    assertEquals("classic-CPA_Tx", rule.getName());
    assertEquals(0.000441331, rule.getBinaryInteractionParameterT1(0, 1), 0.0);
    assertEquals(0.000441331, rule.getBinaryInteractionParameterijT1(0, 1), 0.0);
    assertEquals(0.000441331, rule.getBinaryInteractionParameterjiT1(0, 1), 0.0);
    assertEquals(-0.245871147, rule.getBinaryInteractionParameterij(0, 1), 0.0);
    assertEquals(-0.34348577, rule.getBinaryInteractionParameterji(0, 1), 0.0);
    // Converting the pair to four parameters leaves the water-rich and TEG-rich limits at 298.15 K unchanged
    // when both coefficients keep the shared value.
    rule.setBinaryInteractionParameterijT1(0, 1, 0.000441331);
    rule.setBinaryInteractionParameterjiT1(0, 1, 0.000441331);
    assertEquals(0.000441331, rule.getBinaryInteractionParameterT1(0, 1), 0.0);
  }

  /**
   * The documented way to give a pair four parameters: set them on every phase and reselect rule 10. A symmetric pair
   * then moves to the composition-dependent rule, and the fluid keeps its thermodynamic identities.
   */
  @Test
  void fourParameterPairSelectsCompositionDependentRuleAndStaysConsistent() {
    SystemInterface fluid = new SystemSrkCPAstatoil(323.15, 60.0);
    fluid.addComponent("water", 0.5);
    fluid.addComponent("methane", 0.5);
    fluid.setMixingRule(10);
    assertEquals("classic-CPA_T", ((PhaseEosInterface) fluid.getPhase(0)).getEosMixingRule().getName());

    int water = 0;
    int methane = 1;
    for (PhaseInterface phase : fluid.getPhases()) {
      if (phase == null) {
        continue;
      }
      EosMixingRulesInterface rule = ((PhaseEosInterface) phase).getEosMixingRule();
      rule.setBinaryInteractionParameterij(water, methane, -0.80); // water-rich limit
      rule.setBinaryInteractionParameterji(water, methane, -0.70); // methane-rich limit
      rule.setBinaryInteractionParameterijT1(water, methane, 0.0026); // its temperature coefficient, 1/K
      rule.setBinaryInteractionParameterjiT1(water, methane, 0.0021);
      phase.resetMixingRule(EosMixingRuleType.CLASSIC_TX_CPA); // now classic-CPA_Tx
    }

    EosMixingRulesInterface rule = ((PhaseEosInterface) fluid.getPhase(0)).getEosMixingRule();
    assertEquals("classic-CPA_Tx", rule.getName());
    assertEquals(0.0026, rule.getBinaryInteractionParameterijT1(water, methane), 0.0);
    assertEquals(0.0021, rule.getBinaryInteractionParameterjiT1(water, methane), 0.0);

    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    assertEquals(2, fluid.getNumberOfPhases());
    PhaseInterface aqueous = fluid.getPhase("aqueous");
    double law = fluid.getTemperature();
    double waterMoles = aqueous.getComponent(water).getNumberOfMolesInPhase();
    double methaneMoles = aqueous.getComponent(methane).getNumberOfMolesInPhase();
    double expected = (waterMoles * (-0.80 + 0.0026 * law) + methaneMoles * (-0.70 + 0.0021 * law))
        / (waterMoles + methaneMoles);
    assertEquals(expected, ((EosMixingRuleHandler.ClassicSRKT2x) aqueous.getMixingRule()).getkij(aqueous,
        fluid.getTemperature(), water, methane), 1e-14);

    ThermodynamicModelTest checker = new ThermodynamicModelTest(fluid);
    checker.setMaxError(1.0e-8);
    assertTrue(checker.checkFugacityCoefficients(), "residual Gibbs energy");
    assertTrue(checker.checkFugacityCoefficientsDT(), "temperature derivatives");
    assertTrue(checker.checkFugacityCoefficientsDP(), "pressure derivatives");
    assertTrue(checker.checkFugacityCoefficientsDn(), "Gibbs-Duhem");
    assertTrue(checker.checkFugacityCoefficientsDn2(), "composition Hessian symmetry");
    checker.setMaxError(1.0e-6);
    assertTrue(checker.checkNumerically(), "numerical d(ln phi)/dT, dP and dn");
  }

  /**
   * Builds a ternary rule in which the two limits of every pair differ in value and in temperature coefficient.
   *
   * @param temperatureType zero for linear T dependence, one for inverse T
   * @return composition-dependent rule with four parameters per pair
   */
  private static EosMixingRuleHandler.ClassicSRKT2x directionalRule(int temperatureType) {
    EosMixingRuleHandler.ClassicSRKT2x rule = handler(temperatureType).new ClassicSRKT2x();
    for (int i = 0; i < 3; i++) {
      for (int j = i + 1; j < 3; j++) {
        setLimits(rule, i, j);
        rule.setBinaryInteractionParameterijT1(i, j, (temperatureType == 0 ? -0.0002 : 30.0) * (i + j + 1));
        rule.setBinaryInteractionParameterjiT1(i, j, (temperatureType == 0 ? 0.0003 : -45.0) * (j + 1));
      }
    }
    return rule;
  }

  /**
   * Sets the two temperature-independent limits of a pair.
   *
   * @param rule rule to configure
   * @param i first component
   * @param j second component
   */
  private static void setLimits(EosMixingRuleHandler.ClassicSRKT2x rule, int i, int j) {
    rule.setBinaryInteractionParameter(i, j, 0.04);
    rule.setBinaryInteractionParameterij(i, j, 0.01 * (i + j + 1));
    rule.setBinaryInteractionParameterji(i, j, 0.12 * (i + j + 1));
  }

  /**
   * Allocates a ternary handler without directional temperature coefficients, as built before they existed.
   *
   * @param temperatureType zero for linear T dependence, one for inverse T
   * @return handler with zero parameters
   */
  private static EosMixingRuleHandler handler(int temperatureType) {
    EosMixingRuleHandler handler = new EosMixingRuleHandler();
    handler.intparam = new double[3][3];
    handler.intparamij = new double[3][3];
    handler.intparamji = new double[3][3];
    handler.intparamT = new double[3][3];
    handler.intparamTType = new int[][] {{temperatureType, temperatureType, temperatureType},
        {temperatureType, temperatureType, temperatureType}, {temperatureType, temperatureType, temperatureType}};
    return handler;
  }

  /**
   * Sums the temperature/composition derivatives using degree-two homogeneity in the amounts.
   *
   * @param rule attraction mixing rule
   * @param phase fixed-composition phase
   * @return extensive attraction temperature derivative
   */
  private static double firstTemperatureDerivative(EosMixingRuleHandler.ClassicSRKT2x rule, PhaseInterface phase) {
    double sum = 0;
    for (int i = 0; i < 3; i++) {
      sum += 0.5 * phase.getComponent(i).getNumberOfMolesInPhase()
          * rule.calcAiT(i, phase, phase.getTemperature(), 40, 3);
    }
    return sum;
  }

  /**
   * Scales the fixture amounts.
   *
   * @param scale mole-count multiplier
   * @return scaled amounts in mol
   */
  private static double[] scaled(double scale) {
    return new double[] {MOLES[0] * scale, MOLES[1] * scale, MOLES[2] * scale};
  }

  /**
   * Changes the amount of one component.
   *
   * @param moles amounts in mol
   * @param component component to change
   * @param change added amount in mol
   * @return new amounts in mol
   */
  private static double[] shifted(double[] moles, int component, double change) {
    double[] result = moles.clone();
    result[component] += change;
    return result;
  }

  /**
   * Initializes pure-component attraction functions independently of the rule under test.
   *
   * @param temperature temperature in K
   * @param moles phase amounts in mol
   * @return initialized gas-root phase
   */
  private static PhaseInterface phase(double temperature, double[] moles) {
    SystemInterface fluid = new SystemSrkEos(temperature, 40);
    fluid.addComponent("methane", moles[0]);
    fluid.addComponent("ethane", moles[1]);
    fluid.addComponent("n-heptane", moles[2]);
    fluid.setMixingRule(2);
    fluid.init(0);
    fluid.init(3);
    return fluid.getPhase(0);
  }

  /**
   * Runs the row loader used by the mixing-rule setup without changing global database state.
   *
   * @param columns CSV schema
   * @param values CSV row
   * @param reversed whether the fluid component order is reversed relative to COMP1/COMP2
   * @param shared the pair's shared temperature coefficient
   * @return handler containing the loaded coefficients
   * @throws Exception if the synthetic fixture cannot be read
   */
  private static EosMixingRuleHandler load(String columns, String values, boolean reversed, double shared)
      throws Exception {
    try (ResultSet row = new Csv().read(new StringReader(columns + "\n" + values + "\n"), null)) {
      assertTrue(row.next());
      EosMixingRuleHandler handler = new EosMixingRuleHandler();
      handler.intparamT = new double[][] {{0.0, shared}, {shared, 0.0}};
      int[] indices = EosMixingRuleHandler.findDirectionalTemperatureColumns(row.getMetaData());
      handler.loadDirectionalTemperatureCoefficients(row, indices, reversed ? 1 : 0, reversed ? 0 : 1, shared);
      return handler;
    }
  }
}

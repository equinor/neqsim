package neqsim.thermodynamicoperations.flashops.reactiveflash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemFurstElectrolyteEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Solves random reactive electrolyte feeds and checks each converged state without using the solver.
 *
 * @author NeqSim
 * @version 1.0
 */
class ReactiveFlashSweepTest extends neqsim.NeqSimTest {
  /**
   * Create a fluid with its product species.
   *
   * @param model Furst, CPA or Pitzer
   * @param declared whether the reactions of the database define equilibrium
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param feed alternating component names and amounts in mol
   * @return fluid ready for a flash
   */
  private static SystemInterface create(String model, boolean declared, double temperature, double pressure,
      Object... feed) {
    SystemInterface fluid = "Furst".equals(model) ? new SystemFurstElectrolyteEos(temperature, pressure)
        : "Pitzer".equals(model) ? new SystemPitzer(temperature, pressure)
            : new SystemElectrolyteCPAstatoil(temperature, pressure);
    for (int i = 0; i < feed.length; i += 2) {
      fluid.addComponent((String) feed[i], ((Number) feed[i + 1]).doubleValue());
    }
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    fluid.setMixingRule("Furst".equals(model) ? 4 : 10);
    fluid.setMultiPhaseCheck(true);
    fluid.isChemicalSystem(declared);
    return fluid;
  }

  /**
   * Draw a feed with water, CO2 and, by chance, methane, heptane, salt and caustic.
   *
   * @param random random source
   * @return alternating component names and amounts in mol
   */
  private static Object[] drawFeed(Random random) {
    double water = 0.2 + 10.0 * random.nextDouble();
    double salt = random.nextInt(4) == 0 ? 0.0 : 0.05 * water * random.nextDouble();
    double caustic = random.nextInt(4) == 0 ? 0.02 * water * random.nextDouble() : 0.0;
    List<Object> feed = new ArrayList<Object>();
    add(feed, "water", water);
    add(feed, "CO2", Math.pow(10.0, -4.0 + 4.3 * random.nextDouble()));
    add(feed, "methane", random.nextInt(4) == 0 ? 0.0 : Math.pow(10.0, -2.0 + 3.0 * random.nextDouble()));
    add(feed, "n-heptane", random.nextInt(3) == 0 ? random.nextDouble() : 0.0);
    add(feed, "Na+", salt + caustic);
    add(feed, "Cl-", salt);
    add(feed, "OH-", caustic);
    return feed.toArray();
  }

  /**
   * Add a component that is present.
   *
   * @param feed feed description
   * @param name component name
   * @param moles amount in mol
   */
  private static void add(List<Object> feed, String name, double moles) {
    if (moles > 0.0) {
      feed.add(name);
      feed.add(moles);
    }
  }

  /**
   * Check phase fractions, elements, charge, neutral fugacities and declared constants of a state.
   *
   * @param fluid flashed fluid
   * @param formula balances of the fluid
   * @param balance element and charge amounts of the feed
   * @param label case description
   */
  private static void verify(SystemInterface fluid, FormulaMatrix formula, double[] balance, String label) {
    int count = fluid.getNumberOfComponents();
    double[] moles = new double[count];
    double total = 0.0;
    double fractions = 0.0;
    for (int j = 0; j < fluid.getNumberOfPhases(); j++) {
      fractions += fluid.getBeta(j);
      for (int i = 0; i < count; i++) {
        moles[i] += fluid.getPhase(j).getComponent(i).getNumberOfMolesInPhase();
        total += fluid.getPhase(j).getComponent(i).getNumberOfMolesInPhase();
      }
    }
    assertEquals(1.0, fractions, 1.0e-8, label);
    double[] held = formula.computeElementVector(moles);
    for (int k = 0; k < balance.length; k++) {
      assertEquals(balance[k], held[k], 1.0e-6 * total, label + " " + formula.getElementNames()[k]);
    }
    for (int i = 0; i < count; i++) {
      double reference = Double.NaN;
      for (int j = 0; j < fluid.getNumberOfPhases() && !formula.isIon(i); j++) {
        double x = fluid.getPhase(j).getComponent(i).getx();
        if (x < 1.0e-14) {
          continue;
        }
        double potential = Math.log(x) + fluid.getPhase(j).getComponent(i).getLogFugacityCoefficient();
        reference = Double.isNaN(reference) ? potential : reference;
        assertEquals(reference, potential, 1.0e-3, label + " fugacity of " + formula.getComponentNames()[i]);
      }
    }
    if (fluid.isChemicalSystem() && fluid.hasPhaseType("aqueous")) {
      assertTrue(fluid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() < 1.0e-5, label);
    }
  }

  /**
   * Nearly all feeds must converge, and every converged state must be a true equilibrium.
   *
   * @param model fluid model
   * @param declared whether declared constants define equilibrium
   */
  @ParameterizedTest
  @CsvSource({"Furst,true", "Furst,false", "CPA,true", "CPA,false", "Pitzer,true"})
  void convergedStatesAreEquilibria(String model, boolean declared) {
    Random random = new Random(6305);
    int converged = 0;
    for (int sample = 0; sample < 25; sample++) {
      double temperature = 278.0 + 115.0 * random.nextDouble();
      double pressure = Math.exp(Math.log(200.0) * random.nextDouble());
      Object[] feed = drawFeed(random);
      SystemInterface fluid = create(model, declared, temperature, pressure, feed);
      FormulaMatrix formula = new FormulaMatrix(fluid);
      double[] moles = new double[fluid.getNumberOfComponents()];
      for (int i = 0; i < moles.length; i++) {
        moles[i] = fluid.getComponent(i).getNumberOfmoles();
      }
      double[] balance = formula.computeElementVector(moles);
      ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
      flash.run();
      if (flash.isConverged()) {
        converged++;
        verify(fluid, formula, balance,
            model + " " + temperature + " K " + pressure + " bara " + java.util.Arrays.toString(feed));
      }
    }
    assertTrue(converged >= 23, "Only " + converged + " of 25 feeds converged");
  }

  /** The ordinary flash loses the salt of this feed. The reactive flash must not depend on it. */
  @Test
  void sourBrineKeepsItsSalt() {
    SystemInterface fluid = create("CPA", true, 313.15, 20.0, "methane", 7.0, "CO2", 0.3, "H2S", 0.1, "water", 3.0,
        "Na+", 0.05, "Cl-", 0.05);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(2, fluid.getNumberOfPhases());
    assertEquals(0.05, fluid.getPhase("aqueous").getComponent("Na+").getNumberOfMolesInPhase(), 1.0e-8);
  }

  /** A gas that takes up all water holds no ions, so it must be accepted as a gas without a forced liquid. */
  @Test
  void evaporatedWaterGivesOneGas() {
    SystemInterface fluid = create("CPA", true, 374.5, 1.91, "water", 6.9, "CO2", 0.0074, "methane", 9.86);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(1, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType("gas"));
  }

  /** A model without enthalpy and entropy for its ion activities must refuse an energy flash. */
  @Test
  void energyFlashNeedsMatchingEnthalpy() {
    SystemInterface fluid = create("Pitzer", true, 303.15, 14.0, "methane", 7.0, "CO2", 0.5, "water", 2.3, "Na+", 0.1,
        "Cl-", 0.1);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.reactiveTPflash();
    fluid.init(2);
    ReactiveMultiphasePHflash flash = new ReactiveMultiphasePHflash(fluid, fluid.getEnthalpy());
    flash.run();
    assertFalse(flash.isConverged());
  }

  /** A copy must keep reactions frozen when the original has them frozen. */
  @Test
  void cloneKeepsReactionsFrozen() {
    SystemInterface fluid = create("Furst", false, 303.15, 5.0, "CO2", 0.1, "water", 10.0);
    assertFalse(fluid.clone().isChemicalSystem());
    fluid.isChemicalSystem(true);
    assertTrue(fluid.clone().isChemicalSystem());
  }

  /** The carbonate ion has ln(phi) near -745 at low temperature, where the coefficient itself underflows to zero. */
  @Test
  void logarithmicFugacityDoesNotUnderflow() {
    SystemInterface fluid = create("Furst", false, 278.4, 61.46, "CO2", 0.001, "water", 5.0);
    double[] reference = fluid.createReactionStandardState(new FormulaMatrix(fluid).getReactiveSpecies())
        .getLogReferenceFugacities();
    for (double value : reference) {
      assertTrue(Double.isFinite(value));
    }
    double warmer = create("Furst", false, 280.0, 61.46, "CO2", 0.001, "water", 5.0)
        .createReactionStandardState(new FormulaMatrix(fluid).getReactiveSpecies()).getLogReferenceFugacities()[5];
    assertEquals(warmer, reference[5], 6.0);
  }
}

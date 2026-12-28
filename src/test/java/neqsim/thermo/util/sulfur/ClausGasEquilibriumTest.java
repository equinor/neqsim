package neqsim.thermo.util.sulfur;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Tests of enthalpies and equilibria of Claus gases against reference values and thermodynamic identities. */
class ClausGasEquilibriumTest {
  /** Universal gas constant [J/(mol K)]. */
  private static final double R = 8.31446261815324;

  /** Heats of formation at 298.15 K from the NIST-JANAF tables, in kJ/mol. */
  @ParameterizedTest
  @CsvSource({"H2S, -20.5", "SO2, -296.8", "COS, -138.4", "CS2, 116.9", "WATER, -241.8", "OXYGEN, 0.0", "NITROGEN, 0.0",
      "HYDROGEN, 0.0", "CO, -110.5", "CO2, -393.5", "METHANE, -74.6", "AMMONIA, -45.9", "S2, 128.6"})
  void heatOfFormationMatchesReference(ClausGasSpecies species, double expectedKJPerMol) {
    assertEquals(expectedKJPerMol, species.enthalpyJPerMol(298.15) / 1000.0, 0.3);
  }

  /** The Gibbs-Helmholtz relation, d(G/RT)/dT = -H/(R T^2), connects the two properties of every species. */
  @Test
  void gibbsEnergyIsConsistentWithEnthalpy() {
    for (ClausGasSpecies species : ClausGasSpecies.values()) {
      for (double temperature : new double[] {350.0, 700.0, 1400.0, 2200.0}) {
        double slope = (species.reducedGibbsEnergy(temperature + 0.1) - species.reducedGibbsEnergy(temperature - 0.1))
            / 0.2;
        double expected = -species.enthalpyJPerMol(temperature) / (R * temperature * temperature);
        assertEquals(expected, slope, 1.0e-6 + 1.0e-5 * Math.abs(expected), species + " at " + temperature + " K");
      }
    }
  }

  /**
   * The Claus reaction gives off about 105 kJ per mole of SO2 in a converter, where the sulfur is mostly S6 to S8, and
   * takes up about 45 kJ in the furnace, where it is S2.
   */
  @Test
  void clausReactionIsExothermicInConverterAndEndothermicInFurnace() {
    assertTrue(clausHeat(513.15) < -80000.0 && clausHeat(513.15) > -110000.0, "240 C: " + clausHeat(513.15));
    assertEquals(45000.0, clausHeat(1500.0), 8000.0);
  }

  /** The heat of condensation of sulfur is in line with the slope of the vapour-pressure table. */
  @Test
  void heatOfCondensationMatchesVapourPressure() {
    double temperature = 435.0;
    double pressure = SulfurThermodynamics.calculateVapourPressureBar(temperature);
    SulfurVapourState vapour = SulfurThermodynamics.calculateVapourState(temperature, 1.0, 1.0, 1.0e-4);
    double heatPerMolecule = (vapour.getEnthalpyJ()
        - 1.0e-4 * SulfurThermodynamics.calculateLiquidEnthalpyJPerMolAtoms(temperature)) / vapour.getMoleculeMoles();
    double slope = (Math.log(SulfurThermodynamics.calculateVapourPressureBar(temperature + 5.0))
        - Math.log(SulfurThermodynamics.calculateVapourPressureBar(temperature - 5.0)))
        / (1.0 / (temperature - 5.0) - 1.0 / (temperature + 5.0));
    assertTrue(pressure > 0.0);
    assertEquals(R * slope, heatPerMolecule, 0.10 * R * slope);
  }

  /** The vapour state agrees with the allotrope fractions at the pressure that it finds. */
  @ParameterizedTest
  @CsvSource({"420.0, 1.0e-5", "700.0, 0.3", "1500.0, 0.3", "1500.0, 1.0e-20"})
  void vapourStateAgreesWithAllotropeFractions(double temperature, double sulfurAtoms) {
    SulfurVapourState state = SulfurThermodynamics.calculateVapourState(temperature, 1.5, 1.0, sulfurAtoms);
    double meanAtoms = SulfurThermodynamics.calculateMeanSulfurAtomsPerMolecule(temperature,
        state.getPartialPressureBar());
    assertEquals(sulfurAtoms, meanAtoms * state.getMoleculeMoles(), 1.0e-9 * sulfurAtoms);
    double expectedPressure = 1.5 * state.getMoleculeMoles() / (1.0 + state.getMoleculeMoles());
    assertEquals(expectedPressure, state.getPartialPressureBar(), 1.0e-9 * expectedPressure);
  }

  /** At the calculated extent the forward and backward reactions are in balance. */
  @ParameterizedTest
  @CsvSource({"500.0", "900.0", "1500.0"})
  void clausExtentFulfilsTheEquilibriumCondition(double temperature) {
    double extent = ClausGasEquilibrium.calculateClausExtent(temperature, 1.7, 0.6, 0.3, 0.4, 1.7, 0.0);
    assertTrue(extent > 0.0 && extent < 0.3);
    SulfurVapourState sulfur = SulfurThermodynamics.calculateVapourState(temperature, 1.7, 3.0 - extent, 3.0 * extent);
    double s2Pressure = sulfur.getPartialPressureBar()
        * SulfurThermodynamics.calculateAllotropeMoleFractions(temperature, sulfur.getPartialPressureBar()).get("S2");
    double pressurePerMole = (1.7 - sulfur.getPartialPressureBar()) / (3.0 - extent);
    double balance = 2.0 * potential(ClausGasSpecies.WATER, temperature, (0.4 + 2.0 * extent) * pressurePerMole)
        + 1.5 * (SulfurThermodynamics.reducedGibbsEnergies(temperature)[0] + Math.log(s2Pressure))
        - 2.0 * potential(ClausGasSpecies.H2S, temperature, (0.6 - 2.0 * extent) * pressurePerMole)
        - potential(ClausGasSpecies.SO2, temperature, (0.3 - extent) * pressurePerMole);
    assertEquals(0.0, balance, 1.0e-6);
  }

  /** The conversion is high in a cold converter, lowest near 550 C, and rises again in the furnace. */
  @Test
  void clausConversionHasAMinimumBetweenConverterAndFurnace() {
    double cold = ClausGasEquilibrium.calculateClausExtent(500.0, 1.7, 0.6, 0.3, 0.4, 1.7, 0.0);
    double middle = ClausGasEquilibrium.calculateClausExtent(820.0, 1.7, 0.6, 0.3, 0.4, 1.7, 0.0);
    double hot = ClausGasEquilibrium.calculateClausExtent(1500.0, 1.7, 0.6, 0.3, 0.4, 1.7, 0.0);
    assertTrue(cold > hot && hot > middle, cold + ", " + middle + ", " + hot);
  }

  /** Missing reactants give no reaction, and a gas with too much sulfur and water is not reversed. */
  @Test
  void clausExtentHandlesMissingReactants() {
    assertEquals(0.0, ClausGasEquilibrium.calculateClausExtent(900.0, 1.7, 0.0, 0.3, 0.4, 1.0, 0.0));
    assertEquals(0.0, ClausGasEquilibrium.calculateClausExtent(900.0, 1.7, 0.6, 0.0, 0.4, 1.0, 0.0));
    assertEquals(0.0, ClausGasEquilibrium.calculateClausExtent(900.0, 1.7, 1.0e-6, 1.0e-6, 1.0, 1.0, 3.0), 1.0e-15);
    assertThrows(IllegalArgumentException.class,
        () -> ClausGasEquilibrium.calculateClausExtent(Double.NaN, 1.7, 0.6, 0.3, 0.4, 1.0, 0.0));
    assertThrows(IllegalArgumentException.class,
        () -> ClausGasEquilibrium.calculateClausExtent(900.0, 1.7, 0.6, 0.3, 0.4, 1.0, -1.0));
  }

  /** The full equilibrium keeps every element and has no driving force left in independent reactions. */
  @ParameterizedTest
  @CsvSource({"700.0", "1100.0", "1550.0", "2300.0"})
  void fullEquilibriumKeepsElementsAndHasNoDrivingForce(double temperature) {
    double[] feed = new double[ClausGasSpecies.values().length];
    feed[ClausGasSpecies.H2S.ordinal()] = 0.7;
    feed[ClausGasSpecies.CO2.ordinal()] = 0.2;
    feed[ClausGasSpecies.METHANE.ordinal()] = 0.02;
    feed[ClausGasSpecies.AMMONIA.ordinal()] = 0.05;
    feed[ClausGasSpecies.OXYGEN.ordinal()] = 0.45;
    feed[ClausGasSpecies.NITROGEN.ordinal()] = 1.7;
    double[] result = ClausGasEquilibrium.calculateFullEquilibrium(temperature, 1.7, feed, 0.0, 0.1);

    for (int element = 0; element < ClausGasSpecies.NUMBER_OF_ELEMENTS; element++) {
      double before = 0.0;
      double after = element == ClausGasSpecies.NUMBER_OF_ELEMENTS - 1 ? result[ClausGasSpecies.S2.ordinal()] : 0.0;
      for (ClausGasSpecies species : ClausGasSpecies.values()) {
        if (species != ClausGasSpecies.S2) {
          before += species.getAtoms(element) * feed[species.ordinal()];
          after += species.getAtoms(element) * result[species.ordinal()];
        }
      }
      assertEquals(before, after, 1.0e-9 * before);
    }
    // CO + H2O = CO2 + H2 and COS + H2O = CO2 + H2S have equal moles on both sides, so the pressure cancels.
    assertEquals(0.0, drivingForce(result, temperature, ClausGasSpecies.CO, ClausGasSpecies.WATER, ClausGasSpecies.CO2,
        ClausGasSpecies.HYDROGEN), 1.0e-7);
    assertEquals(0.0, drivingForce(result, temperature, ClausGasSpecies.COS, ClausGasSpecies.WATER, ClausGasSpecies.CO2,
        ClausGasSpecies.H2S), 1.0e-7);
  }

  /** Gases with only some of the elements work, and a gas without reacting species is refused. */
  @Test
  void fullEquilibriumHandlesMissingElements() {
    double[] feed = new double[ClausGasSpecies.values().length];
    assertThrows(IllegalArgumentException.class,
        () -> ClausGasEquilibrium.calculateFullEquilibrium(1200.0, 1.0, feed, 0.0, 1.0));
    feed[ClausGasSpecies.H2S.ordinal()] = 1.0;
    double[] result = ClausGasEquilibrium.calculateFullEquilibrium(1200.0, 1.0, feed, 0.0, 0.0);
    assertEquals(0.0, result[ClausGasSpecies.CO2.ordinal()]);
    assertEquals(result[ClausGasSpecies.HYDROGEN.ordinal()], result[ClausGasSpecies.S2.ordinal()], 1.0e-9);
    assertTrue(result[ClausGasSpecies.HYDROGEN.ordinal()] > 0.05);
  }

  /**
   * Calculates the heat of the Claus reaction with sulfur as an equilibrium vapour.
   *
   * @param temperature temperature [K]
   * @return heat of reaction [J per mol of SO2], negative when heat is given off
   */
  private static double clausHeat(double temperature) {
    double sulfur = SulfurThermodynamics.calculateVapourState(temperature, 1.0, 100.0, 3.0).getEnthalpyJ();
    return 2.0 * ClausGasSpecies.WATER.enthalpyJPerMol(temperature) + sulfur
        - 2.0 * ClausGasSpecies.H2S.enthalpyJPerMol(temperature) - ClausGasSpecies.SO2.enthalpyJPerMol(temperature);
  }

  /**
   * Calculates the reduced chemical potential of a species.
   *
   * @param species species
   * @param temperature temperature [K]
   * @param pressure partial pressure [bar]
   * @return chemical potential divided by RT
   */
  private static double potential(ClausGasSpecies species, double temperature, double pressure) {
    return species.reducedGibbsEnergy(temperature) + Math.log(pressure);
  }

  /**
   * Calculates the driving force of a reaction a + b = c + d.
   *
   * @param moles gas composition
   * @param temperature temperature [K]
   * @param a first reactant
   * @param b second reactant
   * @param c first product
   * @param d second product
   * @return reduced Gibbs energy of reaction
   */
  private static double drivingForce(double[] moles, double temperature, ClausGasSpecies a, ClausGasSpecies b,
      ClausGasSpecies c, ClausGasSpecies d) {
    return potential(c, temperature, moles[c.ordinal()]) + potential(d, temperature, moles[d.ordinal()])
        - potential(a, temperature, moles[a.ordinal()]) - potential(b, temperature, moles[b.ordinal()]);
  }
}

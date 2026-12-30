package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.pvtsimulation.util.WaterPropertyCorrelations;
import neqsim.thermo.ThermodynamicModelTest;
import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.component.ComponentGePitzer;
import neqsim.thermo.component.ComponentSrkCPAMM;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePitzer;
import neqsim.thermo.phase.PitzerParameterDatasets;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks that the electrolyte CPA-MM model is thermodynamically consistent and reproduces mean ionic activity and
 * osmotic coefficients.
 *
 * <p>
 * The amount derivative of the short-range term used to omit its packing-fraction term, and the ions omitted the
 * association term. The mean ionic activity coefficient still looked right, because the omission cancels against the
 * infinite-dilution reference, but the water activity was above one and the osmotic coefficient of a 1 mol/kg NaCl
 * solution was -2.0. Both properties are asserted here against references that can be traced.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SystemElectrolyteCPAMMConsistencyTest {
  /** Reference temperature in kelvin. */
  private static final double TEMPERATURE = 298.15;
  /** Reference pressure in bara. */
  private static final double PRESSURE = 1.01325;

  /**
   * Creates a flashed single-salt solution in one kilogram of water.
   *
   * @param cation cation name
   * @param anion anion name
   * @param cationsPerSalt cations per formula unit
   * @param anionsPerSalt anions per formula unit
   * @param molality salt molality in mol/kg
   * @return flashed CPA-MM fluid
   * @throws Exception if the flash fails
   */
  private static SystemElectrolyteCPAMM solution(String cation, String anion, double cationsPerSalt,
      double anionsPerSalt, double molality) throws Exception {
    return solution(PhaseElectrolyteCPAMM.IonSolventModel.SHORT_RANGE, cation, anion, cationsPerSalt, anionsPerSalt,
        molality);
  }

  /**
   * Creates a flashed single-salt solution in one kilogram of water with a given ion-solvent model.
   *
   * @param model ion-solvent interaction model
   * @param cation cation name
   * @param anion anion name
   * @param cationsPerSalt cations per formula unit
   * @param anionsPerSalt anions per formula unit
   * @param molality salt molality in mol/kg
   * @return flashed CPA-MM fluid
   * @throws Exception if the flash fails
   */
  private static SystemElectrolyteCPAMM solution(PhaseElectrolyteCPAMM.IonSolventModel model, String cation,
      String anion, double cationsPerSalt, double anionsPerSalt, double molality) throws Exception {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(TEMPERATURE, PRESSURE);
    fluid.setIonSolventModel(model);
    fluid.addComponent("water", 55.508);
    fluid.addComponent(cation, cationsPerSalt * molality);
    fluid.addComponent(anion, anionsPerSalt * molality);
    fluid.setMixingRule(10);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    return fluid;
  }

  /**
   * Calculates the mean ionic activity coefficient on the molality scale, which is the scale of tabulated data.
   * {@code getMeanIonicActivity} returns the mole-fraction scale, larger by the factor 1/x_water (3.6 percent at 1
   * mol/kg and 11 percent at 3 mol/kg of a 1:1 salt).
   *
   * @param fluid flashed single-salt solution
   * @param cation cation name
   * @param anion anion name
   * @return mean ionic activity coefficient
   */
  private static double meanActivity(SystemElectrolyteCPAMM fluid, String cation, String anion) {
    PhaseInterface phase = fluid.getPhase(0);
    double value = phase.getMolalMeanIonicActivity(phase.getComponent(cation).getComponentNumber(),
        phase.getComponent(anion).getComponentNumber());
    fluid.init(1);
    return value;
  }

  /**
   * Calculates the osmotic coefficient of water.
   *
   * @param fluid flashed single-salt solution
   * @return osmotic coefficient
   */
  private static double osmoticCoefficient(SystemElectrolyteCPAMM fluid) {
    double value = fluid.getPhase(0).getOsmoticCoefficientOfWater();
    fluid.init(1);
    return value;
  }

  /**
   * Calculates the mean ionic activity and osmotic coefficient of a chloride with the PHREEQC pitzer.dat parameters
   * held by {@link PitzerParameterDatasets}.
   *
   * @param cation one of Ca++ and Mg++
   * @param molality salt molality in mol/kg
   * @return mean ionic activity coefficient and osmotic coefficient
   */
  private static double[] pitzerEarthAlkaliChloride(String cation, double molality) {
    SystemPitzer fluid = new SystemPitzer(TEMPERATURE, PRESSURE);
    fluid.addComponent("water", 55.508);
    fluid.addComponent("Ca++", "Ca++".equals(cation) ? molality : 0.0);
    fluid.addComponent("Mg++", "Mg++".equals(cation) ? molality : 0.0);
    fluid.addComponent("Cl-", 2.0 * molality);
    fluid.addComponent("SO4--", 0.0);
    fluid.setMixingRule("classic");
    fluid.init(0);
    PhasePitzer phase = (PhasePitzer) fluid.getPhase(1);
    PitzerParameterDatasets.applyPhreeqcCalciumMagnesiumChlorideSulfate(phase);
    double cationLogGamma = Math.log(((ComponentGePitzer) phase.getComponent(cation)).getGamma(phase,
        phase.getNumberOfComponents(), TEMPERATURE, PRESSURE, phase.getType()));
    double anionLogGamma = Math.log(((ComponentGePitzer) phase.getComponent("Cl-")).getGamma(phase,
        phase.getNumberOfComponents(), TEMPERATURE, PRESSURE, phase.getType()));
    return new double[] {Math.exp((cationLogGamma + 2.0 * anionLogGamma) / 3.0), phase.getOsmoticCoefficientOfWater()};
  }

  /**
   * Checks the Euler relation, the Gibbs-Duhem relation, the symmetry of the amount derivatives and the pressure and
   * temperature derivatives of the fugacity coefficients. All five failed before the amount derivatives were completed.
   *
   * @throws Exception if a flash fails
   */
  @Test
  void fugacityCoefficientsAreThermodynamicallyConsistent() throws Exception {
    for (double molality : new double[] {0.1, 1.0, 3.0}) {
      SystemElectrolyteCPAMM fluid = solution("Na+", "Cl-", 1.0, 1.0, molality);
      fluid.init(3);
      ThermodynamicModelTest consistency = new ThermodynamicModelTest(fluid);
      consistency.setMaxError(1.0e-6);
      String state = " at " + molality + " mol/kg NaCl";
      assertTrue(consistency.checkFugacityCoefficients(), "Euler relation" + state);
      assertTrue(consistency.checkFugacityCoefficientsDn(), "Gibbs-Duhem relation" + state);
      assertTrue(consistency.checkFugacityCoefficientsDn2(), "Symmetry of amount derivatives" + state);
      assertTrue(consistency.checkFugacityCoefficientsDP(), "Pressure derivative" + state);
      assertTrue(consistency.checkFugacityCoefficientsDT(), "Temperature derivative" + state);
    }
  }

  /**
   * Checks NaCl against the recommended values of Partanen and Partanen, J. Chem. Eng. Data 65 (2020) 5226-5239, DOI
   * 10.1021/acs.jced.0c00402, Tables 6 and 10 (CC BY 4.0).
   *
   * @throws Exception if a flash fails
   */
  @Test
  void sodiumChlorideMatchesTraceableExperimentSynthesis() throws Exception {
    double[][] reference = {{0.2, 0.7344, 0.9242}, {0.5, 0.684, 0.924}, {1.0, 0.662, 0.940}, {2.0, 0.677, 0.989}};
    for (double[] state : reference) {
      SystemElectrolyteCPAMM fluid = solution("Na+", "Cl-", 1.0, 1.0, state[0]);
      String label = " of NaCl at " + state[0] + " mol/kg";
      assertEquals(state[1], meanActivity(fluid, "Na+", "Cl-"), 0.05 * state[1], "Mean ionic activity" + label);
      assertEquals(state[2], osmoticCoefficient(fluid), 0.03, "Osmotic coefficient" + label);
    }
  }

  /**
   * Checks NaCl and KCl at 1 mol/kg against IPhreeqc 3.7.3 with pitzer.dat, the independent states also used by
   * {@code PitzerParameterDatasetsTest}: log10 of the mean activity coefficient, water activity and osmotic
   * coefficient.
   *
   * @throws Exception if a flash fails
   */
  @Test
  void alkaliChloridesMatchIndependentPhreeqcStates() throws Exception {
    String[] cations = {"Na+", "K+"};
    double[][] reference = {{-0.182289344126129, 0.966825193700153, 0.936358675023342},
        {-0.218728896047286, 0.968138038944173, 0.898697034760478}};
    for (int i = 0; i < cations.length; i++) {
      SystemElectrolyteCPAMM fluid = solution(cations[i], "Cl-", 1.0, 1.0, 1.0);
      double meanActivity = Math.pow(10.0, reference[i][0]);
      String label = " of 1 mol/kg " + cations[i] + " chloride";
      assertEquals(meanActivity, meanActivity(fluid, cations[i], "Cl-"), 0.05 * meanActivity,
          "Mean ionic activity" + label);
      double osmotic = osmoticCoefficient(fluid);
      assertEquals(reference[i][2], osmotic, 0.03, "Osmotic coefficient" + label);
      double waterActivity = Math.exp(-osmotic * 2.0 * 1.0 * 0.018015);
      assertEquals(reference[i][1], waterActivity, 1.5e-3, "Water activity" + label);
    }
  }

  /**
   * Checks CaCl2 and MgCl2 against the PHREEQC pitzer.dat parameters. One ion-water energy per cation reproduces the
   * steep rise of both properties with molality to within the stated limits.
   *
   * @throws Exception if a flash fails
   */
  @Test
  void earthAlkaliChloridesFollowPitzerReference() throws Exception {
    for (String cation : new String[] {"Ca++", "Mg++"}) {
      for (double molality : new double[] {0.5, 1.0, 2.0}) {
        double[] reference = pitzerEarthAlkaliChloride(cation, molality);
        SystemElectrolyteCPAMM fluid = solution(cation, "Cl-", 1.0, 2.0, molality);
        String label = " of " + molality + " mol/kg " + cation + " chloride";
        assertEquals(reference[0], meanActivity(fluid, cation, "Cl-"), 0.16 * reference[0],
            "Mean ionic activity" + label);
        assertEquals(reference[1], osmoticCoefficient(fluid), 0.11, "Osmotic coefficient" + label);
      }
    }
  }

  /**
   * Checks that dissolved salt lowers the water activity for every salt with refitted parameters. Before the amount
   * derivatives were completed it was above one.
   *
   * @throws Exception if a flash fails
   */
  @Test
  void waterActivityIsBelowOne() throws Exception {
    String[][] salts = {{"Na+", "1", "1"}, {"K+", "1", "1"}, {"Ca++", "1", "2"}, {"Mg++", "1", "2"}};
    for (String[] salt : salts) {
      double previous = 1.0;
      for (double molality : new double[] {0.1, 1.0, 3.0}) {
        double anions = Double.parseDouble(salt[2]);
        SystemElectrolyteCPAMM fluid = solution(salt[0], "Cl-", 1.0, anions, molality);
        double waterActivity = Math.exp(-osmoticCoefficient(fluid) * (1.0 + anions) * molality * 0.018015);
        assertTrue(waterActivity < previous, "Water activity must fall with molality for " + salt[0] + " chloride at "
            + molality + " mol/kg, was " + waterActivity);
        previous = waterActivity;
      }
    }
  }

  /**
   * Checks the five consistency relations for the Huron-Vidal form, whose ion-water term enters through the SRK energy
   * parameter and its temperature and amount derivatives.
   *
   * @throws Exception if a flash fails
   */
  @Test
  void huronVidalFormIsThermodynamicallyConsistent() throws Exception {
    for (double molality : new double[] {0.1, 1.0, 3.0}) {
      SystemElectrolyteCPAMM fluid = solution(PhaseElectrolyteCPAMM.IonSolventModel.HURON_VIDAL, "Na+", "Cl-", 1.0, 1.0,
          molality);
      fluid.init(3);
      ThermodynamicModelTest consistency = new ThermodynamicModelTest(fluid);
      consistency.setMaxError(1.0e-6);
      String state = " at " + molality + " mol/kg NaCl";
      assertTrue(consistency.checkFugacityCoefficients(), "Euler relation" + state);
      assertTrue(consistency.checkFugacityCoefficientsDn(), "Gibbs-Duhem relation" + state);
      assertTrue(consistency.checkFugacityCoefficientsDn2(), "Symmetry of amount derivatives" + state);
      assertTrue(consistency.checkFugacityCoefficientsDP(), "Pressure derivative" + state);
      assertTrue(consistency.checkFugacityCoefficientsDT(), "Temperature derivative" + state);
    }
  }

  /**
   * Checks that ions of the Huron-Vidal form carry the published sizes: no SRK energy parameter and the co-volume of a
   * sphere of the ion diameter, 2.19 and 13.79 cm3/mol for Na+ and Cl- (Olsen et al. 2023, Table 8, Zuo-Furst row).
   *
   * @throws Exception if the flash fails
   */
  @Test
  void huronVidalIonsUsePublishedSizes() throws Exception {
    SystemElectrolyteCPAMM fluid = solution(PhaseElectrolyteCPAMM.IonSolventModel.HURON_VIDAL, "Na+", "Cl-", 1.0, 1.0,
        1.0);
    ComponentEosInterface sodium = (ComponentEosInterface) fluid.getPhase(0).getComponent("Na+");
    ComponentEosInterface chloride = (ComponentEosInterface) fluid.getPhase(0).getComponent("Cl-");
    assertEquals(2.19, sodium.getb() * 10.0, 0.01, "Co-volume of Na+ in cm3/mol");
    assertEquals(13.79, chloride.getb() * 10.0, 0.01, "Co-volume of Cl- in cm3/mol");
    assertTrue(sodium.getaT() < 1.0e-30 && chloride.getaT() < 1.0e-30, "Ions have no SRK energy parameter");
  }

  /**
   * Checks the Huron-Vidal form with the published NaCl parameters, which are not refitted, against the recommended
   * values of Partanen and Partanen (2020) and against the salt effect on density of Batzle and Wang, Geophysics 57
   * (1992) 1396-1408, as implemented in {@link WaterPropertyCorrelations}. The published deviations of this parameter
   * set over 273 to 473 K are 3.2 percent in activity coefficient, 1.9 percent in osmotic coefficient and 0.5 percent
   * in density.
   *
   * @throws Exception if a flash fails
   */
  @Test
  void huronVidalFormReproducesSodiumChlorideData() throws Exception {
    double[][] reference = {{0.2, 0.7344, 0.9242}, {0.5, 0.684, 0.924}, {1.0, 0.662, 0.940}, {2.0, 0.677, 0.989}};
    for (double[] state : reference) {
      SystemElectrolyteCPAMM fluid = solution(PhaseElectrolyteCPAMM.IonSolventModel.HURON_VIDAL, "Na+", "Cl-", 1.0, 1.0,
          state[0]);
      String label = " of NaCl at " + state[0] + " mol/kg";
      assertEquals(state[1], meanActivity(fluid, "Na+", "Cl-"), 0.05 * state[1], "Mean ionic activity" + label);
      assertEquals(state[2], osmoticCoefficient(fluid), 0.03, "Osmotic coefficient" + label);
    }

    SystemElectrolyteCPAMM water = new SystemElectrolyteCPAMM(TEMPERATURE, PRESSURE);
    water.addComponent("water", 55.508);
    water.setMixingRule(10);
    new ThermodynamicOperations(water).TPflash();
    water.init(1);
    double waterDensity = water.getPhase(0).getDensity();
    double referenceWater = WaterPropertyCorrelations.brineDensityBatzleWang(TEMPERATURE, PRESSURE, 0.0);
    for (double molality : new double[] {1.0, 3.0, 6.0}) {
      SystemElectrolyteCPAMM fluid = solution(PhaseElectrolyteCPAMM.IonSolventModel.HURON_VIDAL, "Na+", "Cl-", 1.0, 1.0,
          molality);
      double massFraction = molality * 0.058443 / (1.0 + molality * 0.058443);
      double referenceRatio = WaterPropertyCorrelations.brineDensityBatzleWang(TEMPERATURE, PRESSURE, massFraction)
          / referenceWater;
      assertEquals(referenceRatio, fluid.getPhase(0).getDensity() / waterDensity, 0.01 * referenceRatio,
          "Density relative to water at " + molality + " mol/kg");
    }
  }

  /**
   * Checks that the Huron-Vidal form refuses an ion without parameters instead of mixing two model forms, and that
   * selecting the short-range form again restores its ion sizes.
   *
   * @throws Exception if a flash fails
   */
  @Test
  void huronVidalFormNeedsParametersForEveryIon() throws Exception {
    final SystemElectrolyteCPAMM unsupported = new SystemElectrolyteCPAMM(TEMPERATURE, PRESSURE);
    unsupported.addComponent("water", 55.508);
    unsupported.addComponent("Na+", 2.0);
    unsupported.addComponent("SO4--", 1.0);
    assertThrows(IllegalStateException.class,
        () -> unsupported.setIonSolventModel(PhaseElectrolyteCPAMM.IonSolventModel.HURON_VIDAL));

    for (int phase = 0; phase < unsupported.getNumberOfPhases(); phase++) {
      assertNull(((ComponentSrkCPAMM) unsupported.getPhase(phase).getComponent("Na+")).getHuronVidalData());
    }
    unsupported.removeComponent("SO4--");
    assertEquals(PhaseElectrolyteCPAMM.IonSolventModel.HURON_VIDAL, unsupported.getIonSolventModel());

    SystemElectrolyteCPAMM fluid = solution(PhaseElectrolyteCPAMM.IonSolventModel.HURON_VIDAL, "Na+", "Cl-", 1.0, 1.0,
        1.0);
    double huronVidalDensity = fluid.getPhase(0).getDensity();
    fluid.setIonSolventModel(PhaseElectrolyteCPAMM.IonSolventModel.SHORT_RANGE);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    SystemElectrolyteCPAMM shortRange = solution("Na+", "Cl-", 1.0, 1.0, 1.0);
    assertEquals(shortRange.getPhase(0).getDensity(), fluid.getPhase(0).getDensity(), 1.0e-6,
        "Density after switching back to the short-range form");
    assertTrue(Math.abs(huronVidalDensity - shortRange.getPhase(0).getDensity()) > 1.0,
        "The two forms differ in density");
  }

  /** Unsupported additions must preserve the inventory across ordinary and phase-specific entry points. */
  @Test
  void pinnedModelRejectsNewIonWithoutChangingInventory() {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(TEMPERATURE, PRESSURE);
    fluid.setIonSolventModel(PhaseElectrolyteCPAMM.IonSolventModel.HURON_VIDAL);
    fluid.addComponent("water", 55.508);
    double initialMoles = fluid.getTotalNumberOfMoles();
    assertThrows(IllegalStateException.class, () -> fluid.addComponent("SO4--", 1.0));
    assertThrows(IllegalStateException.class, () -> fluid.addComponent("SO4--", 1.0, 1));
    assertArrayEquals(new String[] {"water"}, fluid.getComponentNames());
    assertEquals(initialMoles, fluid.getTotalNumberOfMoles(), 0.0);
    for (int phase = 0; phase < fluid.getMaxNumberOfPhases(); phase++) {
      assertEquals(1, fluid.getPhase(phase).getNumberOfComponents());
    }
    fluid.addComponent("Na+", 1.0);
    fluid.addComponent("Cl-", 1.0);
    assertEquals(3, fluid.getNumberOfComponents());
  }

  /** Removing the last unsupported ion restores the automatic model and its solution properties. */
  @Test
  void automaticModelAfterIonRemovalMatchesFreshChlorideBrine() {
    SystemElectrolyteCPAMM fresh = new SystemElectrolyteCPAMM(TEMPERATURE, PRESSURE);
    fresh.addComponent("water", 55.508);
    fresh.addComponent("Na+", 1.0);
    fresh.addComponent("Cl-", 1.0);
    SystemElectrolyteCPAMM edited = fresh.clone();
    edited.addComponent("SO4--", 0.0);
    assertEquals(PhaseElectrolyteCPAMM.IonSolventModel.SHORT_RANGE, edited.getIonSolventModel());
    edited.removeComponent("SO4--");
    assertEquals(fresh.getIonSolventModel(), edited.getIonSolventModel());
    for (SystemElectrolyteCPAMM fluid : new SystemElectrolyteCPAMM[] {fresh, edited}) {
      fluid.setMixingRule(10);
      new ThermodynamicOperations(fluid).TPflash();
      fluid.init(1);
    }
    assertEquals(osmoticCoefficient(fresh), osmoticCoefficient(edited), 1.0e-10);
  }

  /**
   * Checks a gas over brine with the Huron-Vidal form: two phases, salt lowers the water content of the gas, and the
   * result does not depend on an earlier flash.
   *
   * @throws Exception if a flash fails
   */
  @Test
  void huronVidalGasBrineFlashFindsTwoPhases() throws Exception {
    double[] waterInGas = new double[2];
    for (int i = 0; i < 2; i++) {
      SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(313.15, 50.0);
      fluid.setIonSolventModel(PhaseElectrolyteCPAMM.IonSolventModel.HURON_VIDAL);
      fluid.addComponent("methane", 5.0);
      fluid.addComponent("CO2", 2.0);
      fluid.addComponent("water", 55.508);
      fluid.addComponent("Na+", i == 0 ? 1.0e-6 : 2.0);
      fluid.addComponent("Cl-", i == 0 ? 1.0e-6 : 2.0);
      fluid.setMixingRule(10);
      new ThermodynamicOperations(fluid).TPflash();
      assertEquals(2, fluid.getNumberOfPhases(), "Gas and aqueous phase");
      assertTrue(fluid.hasPhaseType(neqsim.thermo.phase.PhaseType.GAS), "Gas phase present");
      waterInGas[i] = fluid.getPhase(neqsim.thermo.phase.PhaseType.GAS).getComponent("water").getx();
      assertTrue(fluid.getPhase(neqsim.thermo.phase.PhaseType.GAS).getComponent("Na+").getx() < 1.0e-20,
          "Ions stay in the aqueous phase");
    }
    assertTrue(waterInGas[1] < waterInGas[0], "Salt lowers the water content of the gas");
    assertTrue(waterInGas[1] > 0.9 * waterInGas[0],
        "Two mol/kg NaCl lowers the water activity by less than ten percent");
  }

  /**
   * Checks that the ion-solvent form follows the ions of the fluid until a form is selected: Huron-Vidal when every ion
   * has Huron-Vidal parameters, short-range as soon as one ion has none.
   */
  @Test
  void ionSolventFormFollowsTheIons() {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(TEMPERATURE, PRESSURE);
    fluid.addComponent("water", 55.508);
    assertEquals(PhaseElectrolyteCPAMM.IonSolventModel.SHORT_RANGE, fluid.getIonSolventModel(), "No ions yet");
    fluid.addComponent("Na+", 1.0);
    fluid.addComponent("Cl-", 1.0);
    assertEquals(PhaseElectrolyteCPAMM.IonSolventModel.HURON_VIDAL, fluid.getIonSolventModel(), "NaCl brine");
    assertEquals(2.19, ((ComponentEosInterface) fluid.getPhase(0).getComponent("Na+")).calcb() * 10.0, 0.01,
        "Na+ co-volume of the Huron-Vidal form in cm3/mol");

    fluid.addComponent("SO4--", 0.05);
    assertEquals(PhaseElectrolyteCPAMM.IonSolventModel.SHORT_RANGE, fluid.getIonSolventModel(),
        "An ion without Huron-Vidal parameters");
    assertTrue(((ComponentEosInterface) fluid.getPhase(0).getComponent("Na+")).calcb() > 1.0,
        "Na+ is back on the short-range parameters");

    SystemElectrolyteCPAMM selected = new SystemElectrolyteCPAMM(TEMPERATURE, PRESSURE);
    selected.setIonSolventModel(PhaseElectrolyteCPAMM.IonSolventModel.SHORT_RANGE);
    selected.addComponent("water", 55.508);
    selected.addComponent("Na+", 1.0);
    selected.addComponent("Cl-", 1.0);
    assertEquals(PhaseElectrolyteCPAMM.IonSolventModel.SHORT_RANGE, selected.getIonSolventModel(),
        "A selected form is kept");
  }

  /**
   * Calculates reference activity and osmotic coefficients of a chloride brine with the PHREEQC pitzer.dat catalogue.
   *
   * @param cations cation names
   * @param molalities cation molalities in mol/kg, in the same order
   * @return molality-scale mean ionic activity coefficient of each chloride, followed by the osmotic coefficient
   */
  private static double[] pitzerChlorideBrine(String[] cations, double[] molalities) {
    SystemPitzer fluid = new SystemPitzer(TEMPERATURE, PRESSURE);
    fluid.addComponent("water", 55.508);
    double chloride = 0.0;
    for (int i = 0; i < cations.length; i++) {
      fluid.addComponent(cations[i], molalities[i]);
      chloride += (cations[i].endsWith("++") ? 2.0 : 1.0) * molalities[i];
    }
    fluid.addComponent("Cl-", chloride);
    fluid.setMixingRule("classic");
    fluid.init(0);
    PhasePitzer phase = (PhasePitzer) fluid.getPhase(1);
    PitzerParameterDatasets.applyCompletePhreeqcPitzerCatalog(phase);
    double anionLogGamma = Math.log(((ComponentGePitzer) phase.getComponent("Cl-")).getGamma(phase,
        phase.getNumberOfComponents(), TEMPERATURE, PRESSURE, phase.getType()));
    double[] result = new double[cations.length + 1];
    for (int i = 0; i < cations.length; i++) {
      double charge = cations[i].endsWith("++") ? 2.0 : 1.0;
      double cationLogGamma = Math.log(((ComponentGePitzer) phase.getComponent(cations[i])).getGamma(phase,
          phase.getNumberOfComponents(), TEMPERATURE, PRESSURE, phase.getType()));
      result[i] = Math.exp((cationLogGamma + charge * anionLogGamma) / (1.0 + charge));
    }
    result[cations.length] = phase.getOsmoticCoefficientOfWater();
    return result;
  }

  /**
   * Calculates the same properties with CPA-MM and the ion-solvent form that the fluid selects by itself.
   *
   * @param cations cation names
   * @param molalities cation molalities in mol/kg, in the same order
   * @return molality-scale mean ionic activity coefficient of each chloride, followed by the osmotic coefficient
   * @throws Exception if the flash fails
   */
  private static double[] modelChlorideBrine(String[] cations, double[] molalities) throws Exception {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(TEMPERATURE, PRESSURE);
    fluid.addComponent("water", 55.508);
    double chloride = 0.0;
    for (int i = 0; i < cations.length; i++) {
      fluid.addComponent(cations[i], molalities[i]);
      chloride += (cations[i].endsWith("++") ? 2.0 : 1.0) * molalities[i];
    }
    fluid.addComponent("Cl-", chloride);
    fluid.setMixingRule(10);
    assertEquals(PhaseElectrolyteCPAMM.IonSolventModel.HURON_VIDAL, fluid.getIonSolventModel(),
        "Na+, K+, Ca++, Mg++ and Cl- all have Huron-Vidal parameters");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    double[] result = new double[cations.length + 1];
    for (int i = 0; i < cations.length; i++) {
      result[i] = meanActivity(fluid, cations[i], "Cl-");
    }
    result[cations.length] = osmoticCoefficient(fluid);
    return result;
  }

  /**
   * Checks the fitted Huron-Vidal parameters of K+, Ca2+ and Mg2+ for the single chlorides and for their mixtures with
   * NaCl, which were part of the fit, against the PHREEQC pitzer.dat catalogue.
   *
   * @throws Exception if a flash fails
   */
  @Test
  void huronVidalFormReproducesOtherChloridesAndTheirMixturesWithSodiumChloride() throws Exception {
    Object[][] cases = {{new String[] {"K+"}, new double[] {1.0}}, {new String[] {"K+"}, new double[] {3.0}},
        {new String[] {"Ca++"}, new double[] {0.5}}, {new String[] {"Ca++"}, new double[] {2.0}},
        {new String[] {"Mg++"}, new double[] {0.5}}, {new String[] {"Mg++"}, new double[] {2.0}},
        {new String[] {"Na+", "K+"}, new double[] {1.5, 1.5}}, {new String[] {"Na+", "K+"}, new double[] {2.4, 0.6}},
        {new String[] {"Na+", "Ca++"}, new double[] {2.0, 0.5}},
        {new String[] {"Na+", "Ca++"}, new double[] {0.5, 1.0}},
        {new String[] {"Na+", "Mg++"}, new double[] {2.0, 0.5}},
        {new String[] {"Na+", "Mg++"}, new double[] {0.5, 1.0}}};
    for (Object[] brine : cases) {
      String[] cations = (String[]) brine[0];
      double[] molalities = (double[]) brine[1];
      double[] reference = pitzerChlorideBrine(cations, molalities);
      double[] model = modelChlorideBrine(cations, molalities);
      String label = java.util.Arrays.toString(cations) + " at " + java.util.Arrays.toString(molalities) + " mol/kg";
      for (int i = 0; i < cations.length; i++) {
        assertEquals(reference[i], model[i], 0.08 * reference[i],
            "Activity coefficient of " + cations[i] + " chloride in " + label);
      }
      assertEquals(reference[cations.length], model[cations.length], 0.06, "Osmotic coefficient of " + label);
    }
  }

  /**
   * Checks brines with three cations, and pairs of the fitted cations without sodium, against the PHREEQC pitzer.dat
   * catalogue. None of these states was used in a fit. The catalogue has no K-Mg mixing parameter, so no state holds
   * both.
   *
   * @throws Exception if a flash fails
   */
  @Test
  void huronVidalFormPredictsMultiCationBrines() throws Exception {
    Object[][] cases = {{new String[] {"Na+", "K+", "Ca++"}, new double[] {1.0, 0.05, 0.2}},
        {new String[] {"Na+", "K+", "Ca++"}, new double[] {2.0, 0.1, 0.4}},
        {new String[] {"Na+", "Ca++", "Mg++"}, new double[] {1.0, 0.2, 0.1}},
        {new String[] {"Na+", "Ca++", "Mg++"}, new double[] {0.48, 0.01, 0.055}},
        {new String[] {"K+", "Ca++"}, new double[] {0.5, 0.5}},
        {new String[] {"Ca++", "Mg++"}, new double[] {0.5, 0.5}}};
    for (Object[] brine : cases) {
      String[] cations = (String[]) brine[0];
      double[] molalities = (double[]) brine[1];
      double[] reference = pitzerChlorideBrine(cations, molalities);
      double[] model = modelChlorideBrine(cations, molalities);
      String label = java.util.Arrays.toString(cations) + " at " + java.util.Arrays.toString(molalities) + " mol/kg";
      for (int i = 0; i < cations.length; i++) {
        assertEquals(reference[i], model[i], 0.10 * reference[i],
            "Activity coefficient of " + cations[i] + " chloride in " + label);
      }
      assertEquals(reference[cations.length], model[cations.length], 0.06, "Osmotic coefficient of " + label);
    }
  }
}

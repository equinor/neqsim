package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.NeqSimTest;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermCPAWaterCaloric;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermSrk;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM.IonSolventModel;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.util.steam.Iapws_if97;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks transfer of the caloric water alpha to the CPA-MM electrolyte model.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ElectrolyteCPAMMCaloricTest extends NeqSimTest {
  private static final double WATER_MOLES = 1.0 / 0.01801528;

  /**
   * Flash one kilogram of solvent with a fully dissociated chloride salt.
   *
   * @param temperature absolute temperature in K
   * @param cation cation name
   * @param molality formula units per kg of water
   * @param caloric whether to select the calibrated water alpha
   * @return equilibrated liquid at one bar
   */
  private static SystemElectrolyteCPAMM brine(double temperature, String cation, double molality, boolean caloric) {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(temperature, 1.0);
    if (caloric) {
      fluid.setUseCaloricWaterAlpha(true);
    }
    fluid.addComponent("water", WATER_MOLES);
    if (molality > 0.0) {
      fluid.addComponent(cation, molality);
      fluid.addComponent("Cl-", molality * fluid.getPhase(0).getComponent(cation).getIonicCharge());
    }
    fluid.setMixingRule(10);
    flash(fluid);
    return fluid;
  }

  /**
   * Recompute the liquid state and its derivatives after a change of model.
   *
   * @param fluid configured system
   */
  private static void flash(SystemElectrolyteCPAMM fluid) {
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    assertEquals(1, fluid.getNumberOfPhases());
  }

  /** Verify the water baseline against IAPWS-IF97 at 0.1 MPa. */
  @Test
  void pureWaterAtOneBar() {
    double expected = 1000.0 * Iapws_if97.cp_pt(0.1, 298.15, true);
    SystemElectrolyteCPAMM fluid = brine(298.15, "Na+", 0.0, true);
    assertEquals(expected, fluid.getPhase(0).getCp("J/kgK"), 2.0);
  }

  /**
   * Toner and Catling (2017), doi:10.1021/acs.jced.6b00812, ThermoML datasets 1 to 3. Use moles of water and
   * undissociated formula units as the reporting basis. Check the enthalpy derivative on the same basis.
   *
   * @param cation cation name
   * @param molality mol salt per kg of water
   * @param temperature temperature in K
   * @param observed experimental heat capacity in J/(mol K)
   */
  @ParameterizedTest
  @CsvSource({"K+,0.53,298.15,73.828933", "Ca++,0.49,278.15,72.679067", "Mg++,0.58,288.15,72.432130"})
  void chlorideHeatCapacity(String cation, double molality, double temperature, double observed) {
    double basis = WATER_MOLES + molality;
    double legacy = brine(temperature, cation, molality, false).getPhase(0).getCp() / basis;
    double calibrated = brine(temperature, cation, molality, true).getPhase(0).getCp() / basis;
    assertEquals(observed, calibrated, 0.03 * observed);
    assertTrue(Math.abs(calibrated - observed) < Math.abs(legacy - observed));
    double step = 0.01;
    double high = brine(temperature + step, cation, molality, true).getPhase(0).getEnthalpy();
    double low = brine(temperature - step, cation, molality, true).getPhase(0).getEnthalpy();
    assertEquals((high - low) / (2.0 * step * basis), calibrated, 1.0e-5);
  }

  /** A solute's infinite-dilution reference must use the same water term as the bulk brine. */
  @Test
  void switchingOnACloneRebuildsReferencesAndPreservesIonParameters() {
    SystemElectrolyteCPAMM original = brine(298.15, "Ca++", 1.0, false);
    original.setIonSolventModel(IonSolventModel.HURON_VIDAL_DENSITY);
    flash(original);
    PhaseInterface initial = original.getPhase("aqueous");
    initial.initRefPhases(false);
    double originalCp = initial.getCp("J/kgK");
    SystemElectrolyteCPAMM copy = original.clone();
    copy.setUseCaloricWaterAlpha(true);
    flash(copy);
    PhaseInterface phase = copy.getPhase("aqueous");
    phase.initRefPhases(false);
    assertTrue(copy.isUsingCaloricWaterAlpha());
    assertFalse(original.isUsingCaloricWaterAlpha());
    assertEquals(IonSolventModel.HURON_VIDAL_DENSITY, copy.getIonSolventModel());
    assertTrue(phase.getCp("J/kgK") > originalCp);
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      assertEquals(AttractiveTermCPAWaterCaloric.class,
          phase.getRefPhase(i).getComponent("water").getAttractiveTerm().getClass());
      assertEquals(AttractiveTermSrk.class,
          initial.getRefPhase(i).getComponent("water").getAttractiveTerm().getClass());
    }
    copy.setUseCaloricWaterAlpha(false);
    flash(copy);
    assertFalse(copy.isUsingCaloricWaterAlpha());
    assertEquals(originalCp, copy.getPhase("aqueous").getCp("J/kgK"), 1.0e-5);
    assertEquals(AttractiveTermSrk.class,
        copy.getPhase("aqueous").getComponent("water").getAttractiveTerm().getClass());
  }

  /** Check non-water terms before and after adding components with the option enabled. */
  @Test
  void selectionDoesNotSwitchOtherSpeciesToStatoilAlpha() {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM();
    fluid.addComponent("TEG", 1.0);
    double tegAttraction = fluid.getPhase(0).getComponent("TEG").getAttractiveTerm().aT(310.0);
    fluid.setUseCaloricWaterAlpha(true);
    fluid.addComponent("water", WATER_MOLES);
    fluid.addComponent("CO2", 0.1);
    fluid.addComponent("Na+", 1.0);
    fluid.addComponent("Cl-", 1.0);
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      PhaseInterface phase = fluid.getPhase(i);
      assertEquals(AttractiveTermCPAWaterCaloric.class, phase.getComponent("water").getAttractiveTerm().getClass());
      assertEquals(tegAttraction, phase.getComponent("TEG").getAttractiveTerm().aT(310.0), 0.0);
      for (String name : new String[] {"TEG", "CO2", "Na+", "Cl-"}) {
        assertEquals(AttractiveTermSrk.class, phase.getComponent(name).getAttractiveTerm().getClass());
      }
    }
  }
}

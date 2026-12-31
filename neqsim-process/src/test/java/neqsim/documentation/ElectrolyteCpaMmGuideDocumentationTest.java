package neqsim.documentation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Runs the examples of {@code docs/thermo/electrolyte_cpa_mm.md} and checks the values the page states.
 */
public class ElectrolyteCpaMmGuideDocumentationTest extends neqsim.NeqSimTest {
  /**
   * The page must still hold the examples this test mirrors.
   *
   * @throws Exception if the page cannot be read
   */
  @Test
  @Tag("documentation")
  void pageHoldsTheTestedExamples() throws Exception {
    String page = new String(Files.readAllBytes(Paths.get("docs", "thermo", "electrolyte_cpa_mm.md")),
        StandardCharsets.UTF_8);
    assertTrue(page.contains("SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(278.15, 100.0);"));
    assertTrue(page.contains("fluid.addComponent(\"MEG\", 6.905);"));
    assertTrue(page.contains("double hydrateTemperature = fluid.getTemperature(\"C\");   // 7.6 °C"));
    assertTrue(page.contains("aqueous.getMolalMeanIonicActivity(cation, anion);   // 0.635"));
    assertTrue(page.contains("aqueous.getOsmoticCoefficientOfWater();               // 0.937"));
    assertTrue(page.contains("fluid.setIonCosolventEnergy(\"Mg++\", \"methanol\", -2979.0, 2668.7, 0.0);"));
    assertTrue(page.contains("double hydrateTemperature = fluid.getTemperature();   // 254.4 K;"));
    assertTrue(page.contains("List<String> missing = fluid.useFittedIonCosolventEnergies();"));
    assertTrue(page.contains("List<String> uncheckedIons = fluid.getUncheckedShortRangeIons();   // [Br-]"));
  }

  /**
   * Gas, oil and MEG brine: three phases, the Huron-Vidal form, and the stated hydrate temperature.
   *
   * @throws Exception if a calculation fails
   */
  @Test
  void gasOilBrineFlashAndHydrateTemperature() throws Exception {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(278.15, 100.0);
    fluid.addComponent("methane", 40.0);
    fluid.addComponent("ethane", 4.0);
    fluid.addComponent("propane", 2.0);
    fluid.addComponent("n-heptane", 4.0);
    fluid.addComponent("nC10", 4.0);
    fluid.addComponent("water", 55.508);
    fluid.addComponent("MEG", 6.905);
    fluid.addComponent("Na+", 0.5292);
    fluid.addComponent("Cl-", 0.5292);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);

    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.TPflash();
    assertEquals(3, fluid.getNumberOfPhases());
    assertEquals(PhaseElectrolyteCPAMM.IonSolventModel.HURON_VIDAL, fluid.getIonSolventModel());

    fluid.setHydrateCheck(true);
    operations.hydrateFormationTemperature();
    double hydrateTemperature = fluid.getTemperature("C");
    assertEquals(7.6, hydrateTemperature, 0.3);
  }

  /**
   * Methane hydrate with methanol and MgCl2, with the ion-methanol energies of the page.
   *
   * @throws Exception if the calculation fails
   */
  @Test
  void hydrateTemperatureWithIonMethanolEnergies() throws Exception {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(280.0, 73.5);
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("water", 33.52);
    fluid.addComponent("methanol", 9.363);
    fluid.addComponent("Mg++", 1.0093);
    fluid.addComponent("Cl-", 2.0187);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    SystemElectrolyteCPAMM unset = fluid.clone();
    fluid.setIonCosolventEnergy("Mg++", "methanol", -2979.0, 2668.7, 0.0);
    fluid.setIonCosolventEnergy("Cl-", "methanol", -730.0, 2668.7, 0.0);

    fluid.setHydrateCheck(true);
    new ThermodynamicOperations(fluid).hydrateFormationTemperature();
    double hydrateTemperature = fluid.getTemperature();
    assertEquals(254.4, hydrateTemperature, 0.1);

    unset.setHydrateCheck(true);
    new ThermodynamicOperations(unset).hydrateFormationTemperature();
    assertEquals(244.4, unset.getTemperature(), 0.1);
  }

  /** Lists the ions without checked short-range parameters, as in the example of the page. */
  @Test
  void uncheckedIonsOfTheBromideExample() {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(298.15, 1.01325);
    fluid.addComponent("water", 55.508);
    fluid.addComponent("Na+", 1.0);
    fluid.addComponent("Br-", 1.0);
    List<String> uncheckedIons = fluid.getUncheckedShortRangeIons();
    assertEquals(Collections.singletonList("Br-"), uncheckedIons);
  }

  /**
   * Activity and osmotic coefficient of 1 mol/kg NaCl at 298.15 K.
   */
  @Test
  void activityAndOsmoticCoefficient() {
    SystemElectrolyteCPAMM brine = new SystemElectrolyteCPAMM(298.15, 1.01325);
    brine.addComponent("water", 55.508);
    brine.addComponent("Na+", 1.0);
    brine.addComponent("Cl-", 1.0);
    brine.setMixingRule(10);
    new ThermodynamicOperations(brine).TPflash();
    brine.init(1);
    PhaseInterface aqueous = brine.getPhase(0);
    int cation = aqueous.getComponent("Na+").getComponentNumber();
    int anion = aqueous.getComponent("Cl-").getComponentNumber();
    double gamma = aqueous.getMolalMeanIonicActivity(cation, anion);
    brine.init(1);
    double phi = aqueous.getOsmoticCoefficientOfWater();
    assertEquals(0.635, gamma, 0.005);
    assertEquals(0.937, phi, 0.005);
    assertEquals(0.657, gamma, 0.03, "Pitzer reference");
    assertEquals(0.936, phi, 0.02, "Pitzer reference");
  }
}

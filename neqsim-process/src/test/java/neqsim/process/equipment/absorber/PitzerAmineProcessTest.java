package neqsim.process.equipment.absorber;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.SimulationResult;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.util.amines.AmineSystem.AmineType;
import neqsim.thermo.util.amines.PitzerAmineEquilibrium;

/**
 * Synthetic dry natural gas contacts with an aqueous solvent and a hot stripper. These tests check the process balances
 * and the coupling between the gas EOS and the liquid activity model.
 *
 * @author NeqSim
 * @version 1.0
 */
class PitzerAmineProcessTest {
  /**
   * Makes a dry gas at 60 bara with 94 mol/s carrier gas.
   *
   * @param carbon CO2 flow in mol/s
   * @param sulfide H2S flow in mol/s
   * @return flashed gas
   */
  private static Stream gas(double carbon, double sulfide) {
    SystemInterface gas = new SystemSrkEos(308.15, 60.0);
    gas.addComponent("methane", 88.0);
    gas.addComponent("ethane", 5.0);
    gas.addComponent("nitrogen", 1.0);
    gas.addComponent("CO2", carbon);
    if (sulfide > 0.0) {
      gas.addComponent("H2S", sulfide);
    }
    gas.setMixingRule("classic");
    Stream stream = new Stream("Dry gas", gas);
    stream.run();
    return stream;
  }

  /**
   * Makes an apparent solvent stream at 313.15 K with 12 mol/s amine. The inventory is held liquid so a cubic EOS
   * cannot degas the chemically bound CO2 before the equilibrium calculation.
   *
   * @param type MEA or MDEA
   * @param fraction unloaded amine mass fraction
   * @param loading mol CO2 per mol amine
   * @return solvent feed
   */
  private static Stream solvent(AmineType type, double fraction, double loading) {
    SystemInterface liquid = new SystemSrkEos(313.15, 60.0);
    liquid.addComponent(type.name(), 12.0);
    double waterKg = 12.0 * liquid.getComponent(type.name()).getMolarMass() * (1.0 - fraction) / fraction;
    liquid.addComponent("water", waterKg, "kg/sec");
    if (loading > 0.0) {
      liquid.addComponent("CO2", 12.0 * loading);
    }
    liquid.setMixingRule("classic");
    liquid.setForceSinglePhase(PhaseType.AQUEOUS);
    Stream stream = new Stream("Lean solvent", liquid);
    stream.run();
    return stream;
  }

  /**
   * Reads the apparent flow of a component across all phases.
   *
   * @param stream material stream
   * @param name apparent component
   * @return mol/s
   */
  private static double moles(StreamInterface stream, String name) {
    return AmineSolvent.componentMoles(stream.getThermoSystem(), name);
  }

  /**
   * Seeding with the regenerated loading closes the solvent inventory in one pass. Compare with the fugacity of the
   * actual outlet gas, including its new total flow, CO2 fraction and EOS fugacity coefficient.
   *
   * @param type amine identity
   * @param fraction unloaded amine mass fraction
   */
  @ParameterizedTest
  @CsvSource({"MEA, 0.30", "MDEA, 0.40"})
  void naturalGasAndRegenerationBalance(AmineType type, double fraction) {
    double leanLoading = PitzerAmineEquilibrium.loadingAtFugacity(type, 393.15, 2.0, fraction, 0.2);
    Stream lean = solvent(type, fraction, leanLoading);
    Stream sour = gas(6.0, 0.0);
    SimpleAmineAbsorber absorber = new SimpleAmineAbsorber("Contact", sour);
    absorber.setLeanAmineInStream(lean);
    absorber.setAmineType(type.name());
    absorber.setCO2RemovalEfficiency(0.0);
    absorber.setUsePitzerEquilibrium(true);
    SimpleAmineRegenerator stripper = new SimpleAmineRegenerator("Regeneration", absorber.getRichAmineOutStream());
    stripper.setAmineType(type.name());
    stripper.setReboilerTemperatureC(120.0);
    stripper.setOverheadWaterMolRatio(0.0);
    stripper.setRegenerationEfficiency(0.0);
    stripper.setPitzerEquilibrium(2.0, 0.2);
    ProcessSystem process = new ProcessSystem();
    process.add(sour);
    process.add(lean);
    process.add(absorber);
    process.add(stripper);
    process.run();

    StreamInterface sweet = absorber.getSweetGasOutStream();
    StreamInterface rich = absorber.getRichAmineOutStream();
    StreamInterface regenerated = stripper.getLeanAmineOutStream();
    StreamInterface product = stripper.getAcidGasOutStream();
    double pickup = 6.0 - moles(sweet, "CO2");
    assertTrue(pickup > 0.0 && pickup < 6.0);
    assertEquals(pickup / 6.0, absorber.getCO2RemovalEfficiency(), 1.0e-10);
    assertEquals(leanLoading, absorber.getLeanAmineLoading(), 1.0e-10);
    assertEquals(fraction * 100.0, absorber.getAmineConcentrationWtPct(), 1.0e-8);
    assertEquals(fraction * 100.0, stripper.getAmineConcentrationWtPct(), 1.0e-8);
    assertEquals(leanLoading + pickup / 12.0, absorber.getRichAmineLoading(), 1.0e-10);
    assertEquals(absorber.getRichAmineLoading(), stripper.getRichLoading(), 1.0e-10);
    assertEquals(leanLoading, stripper.getLeanLoading(), 1.0e-8);
    double liquidFugacity = PitzerAmineEquilibrium
        .calculate(type, 313.15, 60.0, fraction, absorber.getRichAmineLoading()).co2FugacityBar();
    assertEquals(liquidFugacity, sweet.getThermoSystem().getPhase(0).getFugacity("CO2"), 1.0e-7);
    assertEquals(313.15, sweet.getTemperature(), 1.0e-9);
    assertEquals(313.15, rich.getTemperature(), 1.0e-9);
    assertEquals(393.15, regenerated.getTemperature(), 1.0e-9);
    assertEquals(2.0, regenerated.getPressure(), 1.0e-9);
    assertEquals(2.0, product.getPressure(), 1.0e-9);
    assertTrue(absorber.getHeatOfAbsorptionKW() > 0.0);
    assertTrue(stripper.getReboilerDutyKW() > 0.0);
    assertEquals(pickup, moles(product, "CO2"), 1.0e-7);
    for (String component : new String[] {"methane", "ethane", "nitrogen", "CO2", type.name(), "water"}) {
      assertEquals(moles(sour, component) + moles(lean, component), moles(sweet, component) + moles(rich, component),
          1.0e-9, component);
      assertEquals(moles(rich, component), moles(product, component) + moles(regenerated, component), 1.0e-9,
          component);
    }
    assertEquals(6.0, moles(sour, "CO2"), 1.0e-10);
    assertRoundTrip(process, pickup, leanLoading);
    absorber.run();
    assertEquals(pickup, 6.0 - moles(sweet, "CO2"), 1.0e-9);
    absorber.setUsePitzerEquilibrium(false);
    assertEquals(0.0, absorber.getCO2RemovalEfficiency());
  }

  /**
   * Replays the complete contact and hot regeneration in JSON. A fixed removal fraction cannot replace either
   * equilibrium boundary, even if its value happens to reproduce the first gas flow.
   *
   * @param process connected amine units and feeds
   * @param pickup transferred CO2 flow in mol/s
   * @param loading regenerated solvent loading in mol/mol
   */
  private static void assertRoundTrip(ProcessSystem process, double pickup, double loading) {
    String json = process.toJson();
    SimulationResult result = ProcessSystem.fromJsonAndRun(json);
    assertTrue(result.isSuccess(), String.valueOf(result.getErrors()));
    SimpleAmineAbsorber contact = (SimpleAmineAbsorber) result.getProcessSystem().getUnit("Contact");
    SimpleAmineRegenerator stripper = (SimpleAmineRegenerator) result.getProcessSystem().getUnit("Regeneration");
    assertTrue(contact.isUsePitzerEquilibrium());
    assertEquals(2.0, stripper.getPitzerPressureBar());
    assertEquals(0.2, stripper.getPitzerFugacityBar());
    assertEquals(0.0, stripper.getOverheadWaterMolRatio());
    assertEquals(loading, stripper.getLeanLoading(), 1.0e-7);
    assertEquals(pickup, moles(stripper.getAcidGasOutStream(), "CO2"), 1.0e-6);
  }

  /** Fresh amine without a CO2 slot must receive all carbon removed from the gas. */
  @Test
  void freshSolventCarriesAbsorbedCarbon() {
    Stream fresh = solvent(AmineType.MDEA, 0.4, 0.0);
    SimpleAmineAbsorber contact = new SimpleAmineAbsorber("Contact", gas(6.0, 0.0));
    contact.setLeanAmineInStream(fresh);
    contact.setUsePitzerEquilibrium(true);
    contact.run();
    assertEquals(6.0, moles(contact.getRichAmineOutStream(), "CO2") + moles(contact.getSweetGasOutStream(), "CO2"),
        1.0e-9);
    assertTrue(contact.getRichAmineLoading() > 0.0);
    assertEquals(0.0, moles(fresh, "CO2"));
  }

  /** A loaded solvent can release carbon into a much cleaner gas. */
  @Test
  void reverseTransferIsConservative() {
    SimpleAmineAbsorber contact = new SimpleAmineAbsorber("Contact", gas(0.001, 0.0));
    contact.setLeanAmineInStream(solvent(AmineType.MDEA, 0.4, 0.4));
    contact.setUsePitzerEquilibrium(true);
    contact.run();
    assertTrue(contact.getRichAmineLoading() < 0.4);
    assertEquals(4.801, moles(contact.getRichAmineOutStream(), "CO2") + moles(contact.getSweetGasOutStream(), "CO2"),
        1.0e-9);
  }

  /** Unsupported co-absorption, a missing feed, and a mismatched solvent must not fall back to fixed removal. */
  @Test
  void rejectsUnsupportedFeeds() {
    SimpleAmineAbsorber contact = new SimpleAmineAbsorber("Contact", gas(6.0, 0.01));
    contact.setUsePitzerEquilibrium(true);
    assertThrows(IllegalStateException.class, () -> contact.run());
    contact.setLeanAmineInStream(solvent(AmineType.MDEA, 0.4, 0.0));
    assertThrows(IllegalArgumentException.class, () -> contact.run());
    contact.setSourGasInStream(gas(6.0, 0.0));
    contact.setAmineType("MEA");
    assertThrows(IllegalArgumentException.class, () -> contact.run());
    contact.setAmineType("AMDEA");
    assertThrows(IllegalArgumentException.class, () -> contact.run());
  }

  /** Without a driving force only the sensible duty remains and there is no negative stripping flow. */
  @Test
  void stripperNeedsWaterRefluxAndCannotAbsorb() {
    SimpleAmineRegenerator stripper = new SimpleAmineRegenerator("Stripper", solvent(AmineType.MEA, 0.3, 0.01));
    stripper.setAmineType("MEA");
    assertThrows(IllegalArgumentException.class, () -> stripper.setPitzerEquilibrium(2.0, 3.0));
    stripper.setPitzerEquilibrium(2.0, 0.2);
    assertThrows(IllegalStateException.class, () -> stripper.run());
    stripper.setOverheadWaterMolRatio(0.0);
    stripper.run();
    assertEquals(0.01, stripper.getLeanLoading(), 1.0e-9);
    assertEquals(0.0, stripper.getAcidGasOutStream().getFlowRate("kg/sec"), 1.0e-12);
    assertEquals(stripper.getSensibleDutyKW(), stripper.getReboilerDutyKW(), 1.0e-9);
    stripper.clearPitzerEquilibrium();
    stripper.setLeanLoadingTarget(0.0);
    stripper.run();
    assertTrue(stripper.getLeanLoading() < 0.01);
  }

  /**
   * Checks countercurrent enrichment and repeatability with the same feeds as a single contact.
   *
   * @param type amine identity
   * @param fraction CO2-free mass fraction
   */
  @ParameterizedTest
  @CsvSource({"MEA, 0.30", "MDEA, 0.40"})
  void countercurrentContact(AmineType type, double fraction) {
    Stream sour = gas(6.0, 0.0);
    Stream lean = solvent(type, fraction, 0.15);
    SimpleAmineAbsorber absorber = new SimpleAmineAbsorber("Column", sour);
    absorber.setLeanAmineInStream(lean);
    absorber.setAmineType(type.name());
    absorber.setUsePitzerEquilibrium(true);
    absorber.run();
    double single = absorber.getCO2RemovalEfficiency();
    double previous = single;
    assertThrows(IllegalArgumentException.class, () -> absorber.setPitzerEquilibriumStages(0));
    for (int stages : new int[] {1, 2, 4}) {
      absorber.setPitzerEquilibriumStages(stages);
      absorber.run();
      double removal = absorber.getCO2RemovalEfficiency();
      if (stages == 1) {
        assertEquals(single, removal, 1.0e-10);
      } else {
        assertTrue(removal > single);
        assertTrue(removal >= previous - 1.0e-10);
      }
      absorber.run();
      assertEquals(removal, absorber.getCO2RemovalEfficiency(), 1.0e-10);
      previous = removal;
      assertEquals(7.8, moles(absorber.getSweetGasOutStream(), "CO2") + moles(absorber.getRichAmineOutStream(), "CO2"),
          1.0e-9);
      assertEquals(0.15 + removal * 0.5, absorber.getRichAmineLoading(), 1.0e-9);
    }
  }

  /** Equal outgoing inventories give an exact linear profile for absorption and stripping. */
  @Test
  void independentStageBalances() {
    ReactiveAmineContact equalSplit = (gas, liquid) -> 0.5 * (gas - liquid);
    assertEquals(4.0, equalSplit.countercurrent(4, 6.0, 1.0), 1.0e-9);
    assertEquals(-4.0, equalSplit.countercurrent(4, 1.0, 6.0), 1.0e-9);
    ReactiveAmineContact invalid = (gas, liquid) -> Double.NaN;
    assertThrows(IllegalStateException.class, () -> invalid.countercurrent(2, 1.0, 0.0));
    assertThrows(IllegalStateException.class, () -> equalSplit.countercurrent(100, 1.0, 0.0));
  }
}

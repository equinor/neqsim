package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.absorber.SimpleAmineAbsorber;
import neqsim.process.equipment.absorber.SimpleAmineRegenerator;
import neqsim.process.equipment.distillation.SimpleTray;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/**
 * Tests a solvent that is held as one liquid phase through an amine loop.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class JsonForcedSinglePhaseTest extends neqsim.NeqSimTest {
  /**
   * Build and run a lean amine pump, cooler, absorber, let-down valve and regenerator.
   *
   * @param option extra field of the solvent fluid as JSON with single quotes, or an empty text
   * @return result of the run
   */
  private static SimulationResult run(String option) {
    String json = "{'fluids':{'gas':{'model':'CPA','temperature':303.15,'pressure':70.0,'mixingRule':'10',"
        + "'components':{'CO2':0.1,'methane':0.9}},"
        + "'solvent':{'model':'CPA','temperature':393.15,'pressure':1.8,'mixingRule':'10'" + option
        + ",'components':{'CO2':0.0039,'water':0.8653,'MDEA':0.1307}}},'process':["
        + "{'type':'Stream','name':'sour','fluidRef':'gas','properties':{'flowRate':[50000.0,'kg/hr']}},"
        + "{'type':'Stream','name':'lean','fluidRef':'solvent','properties':{'flowRate':[314000.0,'kg/hr']}},"
        + "{'type':'Pump','name':'pump','inlet':'lean','properties':{'outletPressure':[70.0,'bara'],"
        + "'isentropicEfficiency':0.75}},"
        + "{'type':'Cooler','name':'cooler','inlet':'pump','properties':{'outTemperature':[40.0,'C']}},"
        + "{'type':'SimpleAmineAbsorber','name':'absorber','inlets':['sour','cooler'],"
        + "'properties':{'CO2RemovalEfficiency':0.9}},"
        + "{'type':'ThrottlingValve','name':'valve','inlet':'absorber.richAmine',"
        + "'properties':{'outletPressure':[2.0,'bara']}},"
        + "{'type':'SimpleAmineRegenerator','name':'regenerator','inlet':'valve'}]}";
    return ProcessSystem.fromJsonAndRun(json.replace('\'', '"'));
  }

  /** The held solvent stays liquid through all units, and only the stripped acid gas is vapour. */
  @Test
  void solventStaysLiquidThroughAnAmineLoop() {
    SimulationResult result = run(",'forceSinglePhase':'aqueous'");
    assertTrue(result.isSuccess(), String.valueOf(result.getErrors()));
    ProcessSystem process = result.getProcessSystem();
    // Hand calculation: volume flow times pressure rise over efficiency, for a liquid of about 940 kg/m3.
    double handCalculated = 314000.0 / 3600.0 / 940.0 * 68.2e5 / 0.75 / 1e6;
    assertEquals(handCalculated, ((Pump) process.getUnit("pump")).getPower("MW"), 0.03 * handCalculated);

    SimpleAmineAbsorber absorber = (SimpleAmineAbsorber) process.getUnit("absorber");
    SimpleAmineRegenerator regenerator = (SimpleAmineRegenerator) process.getUnit("regenerator");
    for (SystemInterface solvent : new SystemInterface[] {absorber.getRichAmineOutStream().getFluid(),
        regenerator.getLeanAmineOutStream().getFluid()}) {
      assertEquals(1, solvent.getNumberOfPhases());
      assertEquals(PhaseType.AQUEOUS, solvent.getPhase(0).getType());
    }
    SystemInterface acidGas = regenerator.getAcidGasOutStream().getFluid();
    assertNull(acidGas.getForcedSinglePhaseType());
    assertTrue(acidGas.hasPhaseType(PhaseType.GAS));
    assertTrue(absorber.getSweetGasOutStream().getFluid().hasPhaseType(PhaseType.GAS));
    double massIn = absorber.getRichAmineOutStream().getFlowRate("kg/hr");
    double massOut = regenerator.getLeanAmineOutStream().getFlowRate("kg/hr")
        + regenerator.getAcidGasOutStream().getFlowRate("kg/hr");
    assertEquals(massIn, massOut, massIn * 1e-8);

    String exported = process.toJson();
    assertTrue(exported.replace(" ", "").contains("\"forceSinglePhase\":\"aqueous\""), exported);
  }

  /**
   * Without the option the hot solvent splits, as before.
   *
   * @param option absent or switched off
   */
  @ParameterizedTest
  @ValueSource(strings = {"", ",'forceSinglePhase':false", ",'forceSinglePhase':null"})
  void solventSplitsWithoutTheOption(String option) {
    SimulationResult result = run(option);
    assertTrue(result.isSuccess(), String.valueOf(result.getErrors()));
    assertEquals(2, ((Stream) result.getProcessSystem().getUnit("lean")).getFluid().getNumberOfPhases());
  }

  /**
   * A value that is not a fluid phase, or a solid check beside it, is refused.
   *
   * @param option wrong option
   */
  @ParameterizedTest
  @ValueSource(strings = {",'forceSinglePhase':'solid'", ",'forceSinglePhase':'water'", ",'forceSinglePhase':true",
      ",'forceSinglePhase':['gas']", ",'forceSinglePhase':'aqueous','solidPhaseCheck':'water'"})
  void wrongOptionIsRefused(String option) {
    SimulationResult result = run(option);
    assertFalse(result.isSuccess());
    assertTrue(result.getErrors().get(0).getMessage().contains("forceSinglePhase"),
        result.getErrors().get(0).getMessage());
  }

  /**
   * Make a stream with 10 t/h.
   *
   * @param name stream name
   * @param forced phase that the fluid is held in, or null
   * @param co2 CO2 in mol per mol of water
   * @return solved stream
   */
  private static Stream stream(String name, PhaseType forced, double co2) {
    SystemInterface fluid = new SystemSrkCPAstatoil(323.15, 2.0);
    fluid.addComponent("CO2", co2);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule(10);
    if (forced != null) {
      fluid.setForceSinglePhase(forced);
    }
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(10000.0, "kg/hr");
    stream.run();
    return stream;
  }

  /** Two held liquids give a held mixture. */
  @Test
  void mixerKeepsAPhaseThatAllInletsShare() {
    Mixer mixer = new Mixer("mixer");
    mixer.addStream(stream("first", PhaseType.AQUEOUS, 0.01));
    mixer.addStream(stream("second", PhaseType.AQUEOUS, 0.03));
    mixer.run();
    assertEquals(PhaseType.AQUEOUS, mixer.getOutletStream().getFluid().getForcedSinglePhaseType());
    assertEquals(1, mixer.getOutletStream().getFluid().getNumberOfPhases());
  }

  /** A held liquid does not turn gas from another inlet into liquid, in either order of the inlets. */
  @Test
  void mixerFlashesFreelyWhenAnInletIsNotHeld() {
    Mixer reference = new Mixer("reference");
    reference.addStream(stream("liquid", null, 0.0005));
    reference.addStream(stream("gas", null, 50.0));
    reference.run();
    for (boolean heldFirst : new boolean[] {true, false}) {
      Stream held = stream("liquid", PhaseType.AQUEOUS, 0.0005);
      Stream gas = stream("gas", null, 50.0);
      Mixer mixer = new Mixer("mixer");
      mixer.addStream(heldFirst ? held : gas);
      mixer.addStream(heldFirst ? gas : held);
      mixer.run();
      SystemInterface mixture = mixer.getOutletStream().getFluid();
      assertNull(mixture.getForcedSinglePhaseType());
      assertEquals(2, mixture.getNumberOfPhases());
      assertEquals(reference.getOutletStream().getFluid().getBeta(0), mixture.getBeta(0), 1e-4);
      assertEquals(PhaseType.AQUEOUS, held.getFluid().getForcedSinglePhaseType());
    }
  }

  /** A change of the held phase of an inlet makes the mixer calculate again. */
  @Test
  void mixerSeesAReleasedInlet() {
    Stream first = stream("first", PhaseType.AQUEOUS, 0.01);
    Mixer mixer = new Mixer("mixer");
    mixer.addStream(first);
    mixer.addStream(stream("second", PhaseType.AQUEOUS, 0.01));
    mixer.run();
    first.getFluid().setForcePhaseTypes(false);
    first.run();
    assertTrue(mixer.needRecalculation());
  }

  /** A column tray lets a held feed split into vapour and liquid. */
  @Test
  void trayFlashesAHeldFeed() {
    SimpleTray tray = new SimpleTray("tray");
    tray.addStream(stream("feed", PhaseType.AQUEOUS, 0.05));
    tray.setOutTemperature(323.15);
    tray.run();
    assertNull(tray.getFluid().getForcedSinglePhaseType());
    assertEquals(2, tray.getFluid().getNumberOfPhases());
  }
}

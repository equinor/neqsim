package neqsim.process.safety.release;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.dynamics.DynamicActivationResolver;
import neqsim.process.dynamics.DynamicActivationStatus;
import neqsim.process.dynamics.DynamicCapability;
import neqsim.process.dynamics.DynamicCapabilityReport;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Conservation, convergence, lifecycle and executable integration examples for trapped inventory releases. */
class ReleaseInventoryTest extends neqsim.NeqSimTest {
  private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-09-21T00:00:00Z"), ZoneOffset.UTC);

  private static SystemInterface gas(double pressureBar) {
    SystemInterface fluid = new SystemSrkEos(300.0, pressureBar);
    fluid.addComponent("nitrogen", 1.0);
    fluid.setMixingRule("classic");
    return fluid;
  }

  private static ReleaseInventory inventory(double pressureBar, double step) {
    return new ReleaseInventory("inventory", gas(pressureBar), 1.0, 0.01, 0.7, 10000.0, new IdealGasReleaseModel(),
        step);
  }

  private static ReleaseFlowModel stablePhaseReleaseModel(final double massFlowRateKgS) {
    return new ReleaseFlowModel() {
      private static final long serialVersionUID = 1L;

      @Override
      public String getModelId() {
        return "test-stable-phase-release";
      }

      @Override
      public ReleaseFlowResult calculate(ReleaseFlowRequest request) {
        SystemInterface fluid = request.getFluid();
        fluid.init(3);
        ReleaseState state = ReleaseState.fromFluid(fluid, 0.0);
        Map<ReleaseFlowResult.Station, ReleaseState> stations = new EnumMap<ReleaseFlowResult.Station, ReleaseState>(
            ReleaseFlowResult.Station.class);
        stations.put(ReleaseFlowResult.Station.UPSTREAM_STAGNATION, state);
        stations.put(ReleaseFlowResult.Station.THROAT_CRITICAL, state);
        stations.put(ReleaseFlowResult.Station.ORIFICE_EXIT, state);
        stations.put(ReleaseFlowResult.Station.AMBIENT_EXPANDED, state);
        return ReleaseFlowResult.success(this, massFlowRateKgS, false, stations,
            Collections.singletonList(new ReleaseFlowResult.Diagnostic("CONTROLLED_TEST_MODEL",
                "Fixed flow isolates phase-plan and inventory conservation behavior")),
            null, false);
      }
    };
  }

  private static SystemInterface twoPhaseHydrocarbon() {
    SystemInterface fluid = new SystemSrkEos(250.0, 10.0);
    fluid.addComponent("methane", 0.5);
    fluid.addComponent("n-butane", 0.5);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    assertTrue(fluid.hasPhaseType(PhaseType.OIL) || fluid.hasPhaseType(PhaseType.LIQUID));
    return fluid;
  }

  private static SystemInterface nearGasExhaustionHydrocarbon() {
    SystemInterface fluid = new SystemSrkEos(250.0, 5.0);
    fluid.addComponent("methane", 0.1);
    fluid.addComponent("n-butane", 0.9);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    assertTrue(fluid.hasPhaseType(PhaseType.OIL) || fluid.hasPhaseType(PhaseType.LIQUID));
    return fluid;
  }

  private static void balanced(ReleaseInventory inventory) {
    ReleaseInventory.Balance b = inventory.getBalance();
    double released = 0.0;
    for (String name : b.getInitialComponentMassKg().keySet()) {
      double initial = b.getInitialComponentMassKg().get(name);
      assertEquals(initial, b.getRemainingComponentMassKg().get(name) + b.getReleasedComponentMassKg().get(name),
          initial * 1e-10);
      released += b.getReleasedComponentMassKg().get(name);
    }
    assertEquals(released, b.getReleasedMassKg(), 1e-12);
    assertEquals(b.getInitialEnergyJ(), b.getInternalEnergyJ() + b.getReleasedEnergyJ() - b.getHeatTransferEnergyJ(),
        Math.max(1.0, Math.abs(b.getInitialEnergyJ())) * 1e-7);
    assertEquals(b.getVolumeM3(), inventory.getFluid().getVolume("m3"), b.getVolumeM3() * 1e-7);
  }

  @Test
  void constantHeatBoundaryAdvancesIsolatedInventoryAndClosesSignedEnergy() {
    ReleaseInventoryHeatTransfer heat = ReleaseInventoryHeatTransfer.constantPower(250.0, "fire-study-imposed-duty:v1");
    ReleaseInventory vessel = new ReleaseInventory("heated", gas(2.0), 1.0, 0.01, 0.7, 10000.0,
        new IdealGasReleaseModel(), 0.25, heat);
    vessel.setReleaseEnabled(false);
    double initialTemperature = vessel.getFluid().getTemperature();

    vessel.runTransient(4.0, UUID.randomUUID());

    ReleaseInventory.Balance balance = vessel.getBalance();
    assertEquals(1000.0, balance.getHeatTransferEnergyJ(), 1e-9);
    assertEquals(balance.getInitialEnergyJ(),
        balance.getInternalEnergyJ() + balance.getReleasedEnergyJ() - balance.getHeatTransferEnergyJ(),
        Math.max(1.0, Math.abs(balance.getInitialEnergyJ())) * 1e-7);
    assertEquals(0.0, balance.getReleasedMassKg(), 0.0);
    assertTrue(vessel.getFluid().getTemperature() > initialTemperature);
    assertEquals("CONSTANT_POWER", vessel.getReleaseProvenance().get("inventoryHeatTransferType"));
    assertEquals("fire-study-imposed-duty:v1", vessel.getReleaseProvenance().get("inventoryHeatTransferProvenance"));
    assertEquals("COUPLED_RIGID_HEATED_GAS_INVENTORY", vessel.getReleaseBasis());
    balanced(vessel);
  }

  @Test
  void releaseAndHeatBoundaryCloseComponentsMassAndEnergyTogether() {
    ReleaseInventory vessel = new ReleaseInventory("heated-release", gas(3.0), 1.0, 0.008, 0.7, 10000.0,
        new IdealGasReleaseModel(), 0.02,
        ReleaseInventoryHeatTransfer.constantPower(125.0, "coupled-release-energy-test:v1"));

    vessel.runTransient(0.5, UUID.randomUUID());

    assertTrue(vessel.getBalance().getReleasedMassKg() > 0.0);
    assertEquals(62.5, vessel.getBalance().getHeatTransferEnergyJ(), 1e-9);
    balanced(vessel);
  }

  @Test
  void linearHeatBoundaryRefinesAndWritesExecutableBenchmark() throws Exception {
    List<String> rows = new ArrayList<String>();
    rows.add("max_substep_s,temperature_k,heat_transfer_j,energy_residual_j");
    double[] steps = {1.0, 0.5, 0.25, 0.125};
    double previousTemperature = Double.NaN;
    double previousDifference = Double.POSITIVE_INFINITY;
    for (double step : steps) {
      ReleaseInventory vessel = new ReleaseInventory("conductance-" + step, gas(2.0), 1.0, 0.01, 0.7, 10000.0,
          new IdealGasReleaseModel(), step,
          ReleaseInventoryHeatTransfer.linearConductance(20.0, 350.0, "lumped-ua-screen:v1"));
      vessel.setReleaseEnabled(false);
      vessel.runTransient(5.0, UUID.randomUUID());
      ReleaseInventory.Balance balance = vessel.getBalance();
      double temperature = vessel.getFluid().getTemperature();
      double residual = balance.getInternalEnergyJ() + balance.getReleasedEnergyJ() - balance.getHeatTransferEnergyJ()
          - balance.getInitialEnergyJ();
      rows.add(step + "," + temperature + "," + balance.getHeatTransferEnergyJ() + "," + residual);
      assertTrue(temperature > 300.0 && temperature < 350.0);
      assertEquals(0.0, residual, Math.max(1.0, Math.abs(balance.getInitialEnergyJ())) * 1e-7);
      if (Double.isFinite(previousTemperature)) {
        double difference = Math.abs(temperature - previousTemperature);
        assertTrue(difference < previousDifference);
        previousDifference = difference;
      }
      previousTemperature = temperature;
    }
    Path directory = Paths.get("target", "source-term-benchmarks");
    Files.createDirectories(directory);
    Files.write(directory.resolve("release-inventory-heat-boundary.csv"), rows, StandardCharsets.UTF_8);
    assertTrue(previousDifference < 0.01);
  }

  @Test
  void heatBoundaryValidatesInputsAndIsImmutable() {
    assertSame(ReleaseInventoryHeatTransfer.adiabatic(), ReleaseInventoryHeatTransfer.adiabatic());
    assertFalse(ReleaseInventoryHeatTransfer.adiabatic().isActive());
    assertThrows(IllegalArgumentException.class,
        () -> ReleaseInventoryHeatTransfer.constantPower(Double.NaN, "source"));
    assertThrows(IllegalArgumentException.class, () -> ReleaseInventoryHeatTransfer.constantPower(1.0, " "));
    assertThrows(IllegalArgumentException.class,
        () -> ReleaseInventoryHeatTransfer.linearConductance(0.0, 300.0, "source"));
    assertThrows(IllegalArgumentException.class,
        () -> ReleaseInventoryHeatTransfer.linearConductance(1.0, 0.0, "source"));
  }

  @Test
  void lumpedCapabilityDescribesStateOwnershipWithoutQualifyingRuntime() {
    ReleaseInventory vessel = inventory(2.0, 0.1);
    ProcessSystem process = new ProcessSystem();
    process.add(vessel);
    ProcessModel model = new ProcessModel();
    model.add("gas-area", process);

    for (boolean enabled : new boolean[] {true, false}) {
      vessel.setReleaseEnabled(enabled);
      assertEquals(DynamicCapability.DYNAMIC_LUMPED, vessel.getDynamicCapability());
      assertEquals(DynamicActivationStatus.UNVERIFIED, DynamicActivationResolver.resolve(vessel));
      for (DynamicCapabilityReport report : new DynamicCapabilityReport[] {DynamicCapabilityReport.from(process),
          DynamicCapabilityReport.from(model)}) {
        assertTrue(report.isFullyAudited());
        assertEquals(1, report.getCapabilityCounts().get(DynamicCapability.DYNAMIC_LUMPED).intValue());
        assertEquals(1, report.getUnverifiedActivationElements().size());
      }
    }
    vessel.setCalculateSteadyState(true);
    assertEquals(DynamicCapability.DYNAMIC_LUMPED, vessel.getDynamicCapability());
    assertEquals(DynamicActivationStatus.UNVERIFIED, DynamicActivationResolver.resolve(vessel));
  }

  @Test
  void withdrawsMixtureComponentsAndEnthalpyWithoutMutatingCaller() {
    SystemInterface initial = gas(5.0);
    initial.addComponent("methane", 0.2);
    initial.setMixingRule("classic");
    double originalMoles = initial.getTotalNumberOfMoles();
    ReleaseInventory vessel = new ReleaseInventory("inventory", initial, 0.5, 0.008, 0.62, 101325.0,
        new HomogeneousEquilibriumReleaseModel(), 0.1);
    ReleaseInventory.Balance frozen = vessel.getBalance();
    double initialTemperature = vessel.getFluid().getTemperature();
    double initialRate = vessel.getReleaseModel().calculate(vessel.getReleaseRequest()).getMassFlowRateKgS();
    vessel.runTransient(0.5, UUID.randomUUID());
    assertTrue(vessel.getBalance().getReleasedMassKg() > 0.0);
    assertTrue(vessel.getFluid().getTemperature() < initialTemperature);
    assertTrue(vessel.getFluid().getPressure() < 5.0);
    assertTrue(vessel.getReleaseModel().calculate(vessel.getReleaseRequest()).getMassFlowRateKgS() < initialRate);
    assertEquals(originalMoles, initial.getTotalNumberOfMoles(), 0.0);
    assertEquals(5.0, initial.getPressure(), 0.0);
    assertEquals(300.0, initial.getTemperature(), 0.0);
    assertEquals(0.0, frozen.getReleasedMassKg(), 0.0);
    assertThrows(UnsupportedOperationException.class, () -> frozen.getInitialComponentMassKg().clear());
    SystemInterface copy = vessel.getFluid();
    copy.setTemperature(500.0);
    assertTrue(vessel.getFluid().getTemperature() < 300.0);
    balanced(vessel);
  }

  @Tag("slow")
  @Test
  void gasWithdrawalFromTwoPhaseInventoryIsSelectiveConservativeAndConvergent() throws Exception {
    double[] finalPressurePa = new double[3];
    StringBuilder csv = new StringBuilder(
        "maxSubstep_s,time_s,pressure_Pa,releasedMass_kg,releasedMethane_kg,releasedNButane_kg,energyResidual_J\n");
    for (int refinement = 0; refinement < 3; refinement++) {
      double maxStep = 0.04 / Math.pow(2.0, refinement);
      SystemInterface initial = twoPhaseHydrocarbon();
      ReleaseInventory vessel = new ReleaseInventory("two-phase", initial, 0.02, 0.001, 0.62, 101325.0,
          new HomogeneousEquilibriumReleaseModel(), maxStep, PhaseType.GAS);
      SystemInterface withdrawal = vessel.getReleaseRequest().getFluid();
      double methaneMassFraction = withdrawal.getComponent("methane").getNumberOfmoles()
          * withdrawal.getComponent("methane").getMolarMass() / withdrawal.getMass("kg");
      assertTrue(methaneMassFraction > vessel.getBalance().getInitialComponentMassKg().get("methane")
          / vessel.getFluid().getMass("kg"));
      vessel.runTransient(0.2, UUID.randomUUID());
      ReleaseInventory.Balance balance = vessel.getBalance();
      assertTrue(balance.getReleasedMassKg() > 0.0);
      assertEquals(methaneMassFraction,
          balance.getReleasedComponentMassKg().get("methane") / balance.getReleasedMassKg(), 2e-3);
      assertEquals(PhaseType.GAS, vessel.getWithdrawalPhaseType());
      assertTrue(vessel.isPhaseSelective());
      assertTrue(vessel.getFluid().getNumberOfPhases() >= 1);
      finalPressurePa[refinement] = vessel.getFluid().getPressure() * 1e5;
      balanced(vessel);
      csv.append(maxStep).append(",0.2,").append(finalPressurePa[refinement]).append(',')
          .append(balance.getReleasedMassKg()).append(',').append(balance.getReleasedComponentMassKg().get("methane"))
          .append(',').append(balance.getReleasedComponentMassKg().get("n-butane")).append(',')
          .append(balance.getInternalEnergyJ() + balance.getReleasedEnergyJ() - balance.getInitialEnergyJ())
          .append('\n');
    }
    double coarse = Math.abs(finalPressurePa[0] - finalPressurePa[1]);
    double fine = Math.abs(finalPressurePa[1] - finalPressurePa[2]);
    assertTrue(coarse > 0.0 && fine < coarse * 0.75, "Expected refinement of phase-selective inventory pressure");
    write("source-term-benchmarks", "inventory-phase-selected-convergence.csv", csv.toString());
  }

  @Test
  void liquidWithdrawalUsesExplicitPhaseAndRejectsAbsentPhase() {
    SystemInterface liquid = new SystemSrkEos(300.0, 20.0);
    liquid.addComponent("propane", 0.8);
    liquid.addComponent("n-butane", 0.2);
    liquid.setMixingRule("classic");
    new ThermodynamicOperations(liquid).TPflash();
    liquid.init(3);
    PhaseType liquidType = liquid.hasPhaseType(PhaseType.OIL) ? PhaseType.OIL : PhaseType.LIQUID;
    ReleaseInventory vessel = new ReleaseInventory("liquid", liquid, 0.02, 0.001, 0.62, 3e5,
        new HomogeneousEquilibriumReleaseModel(), 0.01, liquidType);
    vessel.runTransient(0.05, UUID.randomUUID());
    assertTrue(vessel.getBalance().getReleasedMassKg() > 0.0);
    assertEquals(liquidType, vessel.getWithdrawalPhaseType());
    balanced(vessel);

    assertThrows(IllegalArgumentException.class, () -> new ReleaseInventory("missing", liquid, 0.02, 0.001, 0.62, 3e5,
        new HomogeneousEquilibriumReleaseModel(), 0.01, PhaseType.GAS));
  }

  @Test
  void phaseSelectedFramesRemainSchemaValidForBothProcessContainers() {
    for (boolean useModel : new boolean[] {false, true}) {
      ReleaseInventory vessel = new ReleaseInventory("two-phase", twoPhaseHydrocarbon(), 0.02, 0.001, 0.62, 101325.0,
          new HomogeneousEquilibriumReleaseModel(), 0.02, PhaseType.GAS);
      ProcessSystem process = new ProcessSystem();
      process.add(vessel);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("multiphase-area", process);
        session = new SourceTermSession("phase-selected", model, CLOCK);
        session.addInventorySource("opening", "multiphase-area", "two-phase");
      } else {
        session = new SourceTermSession("phase-selected", process, CLOCK);
        session.addInventorySource("opening", "two-phase");
      }
      assertEquals(SourceTermFrame.Status.VALID, session.runSteadyState().get(0).getStatus());
      SourceTermFrame frame = session.step(0.02).get(0);
      assertEquals(SourceTermFrame.Status.VALID, frame.getStatus(), frame.toJson());
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals("COUPLED_RIGID_ADIABATIC_PHASE_SELECTED_INVENTORY", provenance.get("releaseBasis").getAsString());
      assertEquals("GAS", provenance.get("inventoryWithdrawalPhase").getAsString());
      balanced(vessel);
    }
  }

  @Test
  void explicitPhaseExhaustionPlanTransitionsConservativelyAndExportsProvenance() {
    for (boolean useModel : new boolean[] {false, true}) {
      SystemInterface fluid = nearGasExhaustionHydrocarbon();
      PhaseType liquidType = fluid.hasPhaseType(PhaseType.OIL) ? PhaseType.OIL : PhaseType.LIQUID;
      List<PhaseType> plan = Arrays.asList(PhaseType.GAS, liquidType);
      ReleaseInventory vessel = new ReleaseInventory("transition", fluid, 0.02, 0.001, 0.62, 101325.0,
          stablePhaseReleaseModel(0.001), 0.15, plan, 0.02618);
      double initialGasMethaneMassFraction = vessel.getReleaseRequest().getFluid().getComponent("methane")
          .getNumberOfmoles() * vessel.getReleaseRequest().getFluid().getComponent("methane").getMolarMass()
          / vessel.getReleaseRequest().getFluid().getMass("kg");
      ProcessSystem process = new ProcessSystem();
      process.add(vessel);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("transition-area", process);
        session = new SourceTermSession("phase-transition", model, CLOCK);
        session.addInventorySource("opening", "transition-area", "transition");
      } else {
        session = new SourceTermSession("phase-transition", process, CLOCK);
        session.addInventorySource("opening", "transition");
      }
      assertEquals(SourceTermFrame.Status.VALID, session.runSteadyState().get(0).getStatus());
      SourceTermFrame frame = session.step(0.3).get(0);
      assertEquals(SourceTermFrame.Status.VALID, frame.getStatus(), frame.toJson());
      assertEquals(liquidType, vessel.getWithdrawalPhaseType());
      assertEquals(plan, vessel.getWithdrawalPhasePlan());
      assertEquals(1, vessel.getLastPhaseTransitions());
      assertEquals(1, vessel.getTotalPhaseTransitions());
      assertTrue(vessel.getBalance().getReleasedComponentMassKg().get("methane")
          / vessel.getBalance().getReleasedMassKg() < initialGasMethaneMassFraction);
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals("COUPLED_RIGID_ADIABATIC_PHASE_TRANSITION_INVENTORY", provenance.get("releaseBasis").getAsString());
      assertEquals(liquidType.name(), provenance.get("inventoryWithdrawalPhase").getAsString());
      assertEquals("[GAS, " + liquidType.name() + "]", provenance.get("inventoryWithdrawalPhasePlan").getAsString());
      assertEquals("1", provenance.get("inventoryLastPhaseTransitions").getAsString());
      assertEquals("1", provenance.get("inventoryTotalPhaseTransitions").getAsString());
      balanced(vessel);
    }
  }

  @Test
  void phaseTransitionRefinesAcrossNearbyThresholds() throws Exception {
    StringBuilder csv = new StringBuilder(
        "threshold_mass_fraction,max_substep_s,pressure_Pa,temperature_K,released_mass_kg,transitions\n");
    double[][] pressures = new double[3][3];
    double[] thresholds = {0.026175, 0.026180, 0.026185};
    for (int thresholdIndex = 0; thresholdIndex < thresholds.length; thresholdIndex++) {
      for (int refinement = 0; refinement < 3; refinement++) {
        SystemInterface fluid = nearGasExhaustionHydrocarbon();
        PhaseType liquidType = fluid.hasPhaseType(PhaseType.OIL) ? PhaseType.OIL : PhaseType.LIQUID;
        double maxSubstep = 0.15 / Math.pow(2.0, refinement);
        ReleaseInventory vessel = new ReleaseInventory("transition-refinement", fluid, 0.02, 0.001, 0.62, 101325.0,
            stablePhaseReleaseModel(0.001), maxSubstep, Arrays.asList(PhaseType.GAS, liquidType),
            thresholds[thresholdIndex]);
        vessel.runTransient(0.3, UUID.randomUUID());
        assertEquals(liquidType, vessel.getWithdrawalPhaseType());
        assertEquals(1, vessel.getTotalPhaseTransitions());
        assertEquals(0.0003, vessel.getBalance().getReleasedMassKg(), 1e-14);
        balanced(vessel);
        pressures[thresholdIndex][refinement] = vessel.getFluid().getPressure() * 1e5;
        csv.append(thresholds[thresholdIndex]).append(',').append(maxSubstep).append(',')
            .append(pressures[thresholdIndex][refinement]).append(',').append(vessel.getFluid().getTemperature())
            .append(',').append(vessel.getBalance().getReleasedMassKg()).append(',')
            .append(vessel.getTotalPhaseTransitions()).append('\n');
      }
      double coarseChange = Math.abs(pressures[thresholdIndex][1] - pressures[thresholdIndex][0]);
      double fineChange = Math.abs(pressures[thresholdIndex][2] - pressures[thresholdIndex][1]);
      assertTrue(fineChange <= coarseChange * 1.05 + 1e-6,
          "phase-transition pressure did not refine for threshold " + thresholds[thresholdIndex]);
    }
    assertTrue(Math.abs(pressures[0][2] - pressures[2][2]) / pressures[1][2] < 5e-4,
        "nearby exhaustion thresholds must remain numerically stable");
    write("source-term-benchmarks", "inventory-phase-transition-refinement.csv", csv.toString());
  }

  @Test
  void phasePlanIsValidatedImmutableAndNeverSkipsAMissingNextPhase() {
    SystemInterface fluid = nearGasExhaustionHydrocarbon();
    ReleaseFlowModel model = stablePhaseReleaseModel(0.001);
    assertThrows(IllegalArgumentException.class, () -> new ReleaseInventory("empty", fluid, 0.02, 0.001, 0.62, 101325.0,
        model, 0.15, Collections.<PhaseType>emptyList(), 0.0));
    assertThrows(IllegalArgumentException.class, () -> new ReleaseInventory("duplicate", fluid, 0.02, 0.001, 0.62,
        101325.0, model, 0.15, Arrays.asList(PhaseType.GAS, PhaseType.GAS), 0.0));
    assertThrows(IllegalArgumentException.class, () -> new ReleaseInventory("threshold", fluid, 0.02, 0.001, 0.62,
        101325.0, model, 0.15, Collections.singletonList(PhaseType.GAS), Double.NaN));

    PhaseType liquidType = fluid.hasPhaseType(PhaseType.OIL) ? PhaseType.OIL : PhaseType.LIQUID;
    List<PhaseType> callerPlan = new ArrayList<PhaseType>(Arrays.asList(PhaseType.GAS, PhaseType.AQUEOUS, liquidType));
    ReleaseInventory vessel = new ReleaseInventory("ordered", fluid, 0.02, 0.001, 0.62, 101325.0, model, 0.15,
        callerPlan, 0.02618);
    callerPlan.clear();
    assertEquals(Arrays.asList(PhaseType.GAS, PhaseType.AQUEOUS, liquidType), vessel.getWithdrawalPhasePlan());
    ReleaseInventory.Balance before = vessel.getBalance();
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> vessel.runTransient(0.3, UUID.randomUUID()));
    assertTrue(error.getMessage().contains("next=AQUEOUS"));
    assertEquals(before.getReleasedMassKg(), vessel.getBalance().getReleasedMassKg(), 0.0);
    assertEquals(before.getInternalEnergyJ(), vessel.getBalance().getInternalEnergyJ(), 0.0);
    assertEquals(PhaseType.GAS, vessel.getWithdrawalPhaseType());
    assertEquals(0, vessel.getTotalPhaseTransitions());
  }

  @Test
  void exhaustedPlanFailsAtomicallyWithoutInferringAnotherPhase() {
    SystemInterface fluid = nearGasExhaustionHydrocarbon();
    ReleaseInventory vessel = new ReleaseInventory("exhausted", fluid, 0.02, 0.001, 0.62, 101325.0,
        new HomogeneousEquilibriumReleaseModel(), 0.15, Collections.singletonList(PhaseType.GAS), 0.02618);
    ReleaseInventory.Balance before = vessel.getBalance();
    UUID beforeId = vessel.getCalculationIdentifier();
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> vessel.runTransient(0.3, UUID.randomUUID()));
    assertTrue(error.getMessage().contains("INVENTORY_WITHDRAWAL_PHASE_PLAN_EXHAUSTED"));
    assertEquals(before.getReleasedMassKg(), vessel.getBalance().getReleasedMassKg(), 0.0);
    assertEquals(before.getInternalEnergyJ(), vessel.getBalance().getInternalEnergyJ(), 0.0);
    assertEquals(before.getTimeS(), vessel.getBalance().getTimeS(), 0.0);
    assertEquals(beforeId, vessel.getCalculationIdentifier());
    assertEquals(PhaseType.GAS, vessel.getWithdrawalPhaseType());
    assertEquals(0, vessel.getLastPhaseTransitions());
    assertEquals(0, vessel.getTotalPhaseTransitions());
  }

  @Test
  void energyWithdrawalUsesStagnationEnthalpyIncludingFlowWork() {
    ReleaseInventory vessel = inventory(2.0, 0.1);
    SystemInterface initial = vessel.getFluid();
    double rate = vessel.getReleaseModel().calculate(vessel.getReleaseRequest()).getMassFlowRateKgS();
    double expectedEnergyLoss = rate * 0.1 * initial.getEnthalpy("J/kg");
    vessel.runTransient(0.1, UUID.randomUUID());
    assertEquals(rate * 0.1, vessel.getBalance().getReleasedMassKg(), 1e-14);
    assertEquals(expectedEnergyLoss, vessel.getBalance().getReleasedEnergyJ(), 1e-10);
    assertTrue(Math.abs(expectedEnergyLoss - rate * 0.1 * initial.getInternalEnergy("J/kg")) > 1.0);
    balanced(vessel);
  }

  @Test
  void refinementConvergesAndMatchesIndependentAdiabaticGasLimit() throws Exception {
    StringBuilder csv = new StringBuilder("initialPressure_Pa,maxSubstep_s,time_s,pressure_Pa,mass_kg,temperature_K,"
        + "releasedMass_kg,energyResidual_J,analyticalMass_kg,analyticalPressure_Pa\n");
    for (double initialPressure : new double[] {2.0, 2.2}) {
      double[] pressures = new double[3];
      for (int i = 0; i < 3; i++) {
        double dt = 0.2 / Math.pow(2.0, i);
        ReleaseInventory vessel = inventory(initialPressure, dt);
        SystemInterface fluid = vessel.getFluid();
        double gamma = fluid.getGamma();
        double mass0 = fluid.getMass("kg");
        double temperature0 = fluid.getTemperature();
        double pressure0 = fluid.getPressure() * 1e5;
        // Independent closed-form constant-gamma rigid adiabatic choked blowdown solution.
        double rSpecific = 8.31446261815324 / fluid.getMolarMass();
        double rate0 = 0.7 * Math.PI * 0.01 * 0.01 / 4.0 * pressure0 * Math.sqrt(gamma / (rSpecific * temperature0))
            * Math.pow(2.0 / (gamma + 1.0), (gamma + 1.0) / (2.0 * (gamma - 1.0)));
        double fraction = Math.pow(1.0 + (gamma - 1.0) * rate0 * 10.0 / (2.0 * mass0), -2.0 / (gamma - 1.0));
        vessel.runTransient(10.0, UUID.randomUUID());
        SystemInterface finalFluid = vessel.getFluid();
        pressures[i] = finalFluid.getPressure() * 1e5;
        assertEquals(mass0 * fraction, finalFluid.getMass("kg"), mass0 * 0.003);
        assertEquals(pressure0 * Math.pow(fraction, gamma), pressures[i], pressure0 * 0.003);
        assertEquals(temperature0 * Math.pow(fraction, gamma - 1.0), finalFluid.getTemperature(), temperature0 * 0.003);
        balanced(vessel);
        ReleaseInventory.Balance b = vessel.getBalance();
        csv.append(pressure0).append(',').append(dt).append(",10.0,").append(pressures[i]).append(',')
            .append(finalFluid.getMass("kg")).append(',').append(finalFluid.getTemperature()).append(',')
            .append(b.getReleasedMassKg()).append(',')
            .append(b.getInternalEnergyJ() + b.getReleasedEnergyJ() - b.getInitialEnergyJ()).append(',')
            .append(mass0 * fraction).append(',').append(pressure0 * Math.pow(fraction, gamma)).append('\n');
      }
      double coarse = Math.abs(pressures[0] - pressures[1]);
      double fine = Math.abs(pressures[1] - pressures[2]);
      assertTrue(coarse > 0.0 && fine < coarse * 0.6, "Expected first-order timestep convergence");
    }
    write("source-term-benchmarks", "inventory-convergence.csv", csv.toString());
  }

  @Test
  void documentationExampleAndPhysicalIsolationWorkForBothContainers() throws Exception {
    for (boolean useModel : new boolean[] {false, true}) {
      ReleaseInventory vessel = inventory(2.0, 0.1);
      ProcessSystem process = new ProcessSystem();
      process.add(vessel);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("gas-area", process);
        session = new SourceTermSession("inventory-study", model, CLOCK);
        session.addInventorySource("opening", "gas-area", "inventory");
      } else {
        session = new SourceTermSession("inventory-study", process, CLOCK);
        session.addInventorySource("opening", "inventory");
      }
      SourceTermFrame first = session.runSteadyState().get(0);
      assertEquals(SourceTermFrame.Status.VALID, first.getStatus(), first.toJson());
      assertEquals(0.0, vessel.getBalance().getReleasedMassKg(), 0.0);
      SourceTermFrame next = session.step(0.5).get(0);
      assertEquals(SourceTermFrame.Status.VALID, next.getStatus(), next.toJson());
      assertEquals(0.5, next.getSimulationTimeS(), 0.0);
      assertEquals(0.5, vessel.getTime(), 0.0);
      assertEquals(process.getCalculationIdentifier(), vessel.getCalculationIdentifier());
      JsonObject frame = JsonParser.parseString(next.toJson()).getAsJsonObject();
      JsonObject provenance = frame.getAsJsonObject("provenance");
      assertEquals("COUPLED_RIGID_ADIABATIC_GAS_INVENTORY", provenance.get("releaseBasis").getAsString());
      assertEquals(vessel.getBalance().getReleasedMassKg(), provenance.get("cumulativeReleasedMassKg").getAsDouble(),
          0.0);
      assertEquals(vessel.getFluid().getPressure() * 1e5, frame.getAsJsonObject("source").getAsJsonObject("stations")
          .getAsJsonObject("UPSTREAM_STAGNATION").getAsJsonObject("pressure").get("value").getAsDouble(), 1e-6);
      assertEquals(next.toJson(), next.toJson());
      write("source-term-contract-fixtures", "inventory-" + useModel + ".json", next.toJson());
      vessel.setReleaseEnabled(false);
      double released = vessel.getBalance().getReleasedMassKg();
      SourceTermFrame closed = session.step(0.5).get(0);
      assertEquals(SourceTermFrame.Status.DISABLED, closed.getStatus(), closed.toJson());
      assertTrue(closed.toJson().contains("INVENTORY_OPENING_CLOSED"));
      assertEquals(released, vessel.getBalance().getReleasedMassKg(), 0.0);
      write("source-term-contract-fixtures", "inventory-closed-" + useModel + ".json", closed.toJson());
      vessel.setReleaseEnabled(true);
      assertEquals(SourceTermFrame.Status.VALID, session.step(0.5).get(0).getStatus());
      assertTrue(vessel.getBalance().getReleasedMassKg() > released);
      balanced(vessel);
    }
  }

  @Test
  void repeatedNativeEvaluationDoesNotWithdrawTwice() {
    ReleaseInventory vessel = inventory(2.0, 0.1);
    ProcessSystem process = new ProcessSystem();
    process.add(vessel);
    process.setIntegrationMethod(ProcessSystem.IntegrationMethod.SEMI_IMPLICIT);
    UUID id = UUID.randomUUID();
    process.runTransient(0.5, id);
    double released = vessel.getBalance().getReleasedMassKg();
    assertEquals(0.5, vessel.getTime(), 0.0);
    vessel.runTransient(0.5, id);
    assertEquals(released, vessel.getBalance().getReleasedMassKg(), 0.0);
    assertThrows(IllegalArgumentException.class, () -> vessel.runTransient(0.25, id));
  }

  @Test
  void noForwardPressureDifferenceLeavesInventoryUnchanged() {
    ReleaseInventory vessel = new ReleaseInventory("inventory", gas(1.0), 1.0, 0.01, 0.7, 110000.0,
        new IdealGasReleaseModel(), 0.1);
    ReleaseInventory.Balance before = vessel.getBalance();
    vessel.runTransient(10.0, UUID.randomUUID());
    assertEquals(0.0, vessel.getBalance().getReleasedMassKg(), 0.0);
    assertEquals(before.getInternalEnergyJ(), vessel.getBalance().getInternalEnergyJ(), 0.0);
    assertEquals(10.0, vessel.getTime(), 0.0);
    balanced(vessel);
  }

  @Test
  void subcriticalNearbyBackpressuresPreserveBalances() {
    for (double backPressurePa : new double[] {120000.0, 180000.0}) {
      ReleaseInventory vessel = new ReleaseInventory("inventory", gas(2.0), 1.0, 0.01, 0.7, backPressurePa,
          new IdealGasReleaseModel(), 0.1);
      ReleaseFlowResult initial = vessel.getReleaseModel().calculate(vessel.getReleaseRequest());
      assertFalse(initial.isChoked());
      vessel.runTransient(0.5, UUID.randomUUID());
      assertTrue(vessel.getBalance().getReleasedMassKg() > 0.0);
      assertTrue(vessel.getPressure() < 2.0);
      assertTrue(vessel.getPressure() * 1e5 > backPressurePa);
      balanced(vessel);
    }
  }

  @Test
  void rejectsLiquidAndScreeningRatherThanInventingADepletionModel() {
    SystemInterface liquid = new SystemSrkEos(230.0, 10.0);
    liquid.addComponent("propane", 1.0);
    liquid.setMixingRule("classic");
    assertThrows(IllegalArgumentException.class, () -> new ReleaseInventory("liquid", liquid, 1.0, 0.01, 0.7, 101325.0,
        new HomogeneousEquilibriumReleaseModel(), 0.1));
    ReleaseInventory screening = new ReleaseInventory("screen", gas(2.0), 1.0, 0.01, 0.7, 101325.0,
        new LegacyScreeningReleaseModel(), 0.1);
    assertTrue(assertThrows(IllegalStateException.class, () -> screening.runTransient(0.1, UUID.randomUUID()))
        .getMessage().contains("SCREENING_UNSUPPORTED"));
    assertEquals(0.0, screening.getTime(), 0.0);
    assertEquals(0.0, screening.getBalance().getReleasedMassKg(), 0.0);
  }

  @Test
  void modelFailureAfterSubstepRollsBackInventoryAndProducesFailClosedSession() throws Exception {
    ReleaseFlowModel failing = new ReleaseFlowModel() {
      private static final long serialVersionUID = 1L;
      private int calls;

      @Override
      public String getModelId() {
        return "ideal-gas-isentropic-orifice";
      }

      @Override
      public ReleaseFlowResult calculate(ReleaseFlowRequest request) {
        if (++calls >= 4) {
          return ReleaseFlowResult.failure(this, false, "INJECTED_FAILURE", "mid-step regression");
        }
        return new IdealGasReleaseModel().calculate(request);
      }
    };
    ReleaseInventory vessel = new ReleaseInventory("inventory", gas(2.0), 1.0, 0.01, 0.7, 10000.0, failing, 0.1);
    ProcessSystem process = new ProcessSystem();
    process.add(vessel);
    SourceTermSession session = new SourceTermSession("failed-inventory", process, CLOCK);
    session.addInventorySource("opening", "inventory");
    assertEquals(SourceTermFrame.Status.VALID, session.runSteadyState().get(0).getStatus());
    UUID beforeId = vessel.getCalculationIdentifier();
    Map<String, Double> before = vessel.getBalance().getRemainingComponentMassKg();
    SourceTermFrame failed = session.step(0.5).get(0);
    assertEquals(SourceTermFrame.Status.INVALID, failed.getStatus());
    assertFalse(JsonParser.parseString(failed.toJson()).getAsJsonObject().has("source"));
    assertEquals(before, vessel.getBalance().getRemainingComponentMassKg());
    assertEquals(0.0, vessel.getTime(), 0.0);
    assertEquals(beforeId, vessel.getCalculationIdentifier());
    assertTrue(session.isFaulted());
    assertThrows(IllegalStateException.class, () -> session.step(0.1));
    write("source-term-contract-fixtures", "inventory-failed.json", failed.toJson());
  }

  @Test
  void pressureCrossingLocatesConservativeNoFlowEvent() {
    ReleaseInventory vessel = new ReleaseInventory("inventory", gas(1.01), 0.001, 0.01, 0.7, 100000.0,
        new IdealGasReleaseModel(), 1.0);
    assertThrows(IllegalArgumentException.class, () -> vessel.runTransient(Double.NaN, UUID.randomUUID()));
    UUID id = UUID.randomUUID();
    vessel.runTransient(1.0, id);
    assertTrue(vessel.hadPressureEquilibrationEvent());
    assertTrue(vessel.getLastReleaseDurationS() > 0.0);
    assertTrue(vessel.getLastReleaseDurationS() < 1.0);
    assertEquals(100000.0, vessel.getFluid().getPressure() * 1e5, 0.011);
    assertTrue(vessel.getBalance().getReleasedMassKg() > 0.0);
    assertEquals(1.0, vessel.getTime(), 0.0);
    balanced(vessel);

    double released = vessel.getBalance().getReleasedMassKg();
    vessel.runTransient(1.0, id);
    assertEquals(released, vessel.getBalance().getReleasedMassKg(), 0.0);
  }

  @Test
  void exportDisableDoesNotDisablePhysicsAndRegistrationDoesNotDuplicateWithdrawal() {
    ReleaseInventory vessel = inventory(2.0, 0.1);
    ProcessSystem process = new ProcessSystem();
    process.add(vessel);
    SourceTermSession session = new SourceTermSession("inventory-study", process, CLOCK);
    session.addInventorySource("opening", "inventory");
    assertThrows(IllegalArgumentException.class, () -> session.addInventorySource("duplicate", "inventory"));
    session.runSteadyState();
    session.setEnabled("opening", false);
    assertEquals(SourceTermFrame.Status.DISABLED, session.step(0.1).get(0).getStatus());
    assertTrue(vessel.getBalance().getReleasedMassKg() > 0.0);
    session.setEnabled("opening", true);
    UUID oldId = process.getCalculationIdentifier();
    vessel.setReleaseEnabled(false);
    assertEquals(SourceTermFrame.Status.STALE,
        session.capture(Collections.singletonMap(SourceTermSession.SINGLE_AREA, oldId)).get(0).getStatus());
    assertThrows(UnsupportedOperationException.class, () -> vessel.setTemperature(310.0));
    assertThrows(UnsupportedOperationException.class, () -> vessel.setPressure(2.5));
  }

  @Test
  void mismatchedModelStateFailsBeforeWithdrawal() {
    ReleaseFlowModel mismatched = new ReleaseFlowModel() {
      private static final long serialVersionUID = 1L;

      @Override
      public String getModelId() {
        return "ideal-gas-isentropic-orifice";
      }

      @Override
      public ReleaseFlowResult calculate(ReleaseFlowRequest request) {
        SystemInterface wrong = request.getFluid();
        wrong.setTemperature(wrong.getTemperature() + 20.0);
        return new IdealGasReleaseModel().calculate(new ReleaseFlowRequest(wrong, request.getDiameterM(),
            request.getDischargeCoefficient(), request.getBackPressurePa()));
      }
    };
    ReleaseInventory vessel = new ReleaseInventory("inventory", gas(2.0), 1.0, 0.01, 0.7, 10000.0, mismatched, 0.1);
    assertTrue(assertThrows(IllegalStateException.class, () -> vessel.runTransient(0.1, UUID.randomUUID())).getMessage()
        .contains("RELEASE_STATE_MISMATCH"));
    assertEquals(0.0, vessel.getBalance().getReleasedMassKg(), 0.0);
  }

  @Test
  void copyPreservesIndependentInventoryAndAccounting() {
    ReleaseInventory vessel = inventory(2.0, 0.1);
    vessel.runTransient(0.2, UUID.randomUUID());
    ReleaseInventory copy = (ReleaseInventory) vessel.copy();
    double originalMass = vessel.getFluid().getMass("kg");
    copy.runTransient(0.2, UUID.randomUUID());
    assertEquals(originalMass, vessel.getFluid().getMass("kg"), 0.0);
    assertTrue(copy.getFluid().getMass("kg") < originalMass);
    balanced(copy);
  }

  private static void write(String directoryName, String filename, String value) throws Exception {
    Path directory = Paths.get("target", directoryName);
    Files.createDirectories(directory);
    Files.write(directory.resolve(filename), value.getBytes(StandardCharsets.UTF_8));
  }
}

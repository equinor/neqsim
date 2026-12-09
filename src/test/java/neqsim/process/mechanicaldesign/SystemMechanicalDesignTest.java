package neqsim.process.mechanicaldesign;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import neqsim.process.costestimation.CostEstimateBaseClass;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.GasScrubber;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.mechanicaldesign.pipeline.PipelineMechanicalDesign;
import neqsim.process.mechanicaldesign.separator.GasScrubberMechanicalDesign;
import neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesign;
import neqsim.process.mechanicaldesign.valve.ValveMechanicalDesign;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

public class SystemMechanicalDesignTest {
  private static final Logger logger = LogManager.getLogger(SystemMechanicalDesignTest.class);

  private static final class PersistentTestEquipment extends ProcessEquipmentBaseClass {
    private static final long serialVersionUID = 1000L;
    private CountingMechanicalDesign mechanicalDesign;
    private int initializationCount;

    private PersistentTestEquipment(String name) {
      super(name);
      mechanicalDesign = new CountingMechanicalDesign(this);
    }

    @Override
    public MechanicalDesign getMechanicalDesign() {
      return mechanicalDesign;
    }

    @Override
    public void initMechanicalDesign() {
      initializationCount++;
      mechanicalDesign = new CountingMechanicalDesign(this);
    }

    @Override
    public void run(UUID id) {
      setCalculationIdentifier(id);
    }

    private int getInitializationCount() {
      return initializationCount;
    }
  }

  private static final class CountingMechanicalDesign extends MechanicalDesign {
    private static final long serialVersionUID = 1000L;
    private int calculationCount;

    private CountingMechanicalDesign(PersistentTestEquipment equipment) {
      super(equipment);
    }

    @Override
    public void calcDesign() {
      calculationCount++;
      setWeightTotal(120.0);
      setVolumeTotal(12.0);
      setModuleLength(4.0);
      setModuleWidth(3.0);
      setModuleHeight(2.0);
      setMaxOperationPressure(50.0);
      setMaxOperationTemperature(60.0, "C");
    }

    private int getCalculationCount() {
      return calculationCount;
    }
  }

  private static final class FailingTestEquipment extends ProcessEquipmentBaseClass {
    private static final long serialVersionUID = 1000L;
    private final MechanicalDesign mechanicalDesign;

    private FailingTestEquipment(String name) {
      super(name);
      mechanicalDesign = new MechanicalDesign(this) {
        private static final long serialVersionUID = 1000L;

        @Override
        public void calcDesign() {
          throw new IllegalStateException("Deliberate design failure");
        }
      };
    }

    @Override
    public MechanicalDesign getMechanicalDesign() {
      return mechanicalDesign;
    }

    @Override
    public void run(UUID id) {
      setCalculationIdentifier(id);
    }
  }

  static neqsim.process.processmodel.ProcessSystem operations;

  @BeforeAll
  static void createProcess() {
    SystemInterface thermoSystem = new SystemSrkEos(298.0, 10.0);
    thermoSystem.addComponent("water", 51.0);
    thermoSystem.addComponent("nitrogen", 51.0);
    thermoSystem.addComponent("CO2", 51.0);
    thermoSystem.addComponent("methane", 51.0);
    thermoSystem.addComponent("ethane", 51.0);
    thermoSystem.addComponent("propane", 51.0);
    thermoSystem.addComponent("i-butane", 51.0);
    thermoSystem.addComponent("n-butane", 51.0);
    thermoSystem.addComponent("iC5", 51.0);
    thermoSystem.addComponent("nC5", 1.0);

    thermoSystem.addTBPfraction("C6", 1.0, 86.0 / 1000.0, 0.66);
    thermoSystem.addTBPfraction("C7", 1.0, 91.0 / 1000.0, 0.74);
    thermoSystem.addTBPfraction("C8", 1.0, 103.0 / 1000.0, 0.77);
    thermoSystem.addTBPfraction("C9", 1.0, 117.0 / 1000.0, 0.79);
    thermoSystem.addPlusFraction("C10_C12", 1.0, 145.0 / 1000.0, 0.80);
    thermoSystem.addPlusFraction("C13_C14", 1.0, 181.0 / 1000.0, 0.8279);
    thermoSystem.addPlusFraction("C15_C16", 1.0, 212.0 / 1000.0, 0.837);
    thermoSystem.addPlusFraction("C17_C19", 1.0, 248.0 / 1000.0, 0.849);
    thermoSystem.addPlusFraction("C20_C22", 1.0, 289.0 / 1000.0, 0.863);
    thermoSystem.addPlusFraction("C23_C25", 1.0, 330.0 / 1000.0, 0.875);
    thermoSystem.addPlusFraction("C26_C30", 1.0, 387.0 / 1000.0, 0.88);
    thermoSystem.addPlusFraction("C31_C38", 1.0, 471.0 / 1000.0, 0.90);
    thermoSystem.addPlusFraction("C38_C80", 1.0, 662.0 / 1000.0, 0.92);
    thermoSystem.setMixingRule("classic");
    thermoSystem.setMultiPhaseCheck(true);
    thermoSystem.setMolarComposition(new double[] {0.034266, 0.005269, 0.039189, 0.700553, 0.091154, 0.050908, 0.007751,
        0.014665, 0.004249, 0.004878, 0.004541, 0.007189, 0.006904, 0.004355, 0.007658, 0.003861, 0.003301, 0.002624,
        0.001857, 0.001320, 0.001426, 0.001164, 0.000916});
    // thermoSystem.prettyPrint();

    Stream feedStream = new Stream("feed stream", thermoSystem);
    feedStream.setFlowRate(604094, "kg/hr");
    feedStream.setTemperature(25.5, "C");
    feedStream.setPressure(26.0, "bara");

    neqsim.process.equipment.separator.ThreePhaseSeparator seprator1stStage = new neqsim.process.equipment.separator.ThreePhaseSeparator(
        "1st stage separator", feedStream);

    ThrottlingValve valve1 = new ThrottlingValve("valve1", seprator1stStage.getLiquidOutStream());
    valve1.setOutletPressure(19.0);

    Heater oilHeater = new Heater("oil heater", valve1.getOutletStream());
    oilHeater.setOutletTemperature(359.0);

    neqsim.process.equipment.separator.ThreePhaseSeparator seprator2ndStage = new neqsim.process.equipment.separator.ThreePhaseSeparator(
        "2nd stage separator", oilHeater.getOutletStream());

    ThrottlingValve valve2 = new ThrottlingValve("valve2", seprator2ndStage.getLiquidOutStream());
    valve2.setOutletPressure(2.7);

    StreamInterface recircstream1 = valve2.getOutletStream().clone("oilRecirc1");
    recircstream1.setFlowRate(1e-6, "kg/hr");

    neqsim.process.equipment.separator.ThreePhaseSeparator seprator3rdStage = new neqsim.process.equipment.separator.ThreePhaseSeparator(
        "3rd stage separator");
    seprator3rdStage.addStream(valve2.getOutletStream());
    seprator3rdStage.addStream(recircstream1);

    ThrottlingValve pipeloss1st = new ThrottlingValve("pipeloss1st", seprator3rdStage.getGasOutStream());
    pipeloss1st.setOutletPressure(2.7 - 0.03);

    Heater coolerLP = new Heater("cooler LP", pipeloss1st.getOutletStream());
    coolerLP.setOutletTemperature(273.15 + 25.0);

    Separator sepregenGas = new Separator("sepregenGas", coolerLP.getOutletStream());

    Pump oil1pump = new Pump("oil1pump", sepregenGas.getLiquidOutStream());
    oil1pump.setOutletPressure(19.);

    ThrottlingValve valveLP1 = new ThrottlingValve("valvseLP1", oil1pump.getOutletStream());
    valveLP1.setOutletPressure(2.7);

    Recycle recycle1 = new Recycle("oil recirc 1");
    recycle1.addStream(valveLP1.getOutletStream());
    recycle1.setOutletStream(recircstream1);
    recycle1.setTolerance(1e-2);

    operations = new neqsim.process.processmodel.ProcessSystem();
    operations.add(feedStream);
    operations.add(seprator1stStage);
    operations.add(valve1);
    operations.add(oilHeater);
    operations.add(seprator2ndStage);
    operations.add(valve2);
    operations.add(recircstream1);
    operations.add(seprator3rdStage);
    operations.add(pipeloss1st);
    operations.add(coolerLP);
    operations.add(sepregenGas);
    operations.add(oil1pump);
    operations.add(valveLP1);
    operations.add(recycle1);

    operations.run();
  }

  @Test
  void processHelpersPreserveConfiguredMechanicalDesign() {
    neqsim.process.processmodel.ProcessSystem process = new neqsim.process.processmodel.ProcessSystem();
    PersistentTestEquipment equipment = new PersistentTestEquipment("configured equipment");
    process.add(equipment);
    CountingMechanicalDesign configuredDesign = (CountingMechanicalDesign) equipment.getMechanicalDesign();
    configuredDesign.setMaxDesignPower(321.0);

    process.initAllMechanicalDesigns();
    process.runAllMechanicalDesigns();
    MechanicalDesign selectedDesign = process.getEquipmentMechanicalDesign(equipment.getName());

    assertSame(configuredDesign, selectedDesign);
    assertSame(configuredDesign, equipment.getMechanicalDesign());
    assertEquals(0, equipment.getInitializationCount());
    assertEquals(2, configuredDesign.getCalculationCount());
    assertEquals(321.0, configuredDesign.getPower(), 1.0e-12);
  }

  @Test
  void aggregateStateIsRepeatableDefensiveAndPersistent() {
    neqsim.process.processmodel.ProcessSystem process = new neqsim.process.processmodel.ProcessSystem();
    PersistentTestEquipment equipment = new PersistentTestEquipment("persistent equipment");
    process.add(equipment);
    CountingMechanicalDesign configuredDesign = (CountingMechanicalDesign) equipment.getMechanicalDesign();
    configuredDesign.setMaxDesignPower(654.0);
    SystemMechanicalDesign systemDesign = process.getSystemMechanicalDesign();

    systemDesign.runDesignCalculation();
    systemDesign.runDesignCalculation();

    assertSame(configuredDesign, equipment.getMechanicalDesign());
    assertEquals(0, equipment.getInitializationCount());
    assertEquals(2, configuredDesign.getCalculationCount());
    assertTrue(systemDesign.hasRunDesignCalculation());
    assertEquals(2L, systemDesign.getDesignCalculationRevision());
    assertEquals(120.0, systemDesign.getTotalWeight(), 1.0e-12);
    assertEquals(12.0, systemDesign.getTotalVolume(), 1.0e-12);
    assertEquals(12.0, systemDesign.getTotalPlotSpace(), 1.0e-12);
    assertEquals(1, systemDesign.getEquipmentList().size());
    assertEquals(4.0, systemDesign.getEquipmentList().get(0).getLength(), 1.0e-12);
    assertEquals(55.0, systemDesign.getEquipmentList().get(0).getDesignPressure(), 1.0e-12);
    assertEquals(90.0, systemDesign.getEquipmentList().get(0).getDesignTemperature(), 1.0e-12);

    systemDesign.getEquipmentList().get(0).setWeight(999.0);
    assertEquals(120.0, systemDesign.getEquipmentList().get(0).getWeight(), 1.0e-12);

    neqsim.process.processmodel.ProcessSystem restoredProcess = process.copy();
    SystemMechanicalDesign restoredDesign = restoredProcess.getSystemMechanicalDesign();
    PersistentTestEquipment restoredEquipment = (PersistentTestEquipment) restoredProcess
        .getUnit("persistent equipment");

    assertSame(restoredProcess, restoredDesign.getProcess());
    assertTrue(restoredDesign.hasRunDesignCalculation());
    assertEquals(2L, restoredDesign.getDesignCalculationRevision());
    assertEquals(120.0, restoredDesign.getTotalWeight(), 1.0e-12);
    assertEquals(654.0, restoredEquipment.getMechanicalDesign().getPower(), 1.0e-12);
  }

  @Test
  void bestEffortCalculationReturnsStructuredPartialResult() {
    neqsim.process.processmodel.ProcessSystem process = new neqsim.process.processmodel.ProcessSystem();
    process.add(new PersistentTestEquipment("first calculated"));
    process.add(new FailingTestEquipment("failed equipment"));
    process.add(new PersistentTestEquipment("second calculated"));
    SystemMechanicalDesign systemDesign = process.getSystemMechanicalDesign();

    SystemMechanicalDesignResult result = systemDesign.calculate(SystemDesignExecutionMode.BEST_EFFORT);

    assertFalse(result.isComplete());
    assertTrue(result.hasFailures());
    assertEquals(2, result.getCalculatedCount());
    assertEquals(1, result.getFailedCount());
    assertEquals(0, result.getSkippedCount());
    assertEquals(3, result.getEquipmentOutcomes().size());
    assertEquals(EquipmentDesignOutcome.Status.FAILED, result.getEquipmentOutcomes().get(1).getStatus());
    assertEquals(IllegalStateException.class.getName(), result.getEquipmentOutcomes().get(1).getErrorType());
    assertEquals("Deliberate design failure", result.getEquipmentOutcomes().get(1).getMessage());
    assertFalse(systemDesign.hasRunDesignCalculation());
    assertSame(result, systemDesign.getLastCalculationResult().get());
    assertEquals(240.0, systemDesign.getTotalWeight(), 1.0e-12);

    neqsim.process.processmodel.ProcessSystem restoredProcess = process.copy();
    SystemMechanicalDesignResult restoredResult = restoredProcess.getSystemMechanicalDesign().getLastCalculationResult()
        .get();
    assertEquals(1, restoredResult.getFailedCount());
    assertEquals("failed equipment", restoredResult.getEquipmentOutcomes().get(1).getEquipmentName());
  }

  /** A documented repeatable physical package can supply real dimensions and weights on the standard system route. */
  @Test
  void vendorReferenceUsesCeilingCapacityAndInstalledStandby() {
    ProcessEquipmentBaseClass unit = new ProcessEquipmentBaseClass("package bank") {
      private static final long serialVersionUID = 1L;

      /** {@inheritDoc} */
      @Override
      public void run(UUID id) {
        setCalculationIdentifier(id);
      }
    };
    VendorModuleMechanicalDesign design = new VendorModuleMechanicalDesign(unit, "Reference SK-57 rev 2", "m3/h", 10.0,
        4.0, 2.0, 1.5, 880.0);
    unit.setVendorModuleDesign(design);
    assertThrows(IllegalStateException.class, design::calcDesign);
    design.setDesignLoad(20.1, 1);
    neqsim.process.processmodel.ProcessSystem system = new neqsim.process.processmodel.ProcessSystem();
    system.add(unit);
    assertTrue(system.getSystemMechanicalDesign().calculate(SystemDesignExecutionMode.FAIL_FAST).isComplete());
    assertEquals(3, design.getDutyPackages());
    assertEquals(3520.0, system.getSystemMechanicalDesign().getTotalWeight(), 0.0);
    assertEquals(32.0, system.getSystemMechanicalDesign().getTotalPlotSpace(), 0.0);
    design.setDesignLoad(20.0, 0);
    design.calcDesign();
    assertEquals(2, design.getDutyPackages());
    assertEquals(1760.0, design.getWeightTotal(), 0.0);
  }

  /** Checks the cavern working-volume identity and delegates the flowline to the actual pipe design. */
  @Test
  void configuredCavernVolumeAndFlowlinePayloadRemainTraceable() {
    neqsim.process.equipment.tank.MountainCavern cavern = new neqsim.process.equipment.tank.MountainCavern("store");
    assertEquals(2000.0, cavern.sizeForWorkingLiquidInventory(1120000.0, 800.0, 0.1, 0.8), 1.0e-9);
    assertEquals(2000.0, cavern.getTotalVolume(), 1.0e-9);
    assertThrows(IllegalArgumentException.class, () -> cavern.sizeForWorkingLiquidInventory(1.0, 800.0, 0.8, 0.1));
    Stream inlet = new Stream("inlet", new SystemSrkEos(295.0, 10.0));
    neqsim.process.equipment.subsea.SimpleFlowLine line = new neqsim.process.equipment.subsea.SimpleFlowLine("line",
        inlet);
    PipelineMechanicalDesign design = line.getMechanicalDesign();
    line.initMechanicalDesign();
    assertSame(design, line.getPipeline().getMechanicalDesign());
    assertSame(design, line.getMechanicalDesign());
  }

  /** Known model objects and base placeholders never contribute fabricated mechanical modules. */
  @Test
  void planDistinguishesPhysicalCoverageGapsFromProcessStreams() {
    neqsim.process.processmodel.ProcessSystem process = new neqsim.process.processmodel.ProcessSystem();
    process.add(new Stream("boundary", new SystemSrkEos(290.0, 1.0)));
    process.add(new ProcessEquipmentBaseClass("unimplemented physical unit") {
      private static final long serialVersionUID = 1L;

      /** {@inheritDoc} */
      @Override
      public void run(UUID id) {
        setCalculationIdentifier(id);
      }
    });
    process.add(new PersistentTestEquipment("sized"));
    SystemMechanicalDesign system = process.getSystemMechanicalDesign();
    SystemMechanicalDesignResult result = system.calculate(SystemDesignExecutionMode.BEST_EFFORT);
    assertEquals(1, result.getNotApplicableCount());
    assertEquals(1, result.getUnsupportedCount());
    assertEquals(1, result.getCalculatedCount());
    assertFalse(result.isComplete());
    assertEquals(120.0, system.getTotalWeight(), 0.0);
    SystemMechanicalDesignException stopped = assertThrows(SystemMechanicalDesignException.class,
        () -> system.calculate(SystemDesignExecutionMode.FAIL_FAST));
    assertEquals(1, stopped.getPartialResult().getUnsupportedCount());
    assertEquals(1, stopped.getPartialResult().getSkippedCount());
  }

  @Test
  void failFastCalculationThrowsWithPartialResultAndSkippedEquipment() {
    neqsim.process.processmodel.ProcessSystem process = new neqsim.process.processmodel.ProcessSystem();
    process.add(new PersistentTestEquipment("calculated"));
    process.add(new FailingTestEquipment("failed equipment"));
    process.add(new PersistentTestEquipment("not attempted"));
    SystemMechanicalDesign systemDesign = process.getSystemMechanicalDesign();

    SystemMechanicalDesignException exception = assertThrows(SystemMechanicalDesignException.class,
        () -> systemDesign.calculate(SystemDesignExecutionMode.FAIL_FAST));
    SystemMechanicalDesignResult result = exception.getPartialResult();

    assertFalse(result.isComplete());
    assertEquals(SystemDesignExecutionMode.FAIL_FAST, result.getExecutionMode());
    assertEquals(1, result.getCalculatedCount());
    assertEquals(1, result.getFailedCount());
    assertEquals(1, result.getSkippedCount());
    assertEquals(EquipmentDesignOutcome.Status.SKIPPED, result.getEquipmentOutcomes().get(2).getStatus());
    assertEquals(120.0, systemDesign.getTotalWeight(), 1.0e-12);
    assertEquals(1L, systemDesign.getDesignCalculationRevision());
    assertSame(result, systemDesign.getLastCalculationResult().get());
  }

  @Test
  void testRunDesignCalculationforProcess() {
    // Test to run desgn calculation for a full process using the
    // SystemMechanicalDesign class
    SystemMechanicalDesign mecDesign = new SystemMechanicalDesign(operations);
    mecDesign.runDesignCalculation();

    /*
     * logger.info("total process weight " + mecDesign.getTotalWeight() + " kg"); logger.info("total process volume " +
     * mecDesign.getTotalVolume() + " m3"); logger.info("total plot space " + mecDesign.getTotalPlotSpace() + " m2");
     * logger.info("separator inner diameter " + ((Separator)
     * operations.getUnit("sepregenGas")).getMechanicalDesign().innerDiameter); logger.info("valve weight " +
     * ((ThrottlingValve) operations.getUnit("valve1")).getMechanicalDesign().getWeightTotal());
     */
  }

  @Test
  void testRunDesignCalculationforSeparator() {
    // Test to run design calculation for a process unit (separator using the
    // SeparatorMechanicalDesign class)
    SeparatorMechanicalDesign sepMechDesign = new SeparatorMechanicalDesign(
        (Separator) operations.getUnit("sepregenGas"));
    sepMechDesign.calcDesign();
    /*
     * logger.info("separator inner diameter " + sepMechDesign.innerDiameter);
     * logger.info("separator weight vessel shell " + sepMechDesign.weigthVesselShell);
     * logger.info("separator weight structual steel " + sepMechDesign.weightStructualSteel);
     */
  }

  @Test
  void testRunDesignCalculationforGasScrubber() {
    SystemInterface thermoSystem = new SystemSrkEos(298.0, 120.0);
    thermoSystem.addComponent("nitrogen", 1.0);
    thermoSystem.addComponent("methane", 99.0);
    thermoSystem.setMixingRule("classic");

    Stream inlets = new Stream("inlet stream", thermoSystem);
    inlets.setTemperature(20.0, "C");
    inlets.setPressure(120.0, "bara");
    inlets.setFlowRate(15.0, "MSm3/day");
    inlets.run();

    GasScrubber sep1 = new GasScrubber("scrubber1", inlets);
    sep1.run();

    GasScrubberMechanicalDesign sepMechDesign = new GasScrubberMechanicalDesign(sep1);
    sepMechDesign.setMaxOperationPressure(180);
    sepMechDesign.calcDesign();
    /*
     * logger.info("separator inner diameter " + sepMechDesign.innerDiameter);
     * logger.info("separator weight vessel shell " + sepMechDesign.weigthVesselShell);
     * logger.info("separator weight structual steel " + sepMechDesign.weightStructualSteel);
     */
    sep1.addSeparatorSection("first mesh", "meshpad");
    sepMechDesign.calcDesign();
  }

  @Test
  void testRunDesignCalculationforValve() {
    ValveMechanicalDesign valve1MechDesign = new ValveMechanicalDesign((ThrottlingValve) operations.getUnit("valve1"));
    valve1MechDesign.calcDesign();
    // logger.info("valve total weight " + valve1MechDesign.getWeightTotal());
  }

  @Test
  void testRunDesignForPipeline() {
    AdiabaticPipe pipe = new AdiabaticPipe("pipe1",
        ((neqsim.process.equipment.separator.ThreePhaseSeparator) operations.getUnit("1st stage separator"))
            .getGasOutStream());
    pipe.setDiameter(1.0);
    pipe.setLength(1000.0);
    pipe.setPipeWallRoughness(10e-6);
    pipe.setInletElevation(0.0);
    pipe.setOutletElevation(20.0);

    pipe.run();

    // logger.info("out pressure " + pipe.getOutletStream().getPressure("bara"));

    PipelineMechanicalDesign pipeMechDesign = new PipelineMechanicalDesign(pipe);
    pipeMechDesign.setMaxOperationPressure(100.0);
    pipeMechDesign.setMaxOperationTemperature(273.155 + 60.0);
    pipeMechDesign.setMinOperationPressure(50.0);
    pipeMechDesign.setMaxDesignGassVolumeFlow(100.0);
    pipeMechDesign.setCompanySpecificDesignStandards("Statoil");
    pipeMechDesign.calcDesign();

    // logger.info("wall thickness " + pipeMechDesign.getWallThickness());
  }

  @Test
  void testCostEstimateProcess() {
    SystemMechanicalDesign mecDesign = new SystemMechanicalDesign(operations);
    mecDesign.runDesignCalculation();

    CostEstimateBaseClass costEst = new CostEstimateBaseClass(mecDesign);
    costEst.getWeightBasedCAPEXEstimate();

    // logger.info("weight based cost estmate " + costEst.getWeightBasedCAPEXEstimate());
  }
}

package neqsim.process.mechanicaldesign;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.adsorber.AdsorptionBed;
import neqsim.process.equipment.adsorber.SimpleAdsorber;
import neqsim.process.equipment.adsorber.PressureSwingAdsorptionBed;
import neqsim.process.equipment.diffpressure.Orifice;
import neqsim.process.equipment.flare.Flare;
import neqsim.process.equipment.flare.FlareStack;
import neqsim.process.equipment.heatexchanger.Dryer;
import neqsim.process.equipment.heatexchanger.ReBoiler;
import neqsim.process.equipment.heatexchanger.UtilityStreamSpecification;
import neqsim.process.equipment.membrane.MembraneSeparator;
import neqsim.process.equipment.separator.Crystallizer;
import neqsim.process.equipment.separator.LiquidLiquidExtractor;
import neqsim.process.equipment.separator.PressureFilter;
import neqsim.process.equipment.separator.RotaryVacuumFilter;
import neqsim.process.equipment.separator.ScrewPress;
import neqsim.process.equipment.separator.SolidsCentrifuge;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.mechanicaldesign.flare.FlareMechanicalDesign;
import neqsim.process.mechanicaldesign.membrane.MembraneMechanicalDesign;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Process-duty and unit-conversion checks for additional sizing entry points.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class AdditionalProcessEquipmentSizingTest {
  /**
   * Creates a solved feed at 300 K and 10 bara.
   *
   * @param component fluid component
   * @param flow rate in kg/h
   * @return solved stream
   */
  private Stream feed(String component, double flow) {
    SystemInterface fluid = new SystemSrkEos(300.0, 10.0);
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule("classic");
    Stream stream = new Stream(component, fluid);
    stream.setFlowRate(flow, "kg/hr");
    stream.run();
    return stream;
  }

  /** The thermal design uses complete-combustion duty even for an oxygen-limited emissions scenario. */
  @Test
  void flareDesignUsesCalculatedDuty() {
    Stream gas = feed("methane", 5000.0);
    Flare flare = new Flare("F", gas);
    flare.run();
    FlareMechanicalDesign design = flare.getMechanicalDesign();
    flare.initMechanicalDesign();
    assertSame(design, flare.getMechanicalDesign());
    design.calcDesign();
    assertEquals(flare.getHeatDuty("MW"), design.getDesignHeatReleaseMW(), 1e-8);
    assertTrue(design.getWeightTotal() > 0.0 && design.getTipDiameter() > 0.1);
    assertTrue(design.getWallThickness() < 0.1);

    FlareStack stack = new FlareStack("S");
    stack.setReliefInlet(gas);
    assertThrows(IllegalStateException.class, () -> stack.getMechanicalDesign().calcDesign());
    stack.run();
    stack.getMechanicalDesign().calcDesign();
    assertEquals(flare.getHeatDuty("MW"), stack.getMechanicalDesign().getDesignHeatReleaseMW(), 1e-8);
    assertTrue(stack.getMechanicalDesign().getDesignHeatReleaseMW() >= stack.getHeatReleaseMW());
  }

  /** Active module count reflects specified element area, and missing throughput data raises a hold. */
  @Test
  void membraneSizingUsesSpecifiedAreaOrNetFlux() {
    MembraneSeparator membrane = new MembraneSeparator("M", feed("methane", 2500.0));
    membrane.setDefaultPermeateFraction(0.2);
    membrane.run();
    MembraneMechanicalDesign design = membrane.getMechanicalDesign();
    assertThrows(IllegalStateException.class, design::calcDesign);
    design.setDesignPermeateFlux(0.05);
    design.setAreaPerModule(12.0);
    membrane.initMechanicalDesign();
    design.calcDesign();
    double expected = membrane.getPermeateStream().getFlowRate("mole/sec") / 0.05;
    assertSame(design, membrane.getMechanicalDesign());
    assertEquals(expected, design.getTotalMembraneArea(), 1e-8);
    assertEquals((int) Math.ceil(expected / 12.0), design.getNumberOfModules());
    membrane.setMembraneArea(240.0);
    design.setModuleType("SPIRAL_WOUND");
    design.setAreaPerModule(40.0);
    design.calcDesign();
    assertEquals(6, design.getNumberOfModules());
    assertEquals(design.getHousingWallThickness() / 1000, design.getWallThickness(), 1e-12);
    assertTrue(design.getTotalSkidWeight() > 0.0);
  }

  /** Working capacity holds the integrated captured duty; area scales with actual volumetric gas rate. */
  @Test
  void adsorptionBedSizesAtActualGasConditions() {
    Stream gas = feed("methane", 250.0);
    for (AdsorptionBed bed : new AdsorptionBed[] {new AdsorptionBed("A", gas),
        new PressureSwingAdsorptionBed("P", gas)}) {
      bed.sizeForWorkingCapacity("methane", 2.0, 0.8, 0.1, 0.12);
      assertEquals(4000.0, bed.getAdsorbentMass(), 1e-6);
      bed.getMechanicalDesign().setVesselBasis(15.0, 1.0);
      bed.initMechanicalDesign();
      bed.getMechanicalDesign().calcDesign();
      assertEquals(bed.getBedLength() + 1.0, bed.getMechanicalDesign().getTantanLength(), 1e-9);
      assertTrue(bed.getMechanicalDesign().getWeightTotal() > bed.getAdsorbentMass());
      double area = Math.PI * bed.getBedDiameter() * bed.getBedDiameter() / 4.0;
      assertEquals(0.12, gas.getFlowRate("m3/sec") / area, 1e-8);
      assertThrows(IllegalArgumentException.class, () -> bed.sizeForWorkingCapacity("methane", 0, 0.8, 0.1, 0.1));
    }
  }

  /** Required cloth area reflects solved filtrate and net full-cycle flux for both filter types. */
  @Test
  void filtersSizeFromNetLiquidProduction() {
    Stream slurry = feed("water", 1000);
    PressureFilter press = new PressureFilter("PF", slurry);
    assertThrows(IllegalStateException.class, () -> press.sizeForFiltrateFlux(0.5));
    press.setDefaultSolidsSplit(0.05);
    press.run();
    assertEquals(press.getLiquidOutStream().getFlowRate("m3/hr") / 0.5, press.sizeForFiltrateFlux(0.5), 1e-10);
    RotaryVacuumFilter drum = new RotaryVacuumFilter("VF", slurry);
    drum.setDefaultSolidsSplit(0.05);
    drum.run();
    assertEquals(drum.sizeForFiltrateFlux(0.25), drum.getFilterArea());
    assertThrows(IllegalArgumentException.class, () -> drum.sizeForFiltrateFlux(0.0));
  }

  /** Bore inversion recovers the original design flow using the same forward metering equation. */
  @Test
  void orificeSolvesBoreForSpecifiedDifferential() {
    Stream gas = feed("methane", 2500);
    Orifice plate = new Orifice("restriction");
    plate.setInletStream(gas);
    double bore = plate.sizeForDesignDifferential(0.12, 9.8, "corner");
    SystemInterface fluid = gas.getFluid();
    double back = Orifice.calculateMassFlowRate(0.12, bore, 1e6, 9.8e5, fluid.getDensity("kg/m3"),
        fluid.getViscosity("kg/msec"), fluid.getPhase(0).getGamma(), "corner");
    assertEquals(2500.0 / 3600.0, back, 1e-7);
    assertThrows(IllegalArgumentException.class, () -> plate.sizeForDesignDifferential(0.12, 6.0, "corner"));
  }

  /** Sizing a standalone reboiler uses the issued heat duty and heating-medium basis. */
  @Test
  void reboilerSizesFromProvidedHeatingMedium() {
    ReBoiler unit = new ReBoiler("RB", feed("water", 10000));
    unit.setReboilerDuty(50000);
    unit.run();
    assertThrows(IllegalStateException.class, () -> unit.getMechanicalDesign().calcDesign());
    UtilityStreamSpecification steam = new UtilityStreamSpecification();
    steam.setSupplyTemperature(420, "K");
    steam.setReturnTemperature(420, "K");
    steam.setOverallHeatTransferCoefficient(600);
    unit.setUtilitySpecification(steam);
    steam.setOverallHeatTransferCoefficient(900);
    assertEquals(600.0, unit.getUtilitySpecification().getOverallHeatTransferCoefficient(), 0.0);
    unit.getUtilitySpecification().setOverallHeatTransferCoefficient(750);
    assertEquals(900.0, steam.getOverallHeatTransferCoefficient(), 0.0);
    unit.getMechanicalDesign().calcDesign();
    assertTrue(unit.getMechanicalDesign().getHeatTransferArea() > 0);
    assertEquals(50000.0,
        unit.getMechanicalDesign().getCalculatedUA() * unit.getMechanicalDesign().getLogMeanTemperatureDifference(),
        1e-5);
  }

  /** Both liquid inventories and the thermal area are derived from actual duties and explicit basis. */
  @Test
  void sizesContactVolumesAndDryerSurface() {
    Stream feed = feed("water", 1000);
    Stream solvent = feed("n-heptane", 600);
    LiquidLiquidExtractor extractor = new LiquidLiquidExtractor("extractor", feed, solvent);
    extractor.setResidenceTimePerStage(12);
    assertEquals((feed.getFlowRate("m3/hr") + solvent.getFlowRate("m3/hr")) / 4.0,
        extractor.sizeContactStageVolume(0.8), 1e-8);
    Crystallizer crystallizer = new Crystallizer("C", feed);
    crystallizer.setResidenceTime(2.0);
    assertEquals(feed.getFlowRate("m3/hr") * 2.5, crystallizer.sizeForResidenceTime(0.8), 1e-8);
    Dryer dryer = new Dryer("D", feed);
    assertThrows(IllegalStateException.class, () -> dryer.sizeHeatingSurface(200.0, 40.0));
    dryer.setOutletTemperature(375.0);
    dryer.run();
    assertEquals(dryer.getHeatDuty() / 8000.0, dryer.sizeHeatingSurface(200.0, 40.0), 1e-8);
  }

  /** Both solids-handling screens close their defining throughput balances at the design point. */
  @Test
  void sizesScrewAndCentrifugeToSlurryDuty() {
    Stream feed = feed("water", 1600.0);
    double actualFlow = feed.getFlowRate("m3/sec");
    SolidsCentrifuge centrifuge = new SolidsCentrifuge("C", feed);
    assertEquals(actualFlow, centrifuge.sizeEquivalentSettlingArea(0.001, 0.7) * 0.001 * 0.7, 1e-12);
    ScrewPress press = new ScrewPress("SP", feed);
    press.setScrewSpeed(10.0);
    double diameter = press.sizeInletFlightDiameter(0.5, 0.8, 0.6);
    double theoretical = Math.PI / 4.0 * Math.pow(diameter, 3) * (1.0 - 0.5 * 0.5) * 0.8 * 0.6 * 10 / 60.0;
    assertEquals(actualFlow, theoretical, 1e-12);
  }

  /** The legacy model uses transfer height and actual gas throughput rather than a separator cast. */
  @Test
  void simplifiedAdsorberDesignUsesTransferHeight() {
    SystemInterface fluid = new SystemSrkEos(300.0, 10.0);
    fluid.addComponent("methane", 0.95);
    fluid.addComponent("CO2", 0.05);
    fluid.setMixingRule("classic");
    Stream gas = new Stream("adsorber feed", fluid);
    gas.setFlowRate(1500, "kg/hr");
    gas.run();
    SimpleAdsorber unit = new SimpleAdsorber("adsorber", gas);
    unit.setHTU(0.7);
    unit.setNTU(3.0);
    unit.getMechanicalDesign().setDesignSuperficialVelocity(0.12);
    unit.getMechanicalDesign().setVesselBasis(15.0, 1.0);
    unit.getMechanicalDesign().calcDesign();
    unit.getMechanicalDesign().setDesign();
    assertEquals(3.1, unit.getMechanicalDesign().getTantanLength(), 1e-9);
    assertTrue(unit.getMechanicalDesign().getWeightTotal() > 0);
  }

}

package neqsim.process.costestimation.equipmentlist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.costestimation.equipmentlist.EquipmentList.DesignPressureRule;
import neqsim.process.costestimation.equipmentlist.EquipmentList.VesselSizeBasis;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesign;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Early-phase (concept / FEED screening) design tests on a public synthetic concept platform: equipment sized from the
 * design-case heat and mass balance without datasheet geometry. Covers the vertical scrubber height build-up (TR1965 /
 * NORSOK P-002 9.3), the liquid level of horizontal separators, and the design flow factor of the equipment list.
 *
 * @author esol
 */
public class EquipmentListEarlyPhaseTest {
  /**
   * Returns the synthetic well stream of the concept platform (oil with associated gas and water).
   *
   * @return fluid at 70 C and 61 bara
   */
  static SystemInterface wellFluid() {
    SystemInterface f = new SystemSrkEos(273.15 + 70.0, 61.0);
    f.addComponent("nitrogen", 0.5);
    f.addComponent("CO2", 1.5);
    f.addComponent("methane", 55.0);
    f.addComponent("ethane", 7.0);
    f.addComponent("propane", 5.0);
    f.addComponent("i-butane", 1.0);
    f.addComponent("n-butane", 2.0);
    f.addComponent("i-pentane", 0.8);
    f.addComponent("n-pentane", 1.0);
    f.addComponent("n-hexane", 1.2);
    f.addComponent("n-heptane", 3.0);
    f.addComponent("n-decane", 6.0);
    f.addComponent("water", 12.0);
    f.addTBPfraction("C20", 4.0, 0.282, 0.86);
    f.setMixingRule("classic");
    f.setMultiPhaseCheck(true);
    return f;
  }

  /**
   * Builds the synthetic concept platform: three-stage separation, recompression with suction scrubbers and coolers,
   * export compression and oil export pump. Design basis: 400 t/h well stream at 61 bara and 70 C.
   *
   * @return solved process
   */
  static ProcessSystem conceptPlatform() {
    ProcessSystem ps = new ProcessSystem("Synthetic concept platform");
    Stream feed = new Stream("well stream", wellFluid());
    feed.setFlowRate(400000.0, "kg/hr");
    ps.add(feed);
    ThreePhaseSeparator hp = new ThreePhaseSeparator("20-VA001 HP separator", feed);
    hp.setOrientation("horizontal");
    ps.add(hp);
    ThrottlingValve v1 = new ThrottlingValve("HP oil valve", hp.getOilOutStream());
    v1.setOutletPressure(11.0);
    ps.add(v1);
    ThreePhaseSeparator mp = new ThreePhaseSeparator("20-VA002 MP separator", v1.getOutletStream());
    mp.setOrientation("horizontal");
    ps.add(mp);
    Pump pump = new Pump("21-PA001 oil export pump", mp.getOilOutStream());
    pump.setOutletPressure(40.0, "bara");
    pump.setIsentropicEfficiency(0.70);
    ps.add(pump);
    Cooler c1 = new Cooler("23-HA001 recompressor suction cooler", mp.getGasOutStream());
    c1.setOutTemperature(273.15 + 30.0);
    ps.add(c1);
    Separator s1 = new Separator("23-VG001 recompressor suction scrubber", c1.getOutletStream());
    s1.setOrientation("vertical");
    ps.add(s1);
    Compressor k1 = new Compressor("23-KA001 recompressor", s1.getGasOutStream());
    k1.setOutletPressure(61.0);
    k1.setIsentropicEfficiency(0.75);
    ps.add(k1);
    Mixer m = new Mixer("export gas mixer");
    m.addStream(k1.getOutletStream());
    m.addStream(hp.getGasOutStream());
    ps.add(m);
    Cooler c2 = new Cooler("27-HA001 export suction cooler", m.getOutletStream());
    c2.setOutTemperature(273.15 + 30.0);
    ps.add(c2);
    Separator s2 = new Separator("27-VG001 export suction scrubber", c2.getOutletStream());
    s2.setOrientation("vertical");
    ps.add(s2);
    Compressor k2 = new Compressor("27-KA001 export compressor", s2.getGasOutStream());
    k2.setOutletPressure(151.0);
    k2.setIsentropicEfficiency(0.75);
    ps.add(k2);
    ps.run();
    return ps;
  }

  /**
   * Indexes list items by unit name.
   *
   * @param items equipment items
   * @return items by name
   */
  private static Map<String, EquipmentListItem> byName(List<EquipmentListItem> items) {
    Map<String, EquipmentListItem> map = new HashMap<String, EquipmentListItem>();
    for (EquipmentListItem item : items) {
      map.put(item.getName(), item);
    }
    return map;
  }

  /** The height build-up adds the TR1965 / NORSOK P-002 levels and internal distances. */
  @Test
  public void testVerticalHeightBuildUp() {
    // small liquid load: four 150 mm level intervals; 0.4 m inlet nozzle; mesh pad and cyclones (0.3D below 0.75 m)
    double cyclones = SeparatorMechanicalDesign.verticalVesselTanTanLength(1.65, 0.001, 0.06, 0.4, true);
    assertEquals(0.15 + 0.6 + 0.5 + 0.4 + (0.75 + 0.15 + 0.75 + 0.6) + 0.3, cyclones, 1e-9);
    // mesh pad only: inlet to pad the larger of 900 mm and 0.45D
    double mesh = SeparatorMechanicalDesign.verticalVesselTanTanLength(2.5, 0.001, 0.06, 0.5, false);
    assertEquals(0.15 + 0.6 + 0.5 + 0.5 + (1.125 + 0.15) + 0.3, mesh, 1e-9);
    // a large liquid flow lengthens the level intervals (30 s of liquid rise each)
    double wet = SeparatorMechanicalDesign.verticalVesselTanTanLength(1.0, 0.02, 0.0, 0.2, true);
    double interval = 30.0 * 0.02 / (Math.PI / 4.0);
    assertEquals(0.15 + 4.0 * interval + 0.5 + 0.2 + (0.75 + 0.15 + 0.75 + 0.6) + 0.3, wet, 1e-9);
  }

  /**
   * Scrubbers of the concept platform get TR1965 heights (3.5 to 5.5 m) instead of 2D, and horizontal separators a
   * liquid level of up to half the cross-section instead of the 20 % liquid area of Fg = 0.8.
   */
  @Test
  public void testConceptPlatformSizedMode() {
    ProcessSystem ps = conceptPlatform();
    EquipmentList list = new EquipmentList(ps).setVesselSizeBasis(VesselSizeBasis.SIZED)
        .setDesignPressureRule(DesignPressureRule.NORSOK_P002);
    Map<String, EquipmentListItem> items = byName(list.getItems());
    for (String name : new String[] {"23-VG001 recompressor suction scrubber", "27-VG001 export suction scrubber"}) {
      EquipmentListItem scrubber = items.get(name);
      assertNotNull(scrubber, name);
      assertTrue(scrubber.getLengthMm() >= 3500.0 && scrubber.getLengthMm() <= 5500.0,
          name + " T/T " + scrubber.getLengthMm());
      boolean built = false;
      for (String remark : scrubber.getRemarks()) {
        built |= remark.contains("TR1965");
      }
      assertTrue(built, "scrubber remark names the height basis");
    }
    EquipmentListItem hp = items.get("20-VA001 HP separator");
    double slenderness = hp.getLengthMm() / hp.getInnerDiameterMm();
    assertTrue(slenderness >= 1.9 && slenderness <= 5.1, "L/D " + slenderness);
    // regression: half-full liquid level gives a 2.4-3.2 m HP separator for 400 t/h (Fg 0.8 gave about 3.6 m)
    assertTrue(hp.getInnerDiameterMm() >= 2400.0 && hp.getInnerDiameterMm() <= 3200.0,
        "HP separator ID " + hp.getInnerDiameterMm());
  }

  /** A design flow factor enlarges vessels and drivers and is written to the basis. */
  @Test
  public void testDesignFlowFactor() {
    ProcessSystem ps = conceptPlatform();
    EquipmentList operating = new EquipmentList(ps).setVesselSizeBasis(VesselSizeBasis.SIZED);
    EquipmentList design = new EquipmentList(ps).setVesselSizeBasis(VesselSizeBasis.SIZED).setDesignFlowFactor(1.2);
    Map<String, EquipmentListItem> a = byName(operating.getItems());
    Map<String, EquipmentListItem> b = byName(design.getItems());
    String scrubber = "27-VG001 export suction scrubber";
    assertTrue(b.get(scrubber).getInnerDiameterMm() > a.get(scrubber).getInnerDiameterMm(), "scrubber ID grows");
    String comp = "27-KA001 export compressor";
    assertEquals(a.get(comp).getPowerKw(), b.get(comp).getPowerKw(), 1e-6, "shaft power is the simulated duty");
    assertTrue(
        b.get(comp).getDriverRatingKw() >= EquipmentList.motorRating(1.2 * 1.1 * b.get(comp).getPowerKw()) - 1e-6);
    assertTrue(design.basis().get("Design flow factor").startsWith("1.20"));
    assertEquals(1.2, design.getDesignFlowFactor(), 1e-12);
    assertThrows(IllegalArgumentException.class, () -> new EquipmentList(ps).setDesignFlowFactor(0.9));
  }
}

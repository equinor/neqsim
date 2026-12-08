package neqsim.process.costestimation.equipmentlist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.costestimation.equipmentlist.EquipmentList.DesignPressureRule;
import neqsim.process.costestimation.equipmentlist.EquipmentList.TagStyle;
import neqsim.process.costestimation.equipmentlist.EquipmentListComparison.Record;
import neqsim.process.costestimation.equipmentlist.EquipmentListItem.Category;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.GasScrubber;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests of the master-equipment-list (MEL) qualification features: plant tag parsing and adoption, NORSOK type codes
 * and tag style, exclusion of model calculation blocks, the NORSOK P-002 design pressure rule and the reconciliation
 * against a reference MEL.
 *
 * @author esol
 */
public class EquipmentListMelQualificationTest {
  /**
   * Returns a wet gas-condensate fluid.
   *
   * @return fluid
   */
  private static SystemInterface fluid() {
    SystemInterface f = new SystemSrkEos(273.15 + 60.0, 70.0);
    f.addComponent("nitrogen", 0.5);
    f.addComponent("CO2", 1.0);
    f.addComponent("methane", 72.0);
    f.addComponent("ethane", 7.0);
    f.addComponent("propane", 4.0);
    f.addComponent("n-butane", 2.0);
    f.addComponent("n-hexane", 2.0);
    f.addComponent("n-octane", 3.0);
    f.addComponent("water", 8.5);
    f.setMixingRule("classic");
    f.setMultiPhaseCheck(true);
    return f;
  }

  /**
   * Builds a plant-tagged process like an operator model: separator, a temperature "setter" heater, scrubber,
   * compressor with aftercooler (named after the compressor), a second compressor modelled twice with the train tag,
   * and an oil pump.
   *
   * @return solved process
   */
  private static ProcessSystem taggedProcess() {
    ProcessSystem p = new ProcessSystem("Plant");
    Stream feed = new Stream("well stream", fluid());
    feed.setFlowRate(120000.0, "kg/hr");
    feed.setPressure(70.0, "bara");
    p.add(feed);
    ThreePhaseSeparator sep = new ThreePhaseSeparator("20-VA001", feed);
    p.add(sep);
    Heater setter = new Heater("20-VA001 TP setter", sep.getGasOutStream());
    setter.setOutTemperature(273.15 + 40.0);
    p.add(setter);
    GasScrubber scrubber = new GasScrubber("23VG001", setter.getOutletStream());
    p.add(scrubber);
    Compressor k1 = new Compressor("25-KA001 export compressor A", scrubber.getGasOutStream());
    k1.setOutletPressure(140.0);
    p.add(k1);
    Cooler after = new Cooler("25-KA001 aftercooler", k1.getOutletStream());
    after.setOutTemperature(273.15 + 35.0);
    p.add(after);
    Compressor k2 = new Compressor("25-KA001 export compressor B", after.getOutletStream());
    k2.setOutletPressure(150.0);
    p.add(k2);
    Pump pump = new Pump("21-PA001", sep.getOilOutStream());
    pump.setOutletPressure(90.0);
    p.add(pump);
    p.run();
    return p;
  }

  /**
   * Returns the item of a unit.
   *
   * @param list list
   * @param name unit name
   * @return item or null
   */
  private static EquipmentListItem item(EquipmentList list, String name) {
    for (EquipmentListItem i : list.getItems()) {
      if (i.getName().equals(name)) {
        return i;
      }
    }
    return null;
  }

  /** Tags written in different register styles have the same key; non-tags are rejected. */
  @Test
  void testTagParsing() {
    EquipmentTag a = EquipmentTag.parse("23-KA01A");
    EquipmentTag b = EquipmentTag.parse("23KA001A");
    assertNotNull(a);
    assertEquals(a.getKey(), b.getKey());
    assertEquals("23", a.getSystem());
    assertEquals("KA", a.getTypeCode());
    assertEquals(1, a.getSequence());
    assertEquals("A", a.getSuffix());
    assertEquals(Category.COMPRESSOR, a.getCategory());
    assertEquals("23|KA|1|", a.getBaseKey());
    assertEquals("20-VA001", EquipmentTag.find("20-VA001 1st stage separator").getText());
    assertNull(EquipmentTag.parse("HP separator"));
    assertNull(EquipmentTag.find("VA03 gas valve 0"));
    assertNull(EquipmentTag.find("HV-15-0403 inlet T"));
    assertNull(EquipmentTag.parse("20-VA001 HP"));
    assertEquals(Category.VESSEL, EquipmentTag.categoryOf("VG"));
    assertEquals(Category.COLUMN, EquipmentTag.categoryOf("VB"));
    assertEquals(Category.AIR_COOLER, EquipmentTag.categoryOf("HC"));
    assertEquals(Category.EXCLUDED, EquipmentTag.categoryOf("KE"));
    assertEquals(Category.EXCLUDED, EquipmentTag.categoryOf("JB"));
    assertTrue(a.isConsistentWith(Category.COMPRESSOR));
    assertFalse(a.isConsistentWith(Category.HEAT_EXCHANGER));
    assertTrue(EquipmentTag.parse("24-VB001").isConsistentWith(Category.VESSEL));
    // type-first register style and installation prefix
    assertEquals("20|VA|1|", EquipmentTag.parse("VA20001").getKey());
    assertEquals("21|HA|9|A", EquipmentTag.parse("HA-21-009A").getKey());
    assertEquals("20|VA|7|", EquipmentTag.find("C-VA-20-007").getKey());
    assertEquals(EquipmentTag.parse("20-VA007").getKey(), EquipmentTag.find("C-VA-20-007").getKey());
    // grouped parallel units in simulator names
    List<EquipmentTag> ab = EquipmentTag.expand("20-VA01A/B");
    assertEquals(2, ab.size());
    assertEquals("20-VA01B", ab.get(1).getText());
    assertEquals(4, EquipmentTag.expand("20-HB05A/D").size());
    assertEquals(3, EquipmentTag.expand("20-PA01_A/B/C").size());
    assertEquals(2, EquipmentTag.expand("C-HA-26-008-C/D").size());
    assertEquals("D", EquipmentTag.expand("C-HA-26-008-C/D").get(1).getSuffix());
    assertEquals(1, EquipmentTag.expand("23-HA04/05").size());
    assertEquals("20-VA01A/B", EquipmentTag.findGroupText("20-VA01A/B inlet separators"));
    assertEquals(0, EquipmentListComparison.tags("platform arrival").size());
    assertEquals(2, EquipmentListComparison.tags("23-KA01A/B").size());
  }

  /** Plant tags in unit names are adopted when they fit; setters are not listed; parallel units get suffixes. */
  @Test
  void testPlantTagAdoptionAndCalculationBlocks() {
    EquipmentList list = new EquipmentList(taggedProcess());
    assertEquals("20-VA001", item(list, "20-VA001").getTag());
    assertEquals("unit name", item(list, "20-VA001").getTagSource());
    assertEquals("VA", item(list, "20-VA001").getTypeCode());
    assertEquals("23VG001", item(list, "23VG001").getTag());
    assertEquals("VG", item(list, "23VG001").getTypeCode());
    assertEquals("21-PA001", item(list, "21-PA001").getTag());
    // two units with the train tag: unique suffixes
    assertEquals("25-KA001A", item(list, "25-KA001 export compressor A").getTag());
    assertEquals("25-KA001B", item(list, "25-KA001 export compressor B").getTag());
    // a cooler named after the compressor keeps a generated tag (type code does not fit)
    EquipmentListItem cooler = item(list, "25-KA001 aftercooler");
    assertEquals("generated", cooler.getTagSource());
    assertEquals("10-E-001", cooler.getTag());
    assertEquals("HA", cooler.getTypeCode());
    // the temperature setter heater is a calculation block
    assertNull(item(list, "20-VA001 TP setter"));
    boolean reported = false;
    for (String s : list.getNotListed()) {
      reported |= s.contains("20-VA001 TP setter") && s.contains("calculation block");
    }
    assertTrue(reported);
    // switching the features off restores the previous behaviour
    EquipmentList plain = new EquipmentList(taggedProcess()).setAdoptPlantTags(false).setNonEquipmentNamePattern(null);
    assertEquals("10-V-001", item(plain, "20-VA001").getTag());
    assertNotNull(item(plain, "20-VA001 TP setter"));
  }

  /** NORSOK tag style writes the Z-DP-002 type code in generated tags. */
  @Test
  void testNorsokTagStyle() {
    EquipmentList list = new EquipmentList(taggedProcess()).setAdoptPlantTags(false).setTagStyle(TagStyle.NORSOK)
        .setAreaNumber("Plant", "20");
    assertEquals("20-VA001", item(list, "20-VA001").getTag());
    assertEquals("20-VG001", item(list, "23VG001").getTag());
    assertEquals("20-KA001", item(list, "25-KA001 export compressor A").getTag());
    assertEquals("20-KA002", item(list, "25-KA001 export compressor B").getTag());
    assertEquals("20-HA001", item(list, "25-KA001 aftercooler").getTag());
    assertEquals("20-PA001", item(list, "21-PA001").getTag());
  }

  /** NORSOK P-002 Table 1 and the shut-in rules for compressors and pumps. */
  @Test
  void testNorsokDesignPressure() {
    assertEquals(13.5, EquipmentList.norsokDesignPressureBarg(10.0), 1e-9);
    assertEquals(55.0, EquipmentList.norsokDesignPressureBarg(50.0), 1e-9);
    assertEquals(87.0, EquipmentList.norsokDesignPressureBarg(80.0), 1e-9); // 8.5 % = 6.8 -> min 7 bar
    assertEquals(160.0, EquipmentList.norsokDesignPressureBarg(150.0), 1e-9); // 12.75 -> max 10 bar
    assertEquals(262.5, EquipmentList.norsokDesignPressureBarg(250.0), 1e-9);
    ProcessSystem p = taggedProcess();
    EquipmentList generic = new EquipmentList(p);
    EquipmentList norsok = new EquipmentList(p).setDesignPressureRule(DesignPressureRule.NORSOK_P002);
    EquipmentListItem sepN = item(norsok, "20-VA001");
    double mop = sepN.getOperatingPressureBarg();
    assertEquals(Math.ceil(EquipmentList.norsokDesignPressureBarg(mop) * 2.0) / 2.0, sepN.getDesignPressureBarg(),
        1e-9);
    EquipmentListItem kN = item(norsok, "25-KA001 export compressor A");
    EquipmentListItem kG = item(generic, "25-KA001 export compressor A");
    double discharge = kN.getOperatingPressureBarg();
    assertTrue(kN.getDesignPressureBarg() > kG.getDesignPressureBarg(),
        "shut-in pressure rule must exceed the discharge-based rule");
    assertTrue(kN.getDesignPressureBarg() > discharge);
    assertTrue(norsok.toJson().contains("NORSOK P-002"));
    // the numeric setter returns to the generic rule
    norsok.setDesignPressureRule(0.10, 2.0, 3.5);
    assertEquals(DesignPressureRule.GENERIC, norsok.getDesignPressureRule());
  }

  /** Reconciliation against a reference MEL in CSV: recall, precision, parallel units and deviations. */
  @Test
  void testComparisonWithReferenceMel() {
    EquipmentList list = new EquipmentList(taggedProcess());
    String csv = "tag,typeCode,description,designPressure_barg\n" + "20-VA01,VA,1st stage separator,80\n"
        + "23-VG001,VG,\"Suction scrubber, 1st stage\",\n" + "25-KA001A,KA,Export compressor A,\n"
        + "25-KA001B,KA,Export compressor B,\n" + "21-PA001A,PA,Oil export pump A,\n"
        + "21-PA001B,PA,Oil export pump B,\n" + "24-VB001,VB,TEG contactor,\n" + "23-CB001,CB,Lube oil filter,\n"
        + "23-JB001,JB,Junction box,\n";
    List<Record> mel = EquipmentListComparison.parseCsv(csv);
    assertEquals(9, mel.size());
    assertEquals("Suction scrubber, 1st stage", mel.get(1).getDescription());
    EquipmentListComparison c = new EquipmentListComparison(EquipmentListComparison.fromEquipmentList(list), mel)
        .setScope(
            EnumSet.of(Category.VESSEL, Category.COLUMN, Category.COMPRESSOR, Category.PUMP, Category.HEAT_EXCHANGER));
    c.compare();
    // in scope: VA, VG, 2 KA, 2 PA, VB = 7; matched: VA, VG, 2 KA, 2 PA (parallel) = 6
    assertEquals(6.0 / 7.0, c.getRecall(), 1e-9);
    // candidates: VA, VG, 2 KA, PA, cooler = 6; matched 5
    assertEquals(5.0 / 6.0, c.getPrecision(), 1e-9);
    assertEquals(1.0, c.getCategoryAgreement(), 1e-9);
    assertEquals(1.0, c.getTypeCodeAgreement(), 1e-9);
    assertEquals(5.0 / 6.0, c.getPlantTagRate(), 1e-9);
    assertEquals(1, c.getUnmatchedReferences().size());
    assertEquals("24-VB001", c.getUnmatchedReferences().get(0).getTag());
    int parallel = 0;
    for (EquipmentListComparison.Match m : c.getMatches()) {
      if (m.getMatchType().equals("parallel unit")) {
        parallel++;
      }
      if (m.getReference().getTag().equals("20-VA01")) {
        Map<String, Object> map = m.toMap();
        assertNotNull(map.get("designPressureDeviation_bar"));
      }
    }
    assertEquals(2, parallel);
    int[] vessels = c.getCategoryCounts().get(Category.VESSEL);
    assertEquals(2, vessels[0]);
    assertEquals(2, vessels[1]);
    assertEquals(2, vessels[2]);
    String json = c.toJson();
    assertTrue(json.contains("\"recall\"") && json.contains("unmatchedReferences"));
  }

  /** As-modelled vessel dimensions are listed and the list does not change the model geometry. */
  @Test
  void testModelledVesselSizeAndNoSideEffect() {
    ProcessSystem p = taggedProcess();
    ThreePhaseSeparator sep = (ThreePhaseSeparator) p.getUnit("20-VA001");
    sep.setInternalDiameter(3.2);
    sep.setSeparatorLength(13.0);
    EquipmentList list = new EquipmentList(p);
    EquipmentListItem item = item(list, "20-VA001");
    assertEquals(3200.0, item.getInnerDiameterMm(), 1e-9);
    assertEquals(13000.0, item.getLengthMm(), 1e-9);
    assertEquals(3.2, sep.getInternalDiameter(), 1e-12);
    assertEquals(13.0, sep.getSeparatorLength(), 1e-12);
    assertTrue(item.getDryWeightTonnes() > 0);
    EquipmentList sized = new EquipmentList(p).setVesselSizeBasis(EquipmentList.VesselSizeBasis.SIZED);
    EquipmentListItem s = item(sized, "20-VA001");
    assertTrue(Math.abs(s.getInnerDiameterMm() - 3200.0) > 1.0, "sizing gives its own diameter");
    // the model keeps its geometry after sizing
    assertEquals(3.2, sep.getInternalDiameter(), 1e-12);
    assertEquals(13.0, sep.getSeparatorLength(), 1e-12);
    // only the diameter set: the length is not the 5.0 m default but the sizing
    GasScrubber scrubber = (GasScrubber) p.getUnit("23VG001");
    scrubber.setInternalDiameter(1.7);
    EquipmentListItem sc = item(new EquipmentList(p), "23VG001");
    assertEquals(1700.0, sc.getInnerDiameterMm(), 1e-9);
    assertTrue(Math.abs(sc.getLengthMm() - 5000.0) > 1.0);
    assertEquals(5.0, scrubber.getSeparatorLength(), 1e-12);
  }

  /** A registered machine modelled as parallel machines and register sub-units (1), (2) are matched. */
  @Test
  void testSuffixVariantAndSubUnits() {
    List<Record> cands = new ArrayList<Record>();
    cands.add(new Record("25-KA001A", "", "export compressor A").setCategory(Category.COMPRESSOR));
    cands.add(new Record("25-KA001B", "", "export compressor B").setCategory(Category.COMPRESSOR));
    cands.add(new Record("30-VG101A", "", "suction scrubber").setCategory(Category.VESSEL));
    List<Record> refs = new ArrayList<Record>();
    refs.add(new Record("25KA001", "KA", "Compressor"));
    refs.add(new Record("30-VG101A(1)", "VG", "Suction scrubber"));
    refs.add(new Record("30-VG101A(2)", "VG", "Suction scrubber"));
    EquipmentListComparison c = new EquipmentListComparison(cands, refs).compare();
    assertEquals(1.0, c.getRecall(), 1e-9);
    assertEquals(1.0, c.getPrecision(), 1e-9);
    int variant = 0;
    for (EquipmentListComparison.Match m : c.getMatches()) {
      if (m.getMatchType().equals("suffix variant")) {
        variant++;
      }
    }
    assertEquals(2, variant);
  }

  /** CSV splitting handles quotes and empty fields. */
  @Test
  void testCsvSplit() {
    List<String> f = EquipmentListComparison.splitCsvLine("a,\"b, c\",,\"d \"\"e\"\"\"");
    List<String> expected = new ArrayList<String>();
    expected.add("a");
    expected.add("b, c");
    expected.add("");
    expected.add("d \"e\"");
    assertEquals(expected, f);
  }
}

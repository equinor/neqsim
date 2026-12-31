package neqsim.thermodynamicoperations.propertygenerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Regression coverage for fixed-format OLGA water table layout and the legacy generator entry points.
 *
 * @author NeqSim
 * @version 1.0
 */
class LegacyOlgaWaterTableTest {
  /**
   * Verifies the ordered writer's 29 header-to-slot mappings and pressure-major rows, including five-value wrapping.
   *
   * @throws IOException if writing fails
   */
  @Test
  void writesFixedHeadingsWithTheirOriginalPropertySlots() throws IOException {
    String[] headings = {"GAS DENSITY (KG/M3)", "LIQUID DENSITY (KG/M3)", "WATER DENSITY (KG/M3)", "DRHOG/DP (S2/M2)",
        "DRHOL/DP (S2/M2)", "DRHOWAT/DP (S2/M2)", "DRHOG/DT (KG/M3-K)", "DRHOL/DT (KG/M3-K)", "DRHOWAT/DT (KG/M3-K)",
        "GAS MASS FRACTION (-)", "WATER VAPOR MASS FRACTION (-)", "GAS VISCOSITY (NS/M2)", "LIQUID VISCOSITY (NS/M2)",
        "WATER VISCOSITY (NS/M2)", "GAS HEAT CAPACITY (J/KG-K)", "LIQUID HEAT CAPACITY (J/KG-K)",
        "WATER HEAT CAPACITY (J/KG-K)", "GAS ENTHALPY (J/KG)", "LIQUID ENTHALPY (J/KG)", "WATER ENTHALPY (J/KG)",
        "GAS THERMAL CONDUCTIVITY (W/M-K)", "LIQUID THERMAL CONDUCTIVITY (W/M-K)", "WATER THERMAL CONDUCTIVITY (W/M-K)",
        "VAPOR-LIQUID SURFACE TENSION (N/M)", "VAPOR-WATER SURFACE TENSION (N/M)", "LIQUID-WATER SURFACE TENSION (N/M)",
        "GAS ENTROPY (J/KG/K)", "LIQUID ENTROPY (J/KG/K)", "WATER ENTROPY (J/KG/K)"};
    int[] slots = {0, 9, 18, 1, 10, 19, 2, 11, 20, 3, 17, 4, 12, 21, 5, 13, 22, 6, 14, 23, 7, 16, 25, 26, 27, 28, 8, 15,
        24};
    double[][][] props = new double[29][2][6];
    for (int k = 0; k < props.length; k++) {
      props[k][0][0] = k + 0.25;
      props[k][0][5] = k + 0.5;
      props[k][1][0] = k + 0.75;
    }

    StringWriter writer = new StringWriter();
    LegacyOlgaWaterTableWriter.writeOrderedProperties(writer, 2, 6, props);
    String[] lines = writer.toString().split("\n", -1);
    assertEquals(29 * 5 + 1, lines.length);
    for (int block = 0; block < headings.length; block++) {
      int firstLine = block * 5;
      int slot = slots[block];
      assertEquals(headings[block], lines[firstLine]);
      assertEquals((slot + 0.25) + "    0.0    0.0    0.0    0.0    ", lines[firstLine + 1]);
      assertEquals((slot + 0.5) + "    ", lines[firstLine + 2]);
      assertEquals((slot + 0.75) + "    0.0    0.0    0.0    0.0    ", lines[firstLine + 3]);
      assertEquals("0.0    ", lines[firstLine + 4]);
    }
    assertEquals("", lines[lines.length - 1]);
  }

  /**
   * Verifies the header and the indexed writer's use of per-generator headings and omission of unnamed slots.
   *
   * @throws IOException if writing fails
   */
  @Test
  void writesHeaderAndOnlyNamedBlocksInSlotOrder() throws IOException {
    StringWriter writer = new StringWriter();
    LegacyOlgaWaterTableWriter.writeHeader(writer, new double[] {1}, new double[] {280, 290}, 0.125,
        new double[] {100000}, new double[] {6.85, 16.85}, new double[] {200000, 300000},
        new double[] {400000, 500000});
    LegacyOlgaWaterTableWriter.writeIndexedProperties(writer, 1, 2, new double[][][] {{{-0.0, 2}}, null, {{7, 8}}}, 3,
        new String[] {"LIQUID TEMPERATURE", null, "WATER TEMPERATURE"}, new String[] {"C", null, "C"}, name -> {
        });
    assertEquals("'WATER-OPTION ENTROPY NONEQ '\n"
        + "1   2    0.125\n100000.0    \n6.85    16.85    \n200000.0    300000.0    \n400000.0    500000.0    \n"
        + "LIQUID TEMPERATURE (C)\n-0.0    2.0    \nWATER TEMPERATURE (C)\n7.0    8.0    \n", writer.toString());
  }

  /**
   * Exercises the three pressure-temperature variants, including the legacy facade and Even's two destination rules.
   *
   * @param directory temporary output directory
   * @throws IOException if reading a table fails
   */
  @Test
  void generatesSmallPressureTemperatureTables(@TempDir Path directory) throws IOException {
    Path argument = directory.resolve("requested.tab");
    Path configured = directory.resolve("configured.tab");

    OLGApropertyTableGeneratorWaterEven even = new OLGApropertyTableGeneratorWaterEven(wetFluid());
    even.setPressureRange(10, 100, 4);
    even.setTemperatureRange(275.15, 332.15, 4);
    even.run();
    even.setFileName(configured.toString());
    even.writeOLGAinpFile(argument.toString());
    assertFalse(Files.exists(argument));
    assertOrderedTable(configured);
    even.writeOLGAinpFile2(argument.toString());
    assertTrue(Files.readString(argument).contains("GAS DENSITY (KG/M3)\n"));

    OLGApropertyTableGeneratorWater water = new OLGApropertyTableGeneratorWater(wetFluid());
    water.setPressureRange(10, 100, 4);
    water.setTemperatureRange(275.15, 332.15, 4);
    water.run();
    Path waterFile = directory.resolve("water.tab");
    water.writeOLGAinpFile(waterFile.toString());
    assertOrderedTable(waterFile);

    Path studentsFile = directory.resolve("students.tab");
    SystemInterface fluid = wetFluid();
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.OLGApropTable(275.15, 332.15, 4, 10, 100, 4, studentsFile.toString(), 1);
    Assertions.assertInstanceOf(OLGApropertyTableGeneratorWaterStudents.class, operations.getOperation());
    assertOrderedTable(studentsFile);
    assertFalse(fluid.getPhase(0).hasComponent("water"));
  }

  /**
   * Exercises the PH facade and verifies the aqueous temperature slot and untouched saturation arrays.
   *
   * @param directory temporary output directory
   */
  @Test
  void generatesSmallPressureEnthalpyGrid(@TempDir Path directory) {
    SystemInterface fluid = wetFluid();
    SystemInterface reference = fluid.clone();
    ThermodynamicOperations flash = new ThermodynamicOperations(reference);
    reference.setPressure(25);
    reference.setTemperature(296.15);
    flash.TPflash();
    reference.init(2);
    double minEnthalpy = reference.getEnthalpy();
    reference.setTemperature(306.15);
    flash.TPflash();
    reference.init(2);
    double maxEnthalpy = reference.getEnthalpy();

    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.OLGApropTablePH(minEnthalpy, maxEnthalpy, 2, 24, 26, 2, directory.resolve("ph.tab").toString(), 0);
    OLGApropertyTableGeneratorWaterStudentsPH generator = Assertions
        .assertInstanceOf(OLGApropertyTableGeneratorWaterStudentsPH.class, operations.getOperation());
    assertTrue(generator.hasWaterValues);
    assertEquals("WATER TEMPERATURE", generator.names[23]);
    assertEquals("C", generator.units[23]);
    assertTrue(generator.props[23][0][0] > 0 && generator.props[23][0][0] < 100);
    assertNull(generator.bubPLOG);
    assertNull(generator.dewPLOG);
  }

  /**
   * Checks that a generated table has its header, 29 columns, and a populated first gas density.
   *
   * @param file generated table
   * @throws IOException if reading fails
   */
  private static void assertOrderedTable(Path file) throws IOException {
    String text = Files.readString(file);
    assertTrue(text.startsWith("'WATER-OPTION ENTROPY NONEQ '\n4   4    "));
    assertEquals(29, text.lines().filter(line -> line.endsWith(")")).count());
    double firstGasDensity = Double.parseDouble(text.lines().skip(7).findFirst().orElseThrow().trim().split(" +")[0]);
    assertTrue(Double.isFinite(firstGasDensity) && firstGasDensity > 0);
  }

  /**
   * Builds a wet condensate with free water over the small test grids.
   *
   * @return unflashed test fluid
   */
  private static SystemInterface wetFluid() {
    SystemInterface fluid = new SystemSrkCPAstatoil(298.15, 40);
    fluid.addComponent("methane", 0.70);
    fluid.addComponent("ethane", 0.03);
    fluid.addComponent("propane", 0.03);
    fluid.addComponent("n-butane", 0.02);
    fluid.addComponent("nC10", 0.22);
    fluid.addComponent("water", 0.05);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }
}

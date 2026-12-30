package neqsim.pvtsimulation.reservoirproperties.relpermeability;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * Tests for relative permeability table generation.
 */
class RelativePermeabilityGeneratorTest {

  // ========== COREY MODEL TESTS ==========

  @Test
  void testCoreyLinearExponent() {
    // Corey exponent = 1 should give linear Kr
    double kr = RelativePermeabilityGenerator.coreyCurve(0.5, 1.0);
    assertEquals(0.5, kr, 1e-10);
  }

  @Test
  void testCoreyQuadraticExponent() {
    double kr = RelativePermeabilityGenerator.coreyCurve(0.5, 2.0);
    assertEquals(0.25, kr, 1e-10);
  }

  @Test
  void testCoreyEndpoints() {
    assertEquals(0.0, RelativePermeabilityGenerator.coreyCurve(0.0, 2.0), 1e-10);
    assertEquals(1.0, RelativePermeabilityGenerator.coreyCurve(1.0, 2.0), 1e-10);
  }

  @Test
  void testCoreyClamping() {
    // Negative saturation should be clamped to 0
    assertEquals(0.0, RelativePermeabilityGenerator.coreyCurve(-0.1, 2.0), 1e-10);
    // Saturation > 1 should be clamped to 1
    assertEquals(1.0, RelativePermeabilityGenerator.coreyCurve(1.1, 2.0), 1e-10);
  }

  // ========== LET MODEL TESTS ==========

  @Test
  void testLetEndpoints() {
    assertEquals(0.0, RelativePermeabilityGenerator.letCurve(0.0, 2.0, 1.0, 2.0), 1e-10);
    assertEquals(1.0, RelativePermeabilityGenerator.letCurve(1.0, 2.0, 1.0, 2.0), 1e-10);
  }

  @Test
  void testLetMidpoint() {
    // L=E=T=1: should give Sn/(Sn + 1-Sn) = Sn
    double kr = RelativePermeabilityGenerator.letCurve(0.5, 1.0, 1.0, 1.0);
    assertEquals(0.5, kr, 1e-10);
  }

  @Test
  void testLetSymmetry() {
    // With L=T and E=1, curve should be symmetric: f(0.5) = 0.5
    double kr = RelativePermeabilityGenerator.letCurve(0.5, 2.0, 1.0, 2.0);
    assertEquals(0.5, kr, 1e-10, "LET with L=T and E=1 should be symmetric");
  }

  @Test
  void testLetMonotonicity() {
    // Kr should increase monotonically
    double prev = 0.0;
    for (int i = 1; i <= 10; i++) {
      double sn = i / 10.0;
      double kr = RelativePermeabilityGenerator.letCurve(sn, 2.5, 1.25, 1.75);
      assertTrue(kr >= prev, "LET Kr should be monotonically increasing at " + sn);
      prev = kr;
    }
  }

  // ========== SWOF TABLE TESTS ==========

  @Test
  void testSWOFCoreySaturationRange() {
    RelativePermeabilityGenerator gen = new RelativePermeabilityGenerator();
    gen.setTableType(RelPermTableType.SWOF);
    gen.setModelFamily(RelPermModelFamily.COREY);
    gen.setSwc(0.15);
    gen.setSorw(0.20);
    gen.setKroMax(1.0);
    gen.setKrwMax(0.25);
    gen.setNo(2.5);
    gen.setNw(1.5);
    gen.setRows(25);

    Map<String, double[]> table = gen.generate();

    assertNotNull(table.get("Sw"));
    assertNotNull(table.get("Krw"));
    assertNotNull(table.get("Krow"));
    assertNotNull(table.get("Pcow"));

    double[] sw = table.get("Sw");
    double[] krw = table.get("Krw");
    double[] krow = table.get("Krow");

    assertEquals(25, sw.length);

    // Saturation range check
    assertEquals(0.15, sw[0], 1e-10, "First Sw should be Swc");
    assertEquals(0.80, sw[24], 1e-10, "Last Sw should be 1-Sorw");

    // Endpoint kr check
    assertEquals(0.0, krw[0], 1e-10, "Krw at Swc should be 0");
    assertEquals(0.25, krw[24], 1e-10, "Krw at 1-Sorw should be KrwMax");
    assertEquals(1.0, krow[0], 1e-10, "Krow at Swc should be KroMax");
    assertEquals(0.0, krow[24], 1e-10, "Krow at 1-Sorw should be 0");
  }

  @Test
  void testSWOFCoreyMonotonicity() {
    RelativePermeabilityGenerator gen = new RelativePermeabilityGenerator();
    gen.setTableType(RelPermTableType.SWOF);
    gen.setModelFamily(RelPermModelFamily.COREY);
    gen.setSwc(0.10);
    gen.setSorw(0.15);
    gen.setNo(3.0);
    gen.setNw(2.0);
    gen.setRows(50);

    Map<String, double[]> table = gen.generate();
    double[] krw = table.get("Krw");
    double[] krow = table.get("Krow");

    // Krw should increase monotonically
    for (int i = 1; i < krw.length; i++) {
      assertTrue(krw[i] >= krw[i - 1], "Krw should be monotonically increasing at index " + i);
    }

    // Krow should decrease monotonically
    for (int i = 1; i < krow.length; i++) {
      assertTrue(krow[i] <= krow[i - 1], "Krow should be monotonically decreasing at index " + i);
    }
  }

  @Test
  void testSWOFLetTable() {
    RelativePermeabilityGenerator gen = new RelativePermeabilityGenerator();
    gen.setTableType(RelPermTableType.SWOF);
    gen.setModelFamily(RelPermModelFamily.LET);
    gen.setSwc(0.15);
    gen.setSorw(0.20);
    gen.setKroMax(1.0);
    gen.setKrwMax(0.3);
    gen.setLo(2.5);
    gen.setEo(1.25);
    gen.setTo(1.75);
    gen.setLw(1.2);
    gen.setEw(1.5);
    gen.setTw(2.0);
    gen.setRows(30);

    Map<String, double[]> table = gen.generate();

    double[] krw = table.get("Krw");
    double[] krow = table.get("Krow");

    assertEquals(0.0, krw[0], 1e-10);
    assertEquals(0.3, krw[29], 1e-10);
    assertEquals(1.0, krow[0], 1e-10);
    assertEquals(0.0, krow[29], 1e-10);
  }

  // ========== SGOF TABLE TESTS ==========

  @Test
  void testSGOFCoreyTable() {
    RelativePermeabilityGenerator gen = new RelativePermeabilityGenerator();
    gen.setTableType(RelPermTableType.SGOF);
    gen.setModelFamily(RelPermModelFamily.COREY);
    gen.setSwc(0.20);
    gen.setSorg(0.15);
    gen.setKroMax(1.0);
    gen.setKrgMax(0.8);
    gen.setNg(2.0);
    gen.setNog(3.0);
    gen.setRows(20);

    Map<String, double[]> table = gen.generate();

    double[] sg = table.get("Sg");
    double[] krg = table.get("Krg");
    double[] krog = table.get("Krog");

    assertEquals(20, sg.length);
    assertEquals(0.0, sg[0], 1e-10, "First Sg should be 0");
    assertEquals(0.65, sg[19], 1e-2, "Last Sg should be 1-Swc-Sorg");

    assertEquals(0.0, krg[0], 1e-10, "Krg at Sg=0 should be 0");
    assertEquals(0.8, krg[19], 1e-10, "Krg at max Sg should be KrgMax");
    assertEquals(1.0, krog[0], 1e-10, "Krog at Sg=0 should be KroMax");
    assertEquals(0.0, krog[19], 1e-10, "Krog at max Sg should be 0");
  }

  // ========== SOF3 TABLE TESTS ==========

  @Test
  void testSOF3Table() {
    RelativePermeabilityGenerator gen = new RelativePermeabilityGenerator();
    gen.setTableType(RelPermTableType.SOF3);
    gen.setSwc(0.20);
    gen.setSorw(0.15);
    gen.setSorg(0.10);
    gen.setKroMax(1.0);
    gen.setNo(2.0);
    gen.setNog(2.0);
    gen.setRows(15);

    Map<String, double[]> table = gen.generate();

    assertNotNull(table.get("So"));
    assertNotNull(table.get("Krow"));
    assertNotNull(table.get("Krog"));
    assertEquals(15, table.get("So").length);

    // Endpoints
    assertEquals(0.0, table.get("Krow")[0], 1e-10);
    assertEquals(0.0, table.get("Krog")[0], 1e-10);
    assertEquals(1.0, table.get("Krow")[14], 1e-10);
    assertEquals(1.0, table.get("Krog")[14], 1e-10);
  }

  /** Each oil curve starts to rise at its own residual, and the table has a row exactly there. */
  @Test
  void sof3CurvesStartAtTheirOwnResidual() {
    RelativePermeabilityGenerator gen = sof3Generator(0.15, 0.20, 0.10);
    Map<String, double[]> table = gen.generate();
    double[] so = table.get("So");

    assertEquals(11, so.length);
    assertEquals(0.10, so[0], 1e-12, "The table starts at the lower residual");
    assertEquals(0.85, so[10], 1e-12);
    assertAscending(so);
    assertEquals(0.0, table.get("Krow")[0]);
    assertEquals(0.0, table.get("Krog")[0]);
    int residualRow = indexOf(so, 0.20);
    assertEquals(0.0, table.get("Krow")[residualRow]);
    assertTrue(table.get("Krow")[residualRow + 1] > 0.0);
    // By hand: 0.85 * ((0.20 - 0.10) / (1 - 0.15 - 0.10))^2
    assertEquals(0.0151111111, table.get("Krog")[residualRow], 1e-9);

    // The mirrored case gives the same table with the columns exchanged.
    Map<String, double[]> mirrored = sof3Generator(0.15, 0.10, 0.20).generate();
    assertArrayEquals(so, mirrored.get("So"), 0.0);
    assertArrayEquals(table.get("Krog"), mirrored.get("Krow"), 0.0);
    assertArrayEquals(table.get("Krow"), mirrored.get("Krog"), 0.0);
  }

  /** The LET curves follow the same end points as the Corey curves. */
  @Test
  void sof3LetCurvesStartAtTheirOwnResidual() {
    RelativePermeabilityGenerator gen = sof3Generator(0.15, 0.20, 0.10);
    gen.setModelFamily(RelPermModelFamily.LET);
    Map<String, double[]> table = gen.generate();
    int residualRow = indexOf(table.get("So"), 0.20);
    assertEquals(0.0, table.get("Krow")[residualRow]);
    // By hand, Sn = 2/15 and L = T = 2, E = 1: 0.85 * Sn^2 / (Sn^2 + (1 - Sn)^2)
    assertEquals(0.85 * 4.0 / 173.0, table.get("Krog")[residualRow], 1e-12);
  }

  /** Equal residuals keep the evenly spaced table that was right before. */
  @Test
  void sof3EqualResidualsAreEvenlySpaced() {
    Map<String, double[]> table = sof3Generator(0.15, 0.15, 0.15).generate();
    double[] so = table.get("So");
    for (int i = 0; i < so.length; i++) {
      assertEquals(0.15 + 0.07 * i, so[i], 1e-12);
    }
    assertArrayEquals(table.get("Krow"), table.get("Krog"), 0.0);
    assertEquals(0.0, table.get("Krow")[0]);
  }

  /** The So column ascends in the exported deck for close, distant and extreme residuals and few or many rows. */
  @Test
  void sof3SaturationsAscendForAllResiduals() {
    double[] residuals = {0.0, 1.0e-12, 1.0e-6, 0.001, 0.1, 0.1000005, 0.37, 0.8, 0.849, 0.8498};
    for (double sorw : residuals) {
      for (double sorg : residuals) {
        for (int rows : new int[] {3, 4, 11, 200}) {
          RelativePermeabilityGenerator gen = sof3Generator(0.15, sorw, sorg);
          gen.setRows(rows);
          Map<String, double[]> table = gen.generate();
          assertEquals(rows, table.get("So").length);
          assertAscending(table.get("So"));
          assertEquals(0.0, table.get("Krow")[0]);
          assertEquals(0.0, table.get("Krog")[0]);
          for (int i = 1; i < rows; i++) {
            assertTrue(table.get("Krow")[i] >= table.get("Krow")[i - 1]);
            assertTrue(table.get("Krog")[i] >= table.get("Krog")[i - 1]);
          }
        }
      }
    }
  }

  // ========== ECLIPSE KEYWORD EXPORT ==========

  @Test
  void testEclipseKeywordOutput() {
    RelativePermeabilityGenerator gen = new RelativePermeabilityGenerator();
    gen.setTableType(RelPermTableType.SWOF);
    gen.setModelFamily(RelPermModelFamily.COREY);
    gen.setSwc(0.15);
    gen.setSorw(0.20);
    gen.setNo(2.0);
    gen.setNw(2.0);
    gen.setRows(5);

    String eclipseOutput = gen.toEclipseKeyword();

    assertTrue(eclipseOutput.startsWith("SWOF"), "Output should start with keyword");
    assertTrue(eclipseOutput.contains("Sw"), "Should contain Sw column header");
    assertTrue(eclipseOutput.contains("Krw"), "Should contain Krw column header");
    assertTrue(eclipseOutput.contains("Krow"), "Should contain Krow column header");
    assertTrue(eclipseOutput.endsWith("/\n"), "Should end with / terminator");
  }

  // ========== VALIDATION TESTS ==========

  @Test
  void testMinimumRowsValidation() {
    RelativePermeabilityGenerator gen = new RelativePermeabilityGenerator();
    assertThrows(IllegalArgumentException.class, () -> gen.setRows(2));
  }

  @Test
  void testKrValuesInRange() {
    RelativePermeabilityGenerator gen = new RelativePermeabilityGenerator();
    gen.setTableType(RelPermTableType.SWOF);
    gen.setSwc(0.15);
    gen.setSorw(0.20);
    gen.setKroMax(0.8);
    gen.setKrwMax(0.3);
    gen.setNo(3.0);
    gen.setNw(2.5);
    gen.setRows(50);

    Map<String, double[]> table = gen.generate();
    double[] krw = table.get("Krw");
    double[] krow = table.get("Krow");

    for (int i = 0; i < krw.length; i++) {
      assertTrue(krw[i] >= 0.0 && krw[i] <= 0.3 + 1e-10, "Krw should be in [0, KrwMax] at index " + i + ": " + krw[i]);
      assertTrue(krow[i] >= 0.0 && krow[i] <= 0.8 + 1e-10,
          "Krow should be in [0, KroMax] at index " + i + ": " + krow[i]);
    }
  }

  @Test
  void testCriticalWaterSaturation() {
    // When Swcr > Swc, water flow starts later
    RelativePermeabilityGenerator gen = new RelativePermeabilityGenerator();
    gen.setTableType(RelPermTableType.SWOF);
    gen.setSwc(0.10);
    gen.setSwcr(0.20);
    gen.setSorw(0.20);
    gen.setKrwMax(0.5);
    gen.setNw(2.0);
    gen.setNo(2.0);
    gen.setRows(50);

    Map<String, double[]> table = gen.generate();
    double[] sw = table.get("Sw");
    double[] krw = table.get("Krw");

    // Krw should be zero (or near zero) until Sw reaches Swcr
    for (int i = 0; i < sw.length; i++) {
      if (sw[i] < 0.19) {
        assertTrue(krw[i] < 0.02, "Krw should be near zero below Swcr at Sw=" + sw[i] + ": " + krw[i]);
      }
    }
  }

  // ========== GETTER/SETTER TESTS ==========

  @Test
  void testGettersSetters() {
    RelativePermeabilityGenerator gen = new RelativePermeabilityGenerator();

    gen.setSwc(0.15);
    assertEquals(0.15, gen.getSwc(), 1e-10);

    gen.setSorw(0.20);
    assertEquals(0.20, gen.getSorw(), 1e-10);

    gen.setSorg(0.10);
    assertEquals(0.10, gen.getSorg(), 1e-10);

    gen.setSgcr(0.05);
    assertEquals(0.05, gen.getSgcr(), 1e-10);

    gen.setKroMax(0.9);
    assertEquals(0.9, gen.getKroMax(), 1e-10);

    gen.setKrwMax(0.3);
    assertEquals(0.3, gen.getKrwMax(), 1e-10);

    gen.setKrgMax(0.7);
    assertEquals(0.7, gen.getKrgMax(), 1e-10);

    gen.setNo(3.5);
    assertEquals(3.5, gen.getNo(), 1e-10);

    gen.setNw(2.5);
    assertEquals(2.5, gen.getNw(), 1e-10);

    gen.setNg(1.5);
    assertEquals(1.5, gen.getNg(), 1e-10);

    gen.setNog(2.8);
    assertEquals(2.8, gen.getNog(), 1e-10);

    gen.setLo(2.5);
    assertEquals(2.5, gen.getLo(), 1e-10);
    gen.setEo(1.25);
    assertEquals(1.25, gen.getEo(), 1e-10);
    gen.setTo(1.75);
    assertEquals(1.75, gen.getTo(), 1e-10);

    gen.setLw(1.2);
    assertEquals(1.2, gen.getLw(), 1e-10);
    gen.setEw(0.8);
    assertEquals(0.8, gen.getEw(), 1e-10);
    gen.setTw(2.1);
    assertEquals(2.1, gen.getTw(), 1e-10);

    gen.setLg(1.5);
    assertEquals(1.5, gen.getLg(), 1e-10);
    gen.setEg(1.1);
    assertEquals(1.1, gen.getEg(), 1e-10);
    gen.setTg(2.3);
    assertEquals(2.3, gen.getTg(), 1e-10);

    gen.setLog(2.2);
    assertEquals(2.2, gen.getLog(), 1e-10);
    gen.setEog(0.9);
    assertEquals(0.9, gen.getEog(), 1e-10);
    gen.setTog(1.8);
    assertEquals(1.8, gen.getTog(), 1e-10);
  }

  /** A saturation or maximum relative permeability outside 0 to 1 is refused by name and does not change the input. */
  @Test
  void fractionsOutsideZeroToOneAreRefused() {
    RelativePermeabilityGenerator gen = new RelativePermeabilityGenerator();
    gen.setSorw(0.2);
    for (double bad : new double[] {20.0, -0.2, 1.0000001, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertRefused("Swc", () -> gen.setSwc(bad));
      assertRefused("Swcr", () -> gen.setSwcr(bad));
      assertRefused("Sorw", () -> gen.setSorw(bad));
      assertRefused("Sorg", () -> gen.setSorg(bad));
      assertRefused("Sgcr", () -> gen.setSgcr(bad));
      assertRefused("KroMax", () -> gen.setKroMax(bad));
      assertRefused("KrwMax", () -> gen.setKrwMax(bad));
      assertRefused("KrgMax", () -> gen.setKrgMax(bad));
    }
    assertEquals(0.2, gen.getSorw());
  }

  /** Corey exponents and LET parameters must be positive, because zero or less gives no valid curve. */
  @Test
  void curveParametersMustBePositive() {
    RelativePermeabilityGenerator gen = new RelativePermeabilityGenerator();
    for (double bad : new double[] {0.0, -2.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertRefused("no", () -> gen.setNo(bad));
      assertRefused("nw", () -> gen.setNw(bad));
      assertRefused("ng", () -> gen.setNg(bad));
      assertRefused("nog", () -> gen.setNog(bad));
      assertRefused("Lo", () -> gen.setLo(bad));
      assertRefused("Ew", () -> gen.setEw(bad));
      assertRefused("Tog", () -> gen.setTog(bad));
    }
  }

  /** End points that are valid alone but fill the pore volume together are refused for the tables that use them. */
  @Test
  void endPointsWithoutMobileRangeAreRefused() {
    RelativePermeabilityGenerator gen = sof3Generator(0.70, 0.40, 0.10);
    assertNoTable(gen, RelPermTableType.SOF3, "Swc + Sorw");
    assertNoTable(gen, RelPermTableType.SWOF, "Swc + Sorw");
    gen.setTableType(RelPermTableType.SGOF);
    assertAscending(gen.generate().get("Sg")); // Sorw is not used in a gas-oil table

    gen.setSorw(0.10);
    gen.setSorg(0.30); // exactly the whole pore volume
    assertNoTable(gen, RelPermTableType.SOF3, "Swc + Sorg");
    assertNoTable(gen, RelPermTableType.SGOF, "Swc + Sorg + Sgcr");
    assertNoTable(gen, RelPermTableType.SLGOF, "Swc + Sorg + Sgcr");

    gen.setSorg(0.299999); // a range of 1e-6 is too narrow for 11 different rows
    assertNoTable(gen, RelPermTableType.SGOF, "Swc + Sorg + Sgcr");

    gen.setSorg(0.10);
    gen.setSgcr(0.25);
    assertNoTable(gen, RelPermTableType.SGOF, "Swc + Sorg + Sgcr");
  }

  /** The critical water saturation lies between the connate water and the residual oil, and -1 means not set. */
  @Test
  void criticalWaterSaturationIsChecked() {
    RelativePermeabilityGenerator gen = new RelativePermeabilityGenerator();
    gen.setSwc(0.20);
    gen.setSorw(0.20);
    gen.setSwcr(0.10);
    assertNoTable(gen, RelPermTableType.SWOF, "Swcr");
    gen.setSwcr(0.80);
    assertNoTable(gen, RelPermTableType.SWOF, "Swcr + Sorw");
    gen.setSwcr(0.30);
    assertAscending(gen.generate().get("Sw"));
    gen.setSwcr(-1.0);
    assertAscending(gen.generate().get("Sw"));
  }

  /**
   * Make a Corey SOF3 generator with 11 rows, exponents of 2 and a maximum oil relative permeability of 0.85.
   *
   * @param swc connate water saturation
   * @param sorw residual oil saturation to water
   * @param sorg residual oil saturation to gas
   * @return the generator
   */
  private static RelativePermeabilityGenerator sof3Generator(double swc, double sorw, double sorg) {
    RelativePermeabilityGenerator gen = new RelativePermeabilityGenerator();
    gen.setTableType(RelPermTableType.SOF3);
    gen.setSwc(swc);
    gen.setSorw(sorw);
    gen.setSorg(sorg);
    gen.setKroMax(0.85);
    gen.setRows(11);
    return gen;
  }

  /**
   * Check that a setter refuses its value and names the input.
   *
   * @param name expected start of the message
   * @param setter call that must fail
   */
  private static void assertRefused(String name, Executable setter) {
    String message = assertThrows(IllegalArgumentException.class, setter).getMessage();
    assertTrue(message.startsWith(name + " must be"), message);
  }

  /**
   * Check that a table is refused and that the message names the end points.
   *
   * @param gen generator with impossible end points
   * @param type table to generate
   * @param names expected start of the message
   */
  private static void assertNoTable(RelativePermeabilityGenerator gen, RelPermTableType type, String names) {
    gen.setTableType(type);
    String message = assertThrows(IllegalStateException.class, gen::generate).getMessage();
    assertTrue(message.startsWith(names), message);
  }

  /**
   * Check that saturations are still strictly ascending with the eight decimals of an exported deck.
   *
   * @param saturations saturation column
   */
  private static void assertAscending(double[] saturations) {
    for (int i = 1; i < saturations.length; i++) {
      assertTrue(Math.round(saturations[i] * 1.0e8) > Math.round(saturations[i - 1] * 1.0e8),
          "Saturation must ascend at row " + i);
    }
  }

  /**
   * Find the row with a saturation.
   *
   * @param saturations saturation column
   * @param value saturation that must be in the column
   * @return row index
   */
  private static int indexOf(double[] saturations, double value) {
    for (int i = 0; i < saturations.length; i++) {
      if (Math.abs(saturations[i] - value) < 1.0e-12) {
        return i;
      }
    }
    throw new AssertionError("No row at saturation " + value);
  }
}

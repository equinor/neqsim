package neqsim.util.unit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import neqsim.thermo.ThermodynamicConstantsInterface;
import org.junit.jupiter.api.Test;

/**
 * Contracts shared by scale-only and offset-aware unit strategies.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class UnitStrategyContractTest {
  /** Verify standard-volume conversions retain the legacy reference state for both fluid branches. */
  @Test
  void standardVolumeUsesTheLegacyReferenceState() {
    double molPerStandardCubicMetre = 101325.0 / (8.3144621 * 288.15);
    for (double boilingPoint : new double[] {10.0, 100.0}) {
      RateUnit rate = new RateUnit(3600.0, "Sm3/hr", 0.020, 800.0, boilingPoint);
      assertEquals(molPerStandardCubicMetre, rate.getSIvalue(), 1.0e-12);
      assertEquals(3600.0, rate.getValue("Sm3/hr"), 1.0e-12);
    }
    RateUnit gas = new RateUnit(1.0, "Nlitre/sec", 0.020, 800.0, 10.0);
    assertEquals(molPerStandardCubicMetre / 1000.0, gas.getSIvalue(), 1.0e-12);
  }

  /**
   * Verify unit serialization preserves conversions and the legacy constants-interface contract.
   *
   * @throws Exception if serialization or deserialization fails
   */
  @Test
  void serializedUnitsRetainTheLegacyTypeRelationship() throws Exception {
    Unit[] units = {new PressureUnit(0.0, "barg"), new RateUnit(3600.0, "Sm3/hr", 0.020, 800.0, 10.0)};
    for (Unit unit : units) {
      String target = unit instanceof RateUnit ? "Sm3/hr" : "barg";
      ThermodynamicConstantsInterface legacy = (ThermodynamicConstantsInterface) unit;
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
        output.writeObject(legacy);
      }
      try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
        ThermodynamicConstantsInterface restored = (ThermodynamicConstantsInterface) input.readObject();
        assertEquals(unit.getClass(), restored.getClass());
        assertEquals(unit.getSIvalue(), ((Unit) restored).getSIvalue(), 0.0);
        assertEquals(unit.getValue(target), ((Unit) restored).getValue(target), 0.0);
      }
    }
  }

  /** Verify public conversion entry points reject invalid unit names consistently. */
  @Test
  void invalidNamesHaveAnActionableException() {
    PressureUnit pressure = new PressureUnit(1.0, "bara");
    TemperatureUnit temperature = new TemperatureUnit(20.0, "C");
    RateUnit rate = new RateUnit(1.0, "mol/sec", 0.020, 800.0, 100.0);
    for (String invalid : new String[] {null, "", " ", "unsupported"}) {
      assertThrows(IllegalArgumentException.class, () -> pressure.toSIvalue(1.0, invalid));
      assertThrows(IllegalArgumentException.class, () -> pressure.fromSIvalue(1.0, invalid));
      assertThrows(IllegalArgumentException.class, () -> temperature.toSIvalue(1.0, invalid));
      assertThrows(IllegalArgumentException.class, () -> temperature.fromSIvalue(1.0, invalid));
      assertThrows(IllegalArgumentException.class, () -> rate.getConversionFactor(invalid));
      LinearScaleUnit[] scalarUnits = {new LengthUnit(1.0, "m"), new EnergyUnit(1.0, "J"), new PowerUnit(1.0, "W"),
          new TimeUnit(1.0, "s")};
      for (LinearScaleUnit scalar : scalarUnits) {
        assertThrows(IllegalArgumentException.class, () -> scalar.getConversionFactor(invalid));
        assertThrows(IllegalArgumentException.class, () -> scalar.getValue(invalid));
      }
      assertThrows(IllegalArgumentException.class, () -> PressureUnit.convertDifference(0.0, invalid, "Pa"));
      assertThrows(IllegalArgumentException.class, () -> PressureUnit.convertDifference(0.0, "Pa", invalid));
      assertThrows(IllegalArgumentException.class, () -> TemperatureUnit.convertDifference(0.0, invalid, "K"));
      assertThrows(IllegalArgumentException.class, () -> TemperatureUnit.convertDifference(0.0, "K", invalid));
      assertThrows(IllegalArgumentException.class, () -> Units.getSymbol(invalid));
      assertThrows(IllegalArgumentException.class, () -> Units.getSymbolName(invalid));
      assertThrows(IllegalArgumentException.class, () -> Units.setUnit(invalid, "Pa", "Pascal"));
    }
  }

  /** Verify clients cannot corrupt the units accepted by another instance. */
  @Test
  void allowedUnitsAreDefensiveCopies() {
    Unit[] units = {new PressureUnit(1.0, "bara"), new TemperatureUnit(20.0, "C"),
        new RateUnit(1.0, "mol/sec", 0.020, 800.0, 100.0), new LengthUnit(1.0, "m"), new EnergyUnit(1.0, "J"),
        new PowerUnit(1.0, "W"), new TimeUnit(1.0, "s")};
    for (Unit unit : units) {
      String[] names = unit.getAllowedUnits();
      String original = names[0];
      try {
        names[0] = "corrupted";
        assertEquals(original, unit.getAllowedUnits()[0]);
      } finally {
        names[0] = original;
      }
    }
  }

  /** Compare every pressure unit against an independently specified absolute pressure. */
  @Test
  void pressureAliasesShareAnAbsoluteReference() {
    String[] names = {"Pa", "kPa", "MPa", "bara", "bar", "barg", "atm", "psi", "psia", "psig"};
    double[] values = {101325.0, 101.325, 0.101325, 1.01325, 1.01325, 0.0, 1.0, 101325.0 / 6894.757293168,
        101325.0 / 6894.757293168, 0.0};
    for (int source = 0; source < names.length; source++) {
      Unit pressure = new PressureUnit(values[source], names[source]);
      assertEquals(101325.0, pressure.getSIvalue(), 1.0e-6);
      for (int target = 0; target < names.length; target++) {
        assertEquals(values[target], pressure.getValue(names[target]), 1.0e-6, names[source] + " to " + names[target]);
      }
      assertEquals(101325.0, pressure.getSIvalue(), 1.0e-6);
    }
  }

  /** Verify interface dispatch and independent stored values across fluid contexts. */
  @Test
  void strategiesPreserveSourceValues() {
    Unit pressure = new PressureUnit(0.0, "barg");
    Unit temperature = new TemperatureUnit(32.0, "F");
    LinearScaleUnit lightRate = new RateUnit(720.0, "kg/hr", 0.020, 800.0, 100.0);
    LinearScaleUnit heavyRate = new RateUnit(720.0, "kg/hr", 0.040, 900.0, 100.0);
    for (int repeat = 0; repeat < 3; repeat++) {
      assertEquals(1.01325, pressure.getValue("bara"), 1.0e-12);
      assertEquals(273.15, temperature.getSIvalue(), 1.0e-12);
      assertEquals(0.0, temperature.getValue("C"), 1.0e-12);
      assertEquals(10.0, lightRate.getSIvalue(), 1.0e-12);
      assertEquals(5.0, heavyRate.getSIvalue(), 1.0e-12);
      assertEquals(720.0, lightRate.getValue("kg/hr"), 1.0e-12);
      assertEquals(720.0, heavyRate.getValue("kg/hr"), 1.0e-12);
    }
  }

  /** Verify signed differences never acquire an absolute reference offset. */
  @Test
  void differencesUseOnlyTheScale() {
    assertEquals(1.0, PressureUnit.convertDifference(100.0, "kPa", "barg"), 1.0e-12);
    assertEquals(-6894.757293168, PressureUnit.convertDifference(-1.0, "psig", "Pa"), 1.0e-6);
    for (String source : new PressureUnit(0.0, "Pa").getAllowedUnits()) {
      for (String target : new PressureUnit(0.0, "Pa").getAllowedUnits()) {
        assertEquals(0.0, PressureUnit.convertDifference(0.0, source, target), 0.0);
      }
    }
    assertEquals(1.0e-20, PressureUnit.convertDifference(1.0e-20, "barg", "bar"), 1.0e-35);
    assertEquals(10.0, TemperatureUnit.convertDifference(18.0, "F", "C"), 1.0e-12);
    assertEquals(-18.0, TemperatureUnit.convertDifference(-10.0, "K", "R"), 1.0e-12);
    for (String source : new String[] {"K", "C", "F", "R"}) {
      for (String target : new String[] {"K", "C", "F", "R"}) {
        assertEquals(0.0, TemperatureUnit.convertDifference(0.0, source, target), 0.0);
      }
    }
    assertEquals(1.01325, PressureUnit.convert(0.0, "barg", "bar"), 1.0e-12);
    assertEquals(273.15, TemperatureUnit.convert(0.0, "C", "K"), 1.0e-12);
  }

  /** Case aliases work through both constructors and conversion entry points. */
  @Test
  void engineeringUnitCaseAliases() {
    assertEquals(1.0, PressureUnit.convert(100.0, "KPA", "BAR"), 1.0e-12);
    assertEquals(1.0, PressureUnit.convertDifference(1.0, "BARG", "bar"), 1.0e-12);
    assertEquals(1.0e6, PressureUnit.convert(1.0, "MPa", "Pa"), 1.0e-6);
    for (String invalid : new String[] {"mPa", "mpa", "MPA", "Mpa", "mPA"}) {
      assertThrows(IllegalArgumentException.class, () -> PressureUnit.convert(1.0, invalid, "Pa"));
      assertThrows(IllegalArgumentException.class, () -> PressureUnit.convertDifference(1.0, invalid, "Pa"));
    }
    assertEquals(273.15, new TemperatureUnit(0.0, "degC").getValue("k"), 1.0e-12);
    assertEquals(10.0, TemperatureUnit.convertDifference(18.0, "f", "degc"), 1.0e-12);
    assertEquals(3600.0, TimeUnit.convert(1.0, "HR", "s"), 1.0e-12);
    assertEquals(1000.0, LengthUnit.convert(1.0, "KM", "m"), 1.0e-12);
    assertEquals(1609.344, LengthUnit.convert(1.0, "Mile", "m"), 1.0e-12);
    for (String invalid : new String[] {"Mm", "MM", "mM"}) {
      assertThrows(IllegalArgumentException.class, () -> LengthUnit.convert(1.0, invalid, "m"));
    }
    new PressureUnit(1.0, "Pa").validateAllowedUnit("KPA");
    new TemperatureUnit(1.0, "K").validateAllowedUnit("degC");
    new TimeUnit(1.0, "s").validateAllowedUnit("HR");
    new LengthUnit(1.0, "m").validateAllowedUnit("KM");
    assertThrows(IllegalArgumentException.class, () -> new PressureUnit(1.0, "Pa").validateAllowedUnit("mPa"));
    assertThrows(IllegalArgumentException.class, () -> new LengthUnit(1.0, "m").validateAllowedUnit("Mm"));
  }

  /** Identity conversions preserve the exact value without applying temperature offsets. */
  @Test
  void temperatureIdentityPreservesNativeValues() {
    assertEquals(0.1, TemperatureUnit.convert(0.1, "C", "degc"), 0.0);
    assertEquals(-0.0, TemperatureUnit.convert(-0.0, "F", "f"));
    assertThrows(IllegalArgumentException.class, () -> TemperatureUnit.convert(1.0, "invalid", "invalid"));
  }

  /** A limit given in another unit compares exactly: conversions are not rounded twice through the SI unit. */
  @Test
  void conversionsAreRoundedOnce() {
    assertEquals(257.0, PressureUnit.convert(2.57, "bara", "kPa"), 0.0);
    assertEquals(2.57, PressureUnit.convert(257.0, "kPa", "bara"), 0.0);
    double pressure = Math.nextUp(1.38);
    assertEquals(pressure, new PressureUnit(pressure, "barg").getValue("BARG"), 0.0);
    assertEquals(pressure - 1.01325, PressureUnit.convert(pressure, "bara", "barg"), 0.0);
    assertEquals(pressure + 1.01325, PressureUnit.convert(pressure, "barg", "bar"), 0.0);
    assertEquals((35.0 - 32.0) * 5.0 / 9.0, TemperatureUnit.convert(35.0, "F", "C"), 0.0);
    assertEquals(0.1 * 9.0 / 5.0 + 32.0, new TemperatureUnit(0.1, "C").getValue("F"), 0.0);
    assertEquals(0.1, new TemperatureUnit(0.1, "C").getValue("degC"), 0.0);
  }

  /** Verify old public scale methods retain their original, different reference units. */
  @Test
  @SuppressWarnings("deprecation")
  void deprecatedScaleMethodsKeepTheirOriginalUnits() {
    PressureUnit pressure = new PressureUnit(0.0, "Pa");
    assertEquals(1.0e-5, pressure.getConversionFactor("Pa"), 1.0e-16);
    assertEquals(0.0689475729317831, pressure.getConversionFactor("psig"), 1.0e-15);
    assertEquals(1.0, pressure.getConversionFactor("barg"), 1.0e-12);
    TemperatureUnit temperature = new TemperatureUnit(0.0, "C");
    assertEquals(1.0, temperature.getConversionFactor("C"), 1.0e-12);
    assertEquals(5.0 / 9.0, temperature.getConversionFactor("F"), 1.0e-12);
  }

  /** Verify legacy subclasses can still use protected storage and inherited SI readback. */
  @Test
  void legacySubclassRemainsUsableThroughUnit() {
    Unit unit = new LegacyUnit(2.0);
    assertEquals(20.0, unit.getSIvalue(), 1.0e-12);
    assertEquals(2.0, unit.getValue("legacy"), 1.0e-12);
  }

  /**
   * Source-compatibility fixture for third-party extensions of BaseUnit.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  @SuppressWarnings("deprecation")
  private static class LegacyUnit extends BaseUnit {
    /**
     * Construct an extension using the pre-refactor protected fields.
     *
     * @param value source value
     */
    LegacyUnit(double value) {
      super(value, "legacy");
      factor = 10.0;
      SIvalue = invalue * factor;
    }

    /** {@inheritDoc} */
    @Override
    public String[] getAllowedUnits() {
      return new String[] {"legacy"};
    }

    /** {@inheritDoc} */
    @Override
    public String getSIUnit() {
      return "SI";
    }

    /** {@inheritDoc} */
    @Override
    public double getValue(String unit) {
      validateAllowedUnit(unit);
      return getSIvalue() / factor;
    }
  }
}

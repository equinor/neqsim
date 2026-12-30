package neqsim.physicalproperties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.physicalproperties.system.liquidphysicalproperties.LiquidPhysicalProperties;
import neqsim.physicalproperties.system.liquidphysicalproperties.WaterPhysicalProperties;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemEOSCGEos;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks that liquids from GERG-2008 and EOS-CG use the physical property family that fits their composition.
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class ReferenceEquationWaterPropertiesTest extends neqsim.NeqSimTest {
  /**
   * Liquid water states: temperature in K, pressure in bara, viscosity in cP and thermal conductivity in W/(m K). The
   * viscosity and conductivity come from the IAPWS formulations in CoolProp 8.1.0.
   */
  private static final double[][] WATER_REFERENCE = {{280.0, 1.0, 1.43357, 0.57198}, {300.0, 1.0, 0.85374, 0.60950},
      {350.0, 1.0, 0.36847, 0.66487}, {400.0, 10.0, 0.21882, 0.68332}, {300.0, 100.0, 0.85299, 0.61497},
      {450.0, 20.0, 0.15349, 0.67351}, {500.0, 50.0, 0.11853, 0.64170}};

  /**
   * Flashes a fluid and initializes all its properties.
   *
   * @param fluid empty fluid at the wanted temperature and pressure
   * @param names component names
   * @param moles component amounts in mol, in the order of the names
   * @return the same fluid after a TP flash
   */
  private static SystemInterface flash(SystemInterface fluid, String[] names, double... moles) {
    for (int i = 0; i < names.length; i++) {
      fluid.addComponent(names[i], moles[i]);
    }
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  /**
   * Compares the viscosity and thermal conductivity of a pure water liquid with the reference.
   *
   * @param fluid empty reference-equation fluid at the state of the reference
   * @param reference one row of the reference table
   */
  private static void assertWaterMatchesReference(SystemInterface fluid, double[] reference) {
    PhaseInterface water = flash(fluid, new String[] {"water"}, 1.0).getPhase(0);
    String state = fluid.getClass().getSimpleName() + " at " + reference[0] + " K and " + reference[1] + " bara";
    assertEquals(PhaseType.LIQUID, water.getType(), state);
    assertEquals(reference[2], water.getViscosity("cP"), 0.03 * reference[2], state);
    assertEquals(reference[3], water.getThermalConductivity("W/mK"), 0.03 * reference[3], state);
  }

  /** Pure liquid water agrees with the IAPWS viscosity and conductivity for both reference equations. */
  @Test
  void liquidWaterMatchesIapwsTransportProperties() {
    for (double[] reference : WATER_REFERENCE) {
      assertWaterMatchesReference(new SystemGERG2008Eos(reference[0], reference[1]), reference);
      assertWaterMatchesReference(new SystemEOSCGEos(reference[0], reference[1]), reference);
    }
  }

  /** The free water below a gas gets water properties, and the gas keeps gas properties. */
  @Test
  void freeWaterBelowGasUsesAqueousProperties() {
    SystemInterface fluid = flash(new SystemGERG2008Eos(300.0, 50.0), new String[] {"methane", "water"}, 0.5, 0.5);
    assertEquals(2, fluid.getNumberOfPhases());
    PhaseInterface gas = fluid.getPhase(0);
    PhaseInterface water = fluid.getPhase(1);
    assertEquals(PhaseType.GAS, gas.getType());
    assertEquals(0.01227, gas.getViscosity("cP"), 1.0e-4);
    assertTrue(water.getPhysicalProperties() instanceof WaterPhysicalProperties);
    assertEquals(0.855, water.getViscosity("cP"), 0.03 * 0.855);

    // The choice has to survive a clone, because process equipment works on cloned fluids.
    assertEquals(water.getViscosity("cP"), fluid.clone().getPhase(1).getViscosity("cP"), 1.0e-12);
  }

  /**
   * Liquid methane, propane and carbon dioxide keep the oil property family and its viscosity. Pure carbon dioxide uses
   * its reference correlation there; CoolProp 8.2.0 gives 0.0941 cP.
   */
  @Test
  void waterFreeLiquidsKeepTheirProperties() {
    String[] names = {"methane", "propane", "CO2"};
    double[][] states = {{112.0, 1.1, 0.11292}, {300.0, 20.0, 0.08582}, {280.0, 60.0, 0.09408}};
    for (int i = 0; i < names.length; i++) {
      PhaseInterface liquid = flash(new SystemGERG2008Eos(states[i][0], states[i][1]), new String[] {names[i]}, 1.0)
          .getPhase(0);
      assertEquals(PhaseType.LIQUID, liquid.getType(), names[i]);
      assertTrue(liquid.getPhysicalProperties() instanceof LiquidPhysicalProperties, names[i]);
      assertFalse(liquid.getPhysicalProperties() instanceof WaterPhysicalProperties, names[i]);
      assertEquals(states[i][2], liquid.getViscosity("cP"), 2.0e-5, names[i]);
    }
  }

  /** A temporary liquid label on an unsolved cubic phase still gives access to the oil property family. */
  @Test
  void unsolvedCubicLiquidKeepsOilProperties() {
    SystemInterface fluid = new SystemSrkEos(300.0, 10.0);
    fluid.addComponent("water", 0.9);
    fluid.addComponent("n-heptane", 0.1);
    fluid.setMixingRule("classic");
    PhaseInterface liquid = fluid.getPhase(1);
    liquid.setType(PhaseType.LIQUID);
    assertFalse(liquid.getPhysicalProperties() instanceof WaterPhysicalProperties);
  }
}

package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.ResultSet;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemElectrolyteCPAAdvanced;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.util.database.NeqSimDataBase;

/** Independent COMPSALT activity products from ion and solvent reference fugacities. */
class StatoilScaleSaltActivityTest {
  @Test
  void sulfateProductsUseMolalIonAndPureWaterStandards() throws SQLException {
    PhaseInterface phase = brine(false);
    double sulfate = ionActivity(phase, "SO4--");
    checkProduct(phase, "Na2SO4", Math.pow(ionActivity(phase, "Na+"), 2) * sulfate);
    checkProduct(phase, "CaSO4_G", ionActivity(phase, "Ca++") * sulfate * Math.pow(waterActivity(phase), 2));
  }

  @Test
  void hydromagnesiteUsesHydroxideActivityAndThreeSolventWaters() throws SQLException {
    PhaseInterface phase = brine(false);
    double product = Math.pow(ionActivity(phase, "Mg++"), 4) * Math.pow(ionActivity(phase, "CO3--"), 3)
        * Math.pow(ionActivity(phase, "OH-"), 2) * Math.pow(waterActivity(phase), 3);
    checkProduct(phase, "hydromagnesite (3MgCO3-Mg(OH)2-3H2O)", product);
  }

  @Test
  void advancedSubclassRetainsLegacyScaleConvention() throws SQLException {
    PhaseInterface phase = brine(true);
    double legacyProduct = Math.pow(ionActivity(phase, "Na+"), 2) * ionActivity(phase, "SO4--")
        / Math.pow(phase.getComponent("water").getx(), 3);
    checkProduct(phase, "Na2SO4", legacyProduct);
  }

  private static PhaseInterface brine(boolean advanced) {
    SystemInterface fluid = advanced ? new SystemElectrolyteCPAAdvanced(298.15, 10.0)
        : new SystemElectrolyteCPAstatoil(298.15, 10.0);
    fluid.addComponent("water", 55.51);
    fluid.addComponent("Na+", 2.02);
    fluid.addComponent("Cl-", 2.02);
    fluid.addComponent("Ca++", 0.01);
    fluid.addComponent("SO4--", 0.01);
    fluid.addComponent("Mg++", 0.015);
    fluid.addComponent("CO3--", 0.01);
    fluid.addComponent("OH-", 0.01);
    fluid.setMixingRule(10);
    fluid.init(0);
    fluid.init(1, 1);
    return fluid.getPhase(1);
  }

  private static double ionActivity(PhaseInterface phase, String name) {
    ComponentInterface ion = phase.getComponent(name);
    ComponentInterface water = phase.getComponent("water");
    double logReference = phase.getLogInfiniteDiluteFugacity(ion.getComponentNumber(), water.getComponentNumber());
    return ion.getx() * Math.exp(ion.getLogFugacityCoefficient() - logReference) / water.getMolarMass();
  }

  private static double waterActivity(PhaseInterface phase) {
    ComponentInterface water = phase.getComponent("water");
    return water.getx()
        * Math.exp(water.getLogFugacityCoefficient() - phase.getLogPureComponentFugacity(water.getComponentNumber()));
  }

  private static void checkProduct(PhaseInterface phase, String name, double product) throws SQLException {
    try (NeqSimDataBase db = new NeqSimDataBase();
        ResultSet row = db.getResultSet("SELECT * FROM COMPSALT WHERE SaltName='" + name + "'")) {
      assertTrue(row.next(), name);
      ScaleSaltEquilibrium salt = new ScaleSaltEquilibrium(row);
      double ksp = salt.solubilityProduct(phase);
      double actual = salt.saturationRatio(phase, ksp);
      assertTrue(product > 0.0 && Double.isFinite(product));
      assertEquals(Math.log(product / ksp), Math.log(actual), 1e-10, name);
    }
  }
}

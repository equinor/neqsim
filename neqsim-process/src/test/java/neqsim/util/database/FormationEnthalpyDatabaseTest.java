package neqsim.util.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.sql.ResultSet;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.component.ComponentSrk;
import neqsim.thermo.system.SystemPrEos;

/** Reviewed values and provenance must survive both database loading routes. */
class FormationEnthalpyDatabaseTest {
  private void assertFormicAcidFormationReference() {
    SystemPrEos fluid = new SystemPrEos(298.15, 1.0);
    fluid.addComponent("formic acid", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);
    ComponentInterface acid = fluid.getComponent("formic acid");
    assertEquals("NIST-Guthrie-1974-C64186", acid.getFormationEnthalpySource());
    assertTrue(acid.hasIdealGasEnthalpyOfFormation());
    fluid.setUseIdealGasEnthalpyOfFormation(true);
    assertEquals(-378600.0, acid.getHID(298.15, true), 1.0e-8);
    // NIST WebBook, HCOOH(g) from graphite + H2(g) + O2(g). See component_database_guide.md.
    double entropyOfFormation = acid.getIdealGasAbsoluteEntropy() - (5.6 + 130.680 + 205.152);
    double gibbs = acid.getIdealGasGibbsEnergyOfFormation();
    assertEquals(-351000.0, gibbs, 1.0e-8);
    assertEquals(acid.getIdealGasEnthalpyOfFormation() - 298.15 * entropyOfFormation, gibbs, 100.0);
    assertEquals(gibbs, acid.getGibbsEnergyOfFormation(), 1.0e-8);
  }

  private void assertAceticAcidFormationReference() {
    SystemPrEos fluid = new SystemPrEos(298.15, 1.0);
    fluid.addComponent("acetic acid", 1.0);
    fluid.setMixingRule("classic");
    fluid.init(0);
    ComponentInterface acid = fluid.getComponent("acetic acid");
    // Gas monomer, NIST WebBook C64197. The 298.15 K Cp constraint is independent of the enthalpy reference.
    assertEquals(63.44, acid.getCp0(298.15), 1.0e-6);
    assertEquals("NIST-AVG-C64197", acid.getFormationEnthalpySource());
    assertTrue(acid.hasIdealGasEnthalpyOfFormation());
    assertEquals(0.0, acid.getHID(273.15), 1.0e-8);
    fluid.setUseIdealGasEnthalpyOfFormation(true);
    assertEquals(-433000.0, acid.getHID(298.15), 1.0e-8);

    // CH3COOH(g) from 2 C(graphite) + 2 H2 + O2. Round the derived Gibbs estimate to kJ/mol.
    assertEquals(282.84, acid.getIdealGasAbsoluteEntropy(), 1.0e-8);
    double entropyOfFormation = acid.getIdealGasAbsoluteEntropy() - (2 * 5.6 + 2 * 130.680 + 205.152);
    double gibbs = acid.getIdealGasGibbsEnergyOfFormation();
    assertEquals(-375000.0, gibbs, 1.0e-8);
    assertEquals(acid.getIdealGasEnthalpyOfFormation() - 298.15 * entropyOfFormation, gibbs, 500.0);

    // Chao (1986) gas data held out of the fit. See the component database guide for the fitting grid.
    assertEquals(63.74, acid.getCp0(300.0), 0.05);
    assertEquals(93.93, acid.getCp0(500.0), 0.05);
    assertEquals(139.26, acid.getCp0(1000.0), 0.05);
    assertEquals(155.22, acid.getCp0(1400.0), 0.05);
    // Composite Simpson integral of the tabulated Cp from 300 to 1500 K, 100 K spacing, J/mol.
    for (boolean formation : new boolean[] {false, true}) {
      assertEquals(150677.0, acid.getHID(1500.0, formation) - acid.getHID(300.0, formation), 50.0);
    }
  }

  @Test
  void missingGasGibbsEnergyIsDistinctFromAnElementalReference() {
    ComponentInterface unknown = new ComponentSrk("hydrochloric acid", 1.0, 1.0, 0);
    assertTrue(Double.isNaN(unknown.getIdealGasGibbsEnergyOfFormation()));
    for (String gas : new String[] {"hydrogen", "nitrogen", "oxygen", "chlorine", "argon", "neon", "helium"}) {
      assertEquals(0.0, new ComponentSrk(gas, 1.0, 1.0, 0).getIdealGasGibbsEnergyOfFormation(), 0.0, gas);
    }
    assertEquals(-50460.0, new ComponentSrk("methane", 1.0, 1.0, 0).getIdealGasGibbsEnergyOfFormation(), 0.0);
  }

  @Test
  void standardAndExtendedDatabasesAgreeOnReviewedFormationData() throws Exception {
    try {
      for (boolean extended : new boolean[] {false, true}) {
        NeqSimDataBase.useExtendedComponentDatabase(extended);
        assertAceticAcidFormationReference();
        try (NeqSimDataBase database = new NeqSimDataBase();
            ResultSet rows = database.getResultSet("SELECT NAME,ENTHALPYOFFORMATION,FORMATIONENTHALPYSOURCE FROM COMP "
                + "WHERE FORMATIONENTHALPYSOURCE IS NOT NULL AND FORMATIONENTHALPYSOURCE<>''")) {
          int reviewed = 0;
          while (rows.next()) {
            ComponentInterface component = new ComponentSrk(rows.getString("NAME"), 1.0, 1.0, 0);
            assertTrue(component.hasIdealGasEnthalpyOfFormation(), rows.getString("NAME"));
            assertEquals(rows.getDouble("ENTHALPYOFFORMATION"), component.getHID(298.15, true), 1.0e-8);
            assertEquals(rows.getString("FORMATIONENTHALPYSOURCE"), component.getFormationEnthalpySource());
            reviewed++;
          }
          assertEquals(16, reviewed);
        }
        assertFormicAcidFormationReference();
        assertEquals(0.0, new ComponentSrk("helium", 1.0, 1.0, 0).getHID(298.15, true), 1.0e-8);
        assertEquals(-241826.4, new ComponentSrk("water", 1.0, 1.0, 0).getHID(298.15, true), 1.0e-8);
        // Glycerol gas, NIST WebBook citing Bastos et al. (1988); issue #4069.
        assertEquals(-577900.0, new ComponentSrk("glycerol", 1.0, 1.0, 0).getHID(298.15, true), 1.0e-8);
        assertFalse(new ComponentSrk("default", 1.0, 1.0, 0).hasIdealGasEnthalpyOfFormation());
      }
    } finally {
      NeqSimDataBase.useExtendedComponentDatabase(false);
    }
  }
}

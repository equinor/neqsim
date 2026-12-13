package neqsim.thermo.system;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import neqsim.thermo.component.ComponentElectrolyteCPAstatoil;
import neqsim.thermo.mixingrule.ElectrolyteMixingRulesInterface;
import neqsim.thermo.phase.PhaseElectrolyteCPAstatoil;
import neqsim.thermo.phase.PhaseType;
import neqsim.util.database.NeqSimDataBase;

/** Single-liquid parameter selections at 298.15 K. Never changes global mixing parameters. */
public enum StatoilElectrolyteProfile {
  /** Original system parameters. */
  LEGACY,
  /** Binary sodium chloride calibration. */
  NACL_JOINT,
  /** Research fit including potassium chloride in water and MEG. */
  EXPERIMENTAL_JOINT;

  /** A neutral formula-unit feed, not an arbitrary collection of free ions. */
  public enum Salt {
    SODIUM_CHLORIDE, POTASSIUM_CHLORIDE, MAGNESIUM_CHLORIDE
  }

  /**
   * Create a fresh liquid for property evaluation, not for a subsequent flash or mixing-rule reset.
   *
   * @param salt chloride salt
   * @param molality chloride salt moles per kilogram of salt-free solvent
   * @param sulfate magnesium sulfate moles per kilogram of water, only with magnesium chloride
   * @param meg initial salt-free MEG mass fraction, only with potassium chloride
   * @param pressure pressure in bar
   * @return initialized aqueous phase
   */
  public PhaseElectrolyteCPAstatoil liquid(Salt salt, double molality, double sulfate, double meg, double pressure) {
    if (salt == null || !(molality >= 0 && molality <= 6) || !(sulfate >= 0 && sulfate <= 6)
        || !(meg >= 0 && meg <= 0.4) || !(pressure >= 1 && pressure <= 1.01)
        || (sulfate > 0 && salt != Salt.MAGNESIUM_CHLORIDE) || (meg > 0 && salt != Salt.POTASSIUM_CHLORIDE)
        || (this == NACL_JOINT && (salt != Salt.SODIUM_CHLORIDE || pressure != 1.0))) {
      throw new IllegalArgumentException("Unsupported composition or pressure for " + this);
    }
    SystemElectrolyteCPAstatoil system = new SystemElectrolyteCPAstatoil(298.15, pressure, this);
    system.addComponent("water", (1.0 - meg) / 0.018015);
    if (meg > 0) {
      system.addComponent("MEG", meg, "kg/sec");
    }
    if (molality + sulfate > 0) {
      boolean magnesium = salt == Salt.MAGNESIUM_CHLORIDE;
      String cation = magnesium ? "Mg++" : salt == Salt.SODIUM_CHLORIDE ? "Na+" : "K+";
      system.addComponent(cation, molality + sulfate);
      if (molality > 0) {
        system.addComponent("Cl-", magnesium ? 2.0 * molality : molality);
      }
      if (sulfate > 0) {
        system.addComponent("SO4--", sulfate);
      }
    }
    system.setMixingRule(10);
    system.init(0);
    system.setNumberOfPhases(1);
    system.setPhaseType(0, PhaseType.AQUEOUS);
    system.init(1);
    PhaseElectrolyteCPAstatoil phase = (PhaseElectrolyteCPAstatoil) system.getPhase(0);
    if (phase.getType() != PhaseType.AQUEOUS || !(phase.getMolarVolume() > 1 && phase.getMolarVolume() < 5)) {
      throw new IllegalStateException("Expected a single liquid root for " + this);
    }
    return phase;
  }

  private static String key(String a, String b) {
    return a.compareTo(b) < 0 ? a + ":" + b : b + ":" + a;
  }

  /**
   * Configure ion sizes and interactions once when a mixing rule is built.
   *
   * @param phase phase with native interactions already initialized
   */
  public void applyToNewRule(PhaseElectrolyteCPAstatoil phase) {
    Map<String, Double> scales = new HashMap<>();
    Map<String, Double> shifts = new HashMap<>();
    try (NeqSimDataBase db = new NeqSimDataBase()) {
      try (ResultSet rows = db.getResultSet("SELECT NAME,ECPA_DIAMETER_SCALE FROM COMP "
          + "WHERE ECPA_DIAMETER_SCALE IS NOT NULL AND ECPA_DIAMETER_SCALE<>''")) {
        while (rows.next()) {
          double scale = rows.getDouble(2);
          if (!(scale > 0) || !Double.isFinite(scale) || scales.put(rows.getString(1), scale) != null) {
            throw new IllegalStateException("Invalid or duplicate eCPA diameter scale for " + rows.getString(1));
          }
        }
      }
      try (PreparedStatement query = db.getConnection()
          .prepareStatement("SELECT COMP1,COMP2,WIJ_SHIFT FROM INTER_ECPA WHERE PROFILE=?")) {
        query.setString(1, name());
        try (ResultSet rows = query.executeQuery()) {
          while (rows.next()) {
            String pair = key(rows.getString(1), rows.getString(2));
            double shift = rows.getDouble(3);
            if (rows.wasNull() || !Double.isFinite(shift) || shifts.put(pair, shift) != null) {
              throw new IllegalStateException("Invalid or duplicate interaction for " + pair);
            }
          }
        }
      }
    } catch (SQLException ex) {
      throw new IllegalStateException("Cannot read eCPA profile " + this, ex);
    }
    ElectrolyteMixingRulesInterface rule = phase.getElectrolyteMixingRule();
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      ComponentElectrolyteCPAstatoil ion = (ComponentElectrolyteCPAstatoil) phase.getComponent(i);
      String name = ion.getComponentName();
      boolean monovalent = Math.abs(ion.getIonicCharge()) == 1;
      if (monovalent) {
        Double scale = scales.get(name);
        if (scale == null) {
          throw new IllegalStateException("Missing eCPA diameter scale for " + name);
        }
        ion.setDiameterScale(scale);
      }
      for (int j = 0; j < i; j++) {
        double charge = phase.getComponent(j).getIonicCharge();
        if ((charge == 0 && monovalent) || (ion.getIonicCharge() == 0 && Math.abs(charge) == 1)
            || charge * ion.getIonicCharge() < 0) {
          String pair = key(phase.getComponent(j).getComponentName(), name);
          Double shift = shifts.get(pair);
          if (shift == null) {
            throw new IllegalStateException("Missing " + this + " interaction for " + pair);
          }
          rule.setWijParameter(j, i, rule.getWijParameter(j, i) + shift);
        }
      }
    }
  }
}

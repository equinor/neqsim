/*
 * PhysicalPropertyMixingRule.java
 *
 * Created on 2. august 2001, 13:42
 */

package neqsim.physicalproperties.mixingrule;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.util.database.NeqSimDataBase;

/**
 * PhysicalPropertyMixingRule class.
 *
 * @author esol
 * @version $Id: $Id
 */
public class PhysicalPropertyMixingRule
    implements PhysicalPropertyMixingRuleInterface, ThermodynamicConstantsInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(PhysicalPropertyMixingRule.class);

  public double[][] Gij;

  /** Temperature decay coefficients for Gij in 1/K (column GIJVISCT of the INTER table). */
  public double[][] GijDecay;

  /**
   * Constructor for PhysicalPropertyMixingRule.
   */
  public PhysicalPropertyMixingRule() {
  }

  /** {@inheritDoc} */
  @Override
  public PhysicalPropertyMixingRule clone() {
    PhysicalPropertyMixingRule mixRule = null;

    try {
      mixRule = (PhysicalPropertyMixingRule) super.clone();
    } catch (CloneNotSupportedException ex) {
      throw new AssertionError("Clone failed for PhysicalPropertyMixingRule", ex);
    }

    double[][] Gij2 = Gij.clone();
    for (int i = 0; i < Gij2.length; i++) {
      Gij2[i] = Gij2[i].clone();
    }
    mixRule.Gij = Gij2;
    if (GijDecay != null) {
      double[][] decay2 = GijDecay.clone();
      for (int i = 0; i < decay2.length; i++) {
        decay2[i] = decay2[i].clone();
      }
      mixRule.GijDecay = decay2;
    }
    return mixRule;
  }

  /** {@inheritDoc} */
  @Override
  public double getViscosityGij(int i, int j) {
    return Gij[i][j];
  }

  /** {@inheritDoc} */
  @Override
  public double getViscosityGij(int i, int j, double temperature) {
    if (GijDecay == null || GijDecay[i][j] == 0.0) {
      return Gij[i][j];
    }
    return Gij[i][j] * Math.exp(-GijDecay[i][j] * (temperature - 298.15));
  }

  /** {@inheritDoc} */
  @Override
  public void setViscosityGij(double val, int i, int j) {
    Gij[i][j] = val;
  }

  /**
   * getPhysicalPropertyMixingRule.
   *
   * @return a {@link neqsim.physicalproperties.mixingrule.PhysicalPropertyMixingRuleInterface} object
   */
  public PhysicalPropertyMixingRuleInterface getPhysicalPropertyMixingRule() {
    return this;
  }

  /** {@inheritDoc} */
  @Override
  public void initMixingRules(PhaseInterface phase) {
    // logger.info("reading mix Gij viscosity..");
    int size = phase.getNumberOfComponents();
    Gij = new double[size][size];
    GijDecay = new double[size][size];
    if (size < 2) {
      // No distinct component pairs to load.
      return;
    }
    // The batch uses H2 array parameters and expects exact component names.
    if (NeqSimDataBase.usesDefaultThermodynamicDatabase()) {
      if (loadBatch(phase, size)) {
        return;
      }
      // A failed batch may already have written some rows. Retry from empty matrices.
      Gij = new double[size][size];
      GijDecay = new double[size][size];
    }

    // Use the original pairwise lookup for custom databases or if the batch fails.
    for (int l = 0; l < phase.getNumberOfComponents(); l++) {
      if (phase.getComponent(l).isIsTBPfraction() || phase.getComponent(l).getIonicCharge() != 0) {
        continue;
      }
      String component_name = phase.getComponent(l).getComponentName();
      for (int k = l + 1; k < phase.getNumberOfComponents(); k++) {
        if (phase.getComponent(k).getIonicCharge() != 0 || phase.getComponent(k).isIsTBPfraction()) {
          continue;
        } else {
          try (NeqSimDataBase database = new NeqSimDataBase();
              ResultSet dataSet = database.getResultSet("SELECT gijvisc, gijviscT FROM inter WHERE (COMP1='"
                  + component_name + "' AND COMP2='" + phase.getComponent(k).getComponentName() + "') OR (COMP1='"
                  + phase.getComponent(k).getComponentName() + "' AND COMP2='" + component_name + "')")) {
            if (dataSet.next()) {
              Gij[l][k] = Double.parseDouble(dataSet.getString("gijvisc"));
              String decay = dataSet.getString("gijviscT");
              GijDecay[l][k] = decay == null || decay.trim().isEmpty() ? 0.0 : Double.parseDouble(decay);
            } else {
              Gij[l][k] = 0.0;
              GijDecay[l][k] = 0.0;
            }
            Gij[k][l] = Gij[l][k];
            GijDecay[k][l] = GijDecay[l][k];
          } catch (Exception ex) {
            logger.error("err in phys prop.....", ex);
          }
        }
      }
    }
  }

  /**
   * Loads all matching interactions for the current phase in one query.
   *
   * @param phase phase supplying component names and order
   * @param size number of components in the phase
   * @return true if the matrices are ready, false if individual pair queries are needed
   */
  private boolean loadBatch(PhaseInterface phase, int size) {
    Map<String, Integer> indices = new LinkedHashMap<>();
    // Map each eligible component name to its index in the phase.
    for (int i = 0; i < size; i++) {
      ComponentInterface component = phase.getComponent(i);
      if (component.isIsTBPfraction() || component.getIonicCharge() != 0) {
        continue;
      }
      String name = component.getComponentName();
      // The batch needs a unique name for each eligible component.
      if (name == null || indices.containsKey(name)) {
        return false;
      }
      indices.put(name, i);
    }
    if (indices.size() < 2) {
      return true;
    }

    String[] names = indices.keySet().toArray(new String[indices.size()]);
    // Use one bit per pair to spot duplicates with little extra memory.
    BitSet loadedPairs = new BitSet(size * size);
    try (NeqSimDataBase database = new NeqSimDataBase();
        PreparedStatement statement = database.getConnection().prepareStatement(
            "SELECT gijvisc, gijvisct, comp1, comp2 FROM inter WHERE comp1 = ANY(?) AND comp2 = ANY(?)")) {
      statement.setObject(1, names);
      statement.setObject(2, names);
      try (ResultSet rows = statement.executeQuery()) {
        while (rows.next()) {
          Integer comp1Index = indices.get(rows.getString("comp1"));
          Integer comp2Index = indices.get(rows.getString("comp2"));
          // Retry pairwise if a returned name doesn't exactly match a component name in the phase.
          if (comp1Index == null || comp2Index == null) {
            return false;
          }
          if (comp1Index.equals(comp2Index)) {
            continue;
          }
          int pairBitIndex = Math.min(comp1Index, comp2Index) * size + Math.max(comp1Index, comp2Index);
          // If we already loaded this pair in either order, retry the original lookup.
          // Otherwise, use this row's values and mark the pair as seen.
          if (loadedPairs.get(pairBitIndex)) {
            return false;
          }
          double gijVisc = Double.parseDouble(rows.getString("gijvisc"));
          String decayText = rows.getString("gijvisct");
          double decayRate = decayText == null || decayText.trim().isEmpty() ? 0.0 : Double.parseDouble(decayText);
          Gij[comp1Index][comp2Index] = gijVisc;
          Gij[comp2Index][comp1Index] = gijVisc;
          GijDecay[comp1Index][comp2Index] = decayRate;
          GijDecay[comp2Index][comp1Index] = decayRate;
          loadedPairs.set(pairBitIndex);
        }
      }
      return true;
    } catch (SQLException | RuntimeException ex) {
      logger.debug("Could not batch viscosity interactions; retrying individual pair lookups", ex);
      return false;
    }
  }
}

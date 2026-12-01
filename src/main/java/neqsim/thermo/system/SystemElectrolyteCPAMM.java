/*
 * SystemElectrolyteCPAMM.java
 *
 * Thermodynamic system using the Maribo-Mogensen electrolyte CPA model.
 */

package neqsim.thermo.system;

import neqsim.thermo.mixingrule.HVMixingRulesInterface;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM;
import neqsim.thermo.phase.PhaseEos;
import neqsim.thermo.util.constants.IonParametersMM;

/**
 * Electrolyte CPA system (CPA-MM): SRK-CPA with a Debye-Hückel term, a Born term and an ion-water interaction.
 *
 * <p>
 * Use it for chloride brines of Na+, K+, Ca2+ and Mg2+ in equilibrium with gas, oil, MEG or gas hydrate. Without ions
 * it is {@link SystemSrkCPAs}. The guide {@code docs/thermo/electrolyte_cpa_mm.md} gives the equations, the origin of
 * every parameter, the measured deviations and the limits.
 * </p>
 *
 * <p>
 * The ion-water interaction has two forms, see {@link PhaseElectrolyteCPAMM.IonSolventModel}. The form follows the ions
 * of the fluid: the Huron-Vidal form of Olsen et al. (2021, 2023) when every ion has Huron-Vidal parameters, otherwise
 * the short-range form. {@link #setIonSolventModel(PhaseElectrolyteCPAMM.IonSolventModel)} selects one explicitly. Ions
 * other than Na+, K+, Ca2+, Mg2+ and Cl- have short-range parameters that are not checked against data.
 * </p>
 *
 * <p>
 * Measured with NeqSim on 2026-11-29: NaCl activity and osmotic coefficients to 3 mol/kg within 2 to 5 % and 1 to 3 %
 * between 273 and 423 K; 43 of 57 measured CO2 hydrate temperatures in NaCl and mixed chloride brines within 1 K.
 * </p>
 *
 * <p>
 * Not tested with chemical reactions, scale or salt precipitation. MEG, methanol and dissolved gases have no fitted
 * interaction with the ions.
 * </p>
 *
 * <pre>
 * SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(298.15, 50.0);
 * fluid.addComponent("methane", 5.0);
 * fluid.addComponent("water", 55.508);
 * fluid.addComponent("Na+", 1.0);
 * fluid.addComponent("Cl-", 1.0);
 * fluid.setMixingRule(10);
 * fluid.setMultiPhaseCheck(true);
 * new ThermodynamicOperations(fluid).TPflash();
 * </pre>
 *
 * <p>
 * References: Maribo-Mogensen, PhD thesis, Technical University of Denmark (2014); Olsen, Kontogeorgis, Liang and von
 * Solms, Fluid Phase Equilib. 548 (2021) 113167; Olsen, Kontogeorgis, de Hemptinne, Liang and von Solms, Fluid Phase
 * Equilib. 571 (2023) 113804.
 * </p>
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class SystemElectrolyteCPAMM extends SystemSrkCPA {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /**
   * Constructor for SystemElectrolyteCPAMM with default conditions (298.15 K, 1 bar).
   */
  public SystemElectrolyteCPAMM() {
    this(298.15, 1.0);
  }

  /**
   * Constructor for SystemElectrolyteCPAMM.
   *
   * @param T temperature in Kelvin
   * @param P pressure in bar (absolute)
   */
  public SystemElectrolyteCPAMM(double T, double P) {
    super(T, P);
    modelName = "Electrolyte-CPA-MM";
    attractiveTermNumber = 0;

    for (int i = 0; i < numberOfPhases; i++) {
      phaseArray[i] = new PhaseElectrolyteCPAMM();
      phaseArray[i].setTemperature(T);
      phaseArray[i].setPressure(P);
    }

    // Disable volume correction for electrolyte systems by default
    this.useVolumeCorrection(false);
  }

  /**
   * Constructor for SystemElectrolyteCPAMM with specified number of phases.
   *
   * @param T temperature in Kelvin
   * @param P pressure in bar (absolute)
   * @param checkForSolids whether to include solid phase check
   */
  public SystemElectrolyteCPAMM(double T, double P, boolean checkForSolids) {
    this(T, P);
    setNumberOfPhases(2);
    if (checkForSolids) {
      solidPhaseCheck = true;
    }
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public SystemElectrolyteCPAMM clone() {
    SystemElectrolyteCPAMM clonedSystem = null;
    try {
      clonedSystem = (SystemElectrolyteCPAMM) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of SystemElectrolyteCPAMM", ex);
    }
    return clonedSystem;
  }

  /**
   * Enable or disable the Debye-Hückel electrostatic term.
   *
   * @param on true to enable, false to disable
   */
  public void setDebyeHuckelOn(boolean on) {
    for (int i = 0; i < numberOfPhases; i++) {
      if (phaseArray[i] instanceof PhaseElectrolyteCPAMM) {
        ((PhaseElectrolyteCPAMM) phaseArray[i]).setDebyeHuckelOn(on);
      }
    }
  }

  /**
   * Enable or disable the Born solvation term.
   *
   * @param on true to enable, false to disable
   */
  public void setBornOn(boolean on) {
    for (int i = 0; i < numberOfPhases; i++) {
      if (phaseArray[i] instanceof PhaseElectrolyteCPAMM) {
        ((PhaseElectrolyteCPAMM) phaseArray[i]).setBornOn(on);
      }
    }
  }

  /**
   * Get the Debye screening length for the specified phase.
   *
   * @param phaseNumber phase index
   * @return Debye length in meters
   */
  public double getDebyeLength(int phaseNumber) {
    if (phaseArray[phaseNumber] instanceof PhaseElectrolyteCPAMM) {
      return ((PhaseElectrolyteCPAMM) phaseArray[phaseNumber]).getDebyeLength();
    }
    return Double.NaN;
  }

  /**
   * Get the solvent permittivity (dielectric constant) for the specified phase.
   *
   * @param phaseNumber phase index
   * @return solvent permittivity (dimensionless)
   */
  public double getSolventPermittivity(int phaseNumber) {
    if (phaseArray[phaseNumber] instanceof PhaseElectrolyteCPAMM) {
      return ((PhaseElectrolyteCPAMM) phaseArray[phaseNumber]).getSolventPermittivity();
    }
    return Double.NaN;
  }

  /**
   * Get the mixture permittivity including ion effects for the specified phase.
   *
   * @param phaseNumber phase index
   * @return mixture permittivity (dimensionless)
   */
  public double getMixturePermittivity(int phaseNumber) {
    if (phaseArray[phaseNumber] instanceof PhaseElectrolyteCPAMM) {
      return ((PhaseElectrolyteCPAMM) phaseArray[phaseNumber]).getMixturePermittivity();
    }
    return Double.NaN;
  }

  /**
   * Set the dielectric constant mixing rule for all phases.
   *
   * <p>
   * Available mixing rules:
   * </p>
   * <ul>
   * <li>{@code MOLAR_AVERAGE} - Simple molar-weighted average (default)</li>
   * <li>{@code VOLUME_AVERAGE} - Volume-weighted average, better for water-glycol</li>
   * <li>{@code LOOYENGA} - Theoretical basis for polar mixtures</li>
   * <li>{@code OSTER} - Designed for water-alcohol mixtures</li>
   * <li>{@code LICHTENECKER} - Logarithmic mixing rule</li>
   * </ul>
   *
   * @param rule the dielectric mixing rule to use
   */
  public void setDielectricMixingRule(PhaseElectrolyteCPAMM.DielectricMixingRule rule) {
    for (int i = 0; i < numberOfPhases; i++) {
      if (phaseArray[i] instanceof PhaseElectrolyteCPAMM) {
        ((PhaseElectrolyteCPAMM) phaseArray[i]).setDielectricMixingRule(rule);
      }
    }
  }

  /**
   * Set the dielectric constant mixing rule by name for all phases.
   *
   * @param ruleName the name of the mixing rule: "MOLAR_AVERAGE", "VOLUME_AVERAGE", "LOOYENGA", "OSTER", or
   * "LICHTENECKER"
   */
  public void setDielectricMixingRule(String ruleName) {
    PhaseElectrolyteCPAMM.DielectricMixingRule rule = PhaseElectrolyteCPAMM.DielectricMixingRule
        .valueOf(ruleName.toUpperCase());
    setDielectricMixingRule(rule);
  }

  /**
   * Enable or disable the short-range ion-solvent term.
   *
   * @param on true to enable, false to disable
   */
  public void setShortRangeOn(boolean on) {
    for (int i = 0; i < numberOfPhases; i++) {
      if (phaseArray[i] instanceof PhaseElectrolyteCPAMM) {
        ((PhaseElectrolyteCPAMM) phaseArray[i]).setShortRangeOn(on);
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  protected void validateNewDatabaseComponent(String name) {
    super.validateNewDatabaseComponent(name);
    for (int phase = 0; phase < getMaxNumberOfPhases(); phase++) {
      if (getPhase(phase) instanceof PhaseElectrolyteCPAMM) {
        ((PhaseElectrolyteCPAMM) getPhase(phase)).validateNewIonSolventComponent(name);
      }
    }
  }

  /**
   * Selects the form of the ion-solvent interaction for all phases.
   *
   * <p>
   * Without a call to this method the form follows the ions of the fluid: {@code HURON_VIDAL} when every ion has
   * Huron-Vidal parameters (Na+, K+, Ca2+, Mg2+ and Cl-), otherwise {@code SHORT_RANGE}. {@code HURON_VIDAL} places the
   * ion-water interaction in the SRK term through the Huron-Vidal mixing rule, as in published e-CPA; see
   * {@link IonParametersMM.HuronVidalIonData}. A form selected here is kept when components are added later, and can be
   * selected before or after the components are added.
   * </p>
   *
   * @param model the ion-solvent interaction model
   * @throws IllegalStateException if the Huron-Vidal form is selected and an ion of the fluid has no parameters for it
   */
  public void setIonSolventModel(PhaseElectrolyteCPAMM.IonSolventModel model) {
    for (int i = 0; i < phaseArray.length; i++) {
      if (phaseArray[i] instanceof PhaseElectrolyteCPAMM) {
        ((PhaseElectrolyteCPAMM) phaseArray[i]).validateIonSolventModel(model);
      }
    }
    for (int i = 0; i < phaseArray.length; i++) {
      if (phaseArray[i] instanceof PhaseElectrolyteCPAMM) {
        ((PhaseElectrolyteCPAMM) phaseArray[i]).setIonSolventModel(model);
      }
    }
  }

  /**
   * Get the form of the ion-solvent interaction in use.
   *
   * @return the ion-solvent interaction model of the first phase
   */
  public PhaseElectrolyteCPAMM.IonSolventModel getIonSolventModel() {
    return ((PhaseElectrolyteCPAMM) phaseArray[0]).getIonSolventModel();
  }

  /**
   * Initialize Huron-Vidal parameters for ion-solvent interactions.
   *
   * <p>
   * This method sets up the NRTL parameters in the Huron-Vidal mixing rule using the ion-solvent interaction parameters
   * from the Maribo-Mogensen thesis (Table 6.11). Call this method AFTER setting mixing rule 4 or 7 (Huron-Vidal).
   * </p>
   *
   * <p>
   * The ion-solvent interaction energy follows: ΔU_iw(T) = u0 + uT × (T - T_ref) and we need τ(T) = ΔU_iw(T) / T. The
   * HV NRTL uses τ = Dij/T + DijT, so we set: Dij = u0 - uT × T_ref and DijT = uT.
   * </p>
   *
   * @param alphaValue the NRTL non-randomness parameter (typically 0.2 for electrolytes)
   */
  public void initHuronVidalIonParameters(double alphaValue) {
    for (int phaseNum = 0; phaseNum < numberOfPhases; phaseNum++) {
      if (!(phaseArray[phaseNum] instanceof PhaseEos)) {
        continue;
      }
      PhaseEos phase = (PhaseEos) phaseArray[phaseNum];
      if (!(phase.getEosMixingRule() instanceof HVMixingRulesInterface)) {
        continue;
      }
      HVMixingRulesInterface hvRule = (HVMixingRulesInterface) phase.getEosMixingRule();

      int nComp = phase.getNumberOfComponents();
      for (int i = 0; i < nComp; i++) {
        String name_i = phase.getComponent(i).getComponentName();
        int charge_i = (int) Math.round(phase.getComponent(i).getIonicCharge());

        for (int j = 0; j < nComp; j++) {
          String name_j = phase.getComponent(j).getComponentName();
          int charge_j = (int) Math.round(phase.getComponent(j).getIonicCharge());

          // Set ion-solvent parameters (ion i with solvent j)
          if (charge_i != 0 && charge_j == 0) {
            IonParametersMM.IonData ionData = IonParametersMM.getIonData(name_i);
            if (ionData != null) {
              double u0 = IonParametersMM.getU0(name_i, name_j);
              double uT = IonParametersMM.getUT(name_i, name_j);

              // Convert MM parameters to HV NRTL format:
              // MM: ΔU(T) = u0 + uT*(T - T_ref), τ = ΔU/T
              // HV: τ = Dij/T + DijT
              // Matching: Dij = u0 - uT*T_ref, DijT = uT
              double hvDij = u0 - uT * IonParametersMM.T_REF;
              hvRule.setHVDijParameter(i, j, hvDij);
              hvRule.setHVDijTParameter(i, j, uT);
              hvRule.setHValphaParameter(i, j, alphaValue);
              hvRule.setClassicOrHV(i, j, "HV");
            }
          }
          // Set solvent-ion parameters (solvent i with ion j)
          else if (charge_i == 0 && charge_j != 0) {
            IonParametersMM.IonData ionData = IonParametersMM.getIonData(name_j);
            if (ionData != null) {
              double u0 = IonParametersMM.getU0(name_j, name_i);
              double uT = IonParametersMM.getUT(name_j, name_i);

              // Convert MM parameters to HV NRTL format (same conversion)
              double hvDij = u0 - uT * IonParametersMM.T_REF;
              hvRule.setHVDijParameter(i, j, hvDij);
              hvRule.setHVDijTParameter(i, j, uT);
              hvRule.setHValphaParameter(i, j, alphaValue);
              hvRule.setClassicOrHV(i, j, "HV");
            }
          }
        }
      }
    }
  }

  /**
   * Initialize Huron-Vidal parameters with default alpha = 0.2.
   */
  public void initHuronVidalIonParameters() {
    initHuronVidalIonParameters(0.2);
  }
}

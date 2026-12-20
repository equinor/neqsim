/*
 * PhaseElectrolyteCPAstatoil.java
 *
 * Created on 3. juni 2000, 14:38
 */

package neqsim.thermo.phase;

import neqsim.thermo.component.ComponentElectrolyteCPAstatoil;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.mixingrule.EosMixingRuleType;
import neqsim.thermo.mixingrule.MixingRuleTypeInterface;
import neqsim.thermo.system.StatoilElectrolyteProfile;

/**
 * PhaseElectrolyteCPAstatoil class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class PhaseElectrolyteCPAstatoil extends PhaseElectrolyteCPA {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Whether carbonate-system pH is reported on the reaction molality basis. */
  private boolean useMolalCarbonateChemistry;

  /**
   * Constructor for PhaseElectrolyteCPAstatoil.
   */
  public PhaseElectrolyteCPAstatoil() {
    this(StatoilElectrolyteProfile.LEGACY);
  }

  private final StatoilElectrolyteProfile requestedProfile;
  private StatoilElectrolyteProfile activeProfile;

  /**
   * Create a phase for the Statoil system. Standalone phases and derived models retain their own defaults.
   *
   * @param profile explicit calibration or null for selection from the complete species set
   */
  public PhaseElectrolyteCPAstatoil(StatoilElectrolyteProfile profile) {
    requestedProfile = profile;
  }

  /** {@inheritDoc} */
  @Override
  public void setMixingRule(MixingRuleTypeInterface mr) {
    super.setMixingRule(mr);
    if (requestedProfile == StatoilElectrolyteProfile.LEGACY) {
      return;
    }
    refPhase = null;
    if (activeProfile != null) {
      for (int i = 0; i < numberOfComponents; i++) {
        if (componentArray[i].getIonicCharge() != 0) {
          ((ComponentElectrolyteCPAstatoil) componentArray[i]).setDiameterScale(1.0);
        }
      }
      activeProfile = null;
    }
    if (mr != EosMixingRuleType.CLASSIC_TX_CPA || numberOfComponents < 2) {
      return;
    }
    // Select once by species. Never switch the EOS during temperature or composition iterations.
    if (requestedProfile != null) {
      activeProfile = requestedProfile;
    } else if (numberOfComponents == 3 && hasComponent("water") && hasComponent("Na+") && hasComponent("Cl-")) {
      activeProfile = StatoilElectrolyteProfile.NACL_JOINT;
    }
    if (activeProfile != null) {
      electrolyteMixingRule = mixSelect.getElectrolyteMixingRule(this);
      activeProfile.applyToNewRule(this);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void initRefPhases(boolean onlyPure, String name) {
    super.initRefPhases(onlyPure, name);
    if (!onlyPure && activeProfile != null && "water".equals(name)) {
      // Reference phases contain only the ion and water. Inherit the actual solution parameters.
      int water = getComponent(name).getComponentNumber();
      for (int i = 0; i < numberOfComponents; i++) {
        PhaseElectrolyteCPAstatoil reference = (PhaseElectrolyteCPAstatoil) refPhase[i];
        if (reference.getNumberOfComponents() == 2 && componentArray[i].getIonicCharge() != 0) {
          double scale = ((ComponentElectrolyteCPAstatoil) componentArray[i]).getDiameterScale();
          ((ComponentElectrolyteCPAstatoil) reference.getComponent(0)).setDiameterScale(scale);
          reference.electrolyteMixingRule.setWijParameter(0, 1, electrolyteMixingRule.getWijParameter(i, water));
        }
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String name, double moles, double molesInPhase, int compNumber) {
    super.addComponent(name, moles, molesInPhase, compNumber);
    componentArray[compNumber] = new ComponentElectrolyteCPAstatoil(name, moles, molesInPhase, compNumber);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhaseElectrolyteCPAstatoil clone() {
    PhaseElectrolyteCPAstatoil clonedPhase = null;
    try {
      clonedPhase = (PhaseElectrolyteCPAstatoil) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhaseElectrolyteCPAstatoil", ex);
    }
    if (activeProfile != null) {
      // Rebuilding a clone for a different feed must leave the original interaction matrices intact.
      clonedPhase.mixSelect = mixSelect.clone();
      clonedPhase.mixRule = clonedPhase.mixSelect.resetMixingRule(mixingRuleType.getValue(), clonedPhase);
      clonedPhase.electrolyteMixingRule = clonedPhase.mixSelect.getElectrolyteMixingRule(clonedPhase);
      clonedPhase.refPhase = null;
    }
    return clonedPhase;
  }

  /**
   * Set the pH convention selected by the owning electrolyte CPA fluid.
   *
   * @param enabled true to report activity-based pH on the carbonate reaction molality basis
   */
  public void setUseMolalCarbonateChemistry(boolean enabled) {
    useMolalCarbonateChemistry = enabled;
  }

  /** {@inheritDoc} */
  @Override
  public double getpH(String method) {
    if (useMolalCarbonateChemistry && getType() == PhaseType.AQUEOUS && hasComponent("water") && hasComponent("H3O+")
        && ("activity".equalsIgnoreCase(method) || "molality".equalsIgnoreCase(method))) {
      ComponentInterface water = getComponent("water");
      ComponentInterface hydronium = getComponent("H3O+");
      double solventMass = water.getNumberOfMolesInPhase() * water.getMolarMass();
      double molality = hydronium.getNumberOfMolesInPhase() / solventMass;
      double activity = molality * getActivityCoefficient(hydronium.getComponentNumber(), water.getComponentNumber());
      return activity > 0.0 && Double.isFinite(activity) ? -Math.log10(activity) : Double.NaN;
    }
    return super.getpH(method);
  }

  /** {@inheritDoc} */
  @Override
  public double calc_g() {
    double x = 1.9 / 4.0 * getB() / getTotalVolume();
    double g = 1.0 / (1.0 - x);
    // System.out.println("g " + g);
    return g;
  }

  /** {@inheritDoc} */
  @Override
  public double calc_lngV() {
    double x = 1.9 / 4.0 * getB() / getTotalVolume();
    double gv = (x / getTotalVolume()) / (1.0 - x);
    return -gv;
  }

  /** {@inheritDoc} */
  @Override
  public double calc_lngVV() {
    double x = 1.9 / 4.0 * getB() / getTotalVolume();
    double xV = -1.9 / 4.0 * getB() / Math.pow(getTotalVolume(), 2.0);
    double u = 1.0 - x;

    double val = -x / (Math.pow(getTotalVolume(), 2.0) * u) + xV / (getTotalVolume() * u)
        - x / (getTotalVolume() * u * u) * (-1.0) * xV;
    return -val;

    // double gvv
    // =0.225625/Math.pow(1.0-0.475*getB()/getTotalVolume(),2.0)*Math.pow(getB(),2.0)/(Math.pow(getTotalVolume(),4.0))+0.95/(1.0-0.475*getB()/getTotalVolume())*getB()/(Math.pow(getTotalVolume(),3.0));
    // System.out.println("val2 " + gvv);
    // return gvv;
  }

  /** {@inheritDoc} */
  @Override
  public double calc_lngVVV() {
    double gvv = -0.21434375 / Math.pow(1.0 - 0.475 * getB() / getTotalVolume(), 3.0) * Math.pow(getB(), 3.0)
        / (Math.pow(getTotalVolume(), 6.0))
        - 0.135375E1 / Math.pow(1.0 - 0.475 * getB() / getTotalVolume(), 2.0) * Math.pow(getB(), 2.0)
            / (Math.pow(getTotalVolume(), 5.0))
        - 0.285E1 / (1.0 - 0.475 * getB() / getTotalVolume()) * getB() / (Math.pow(getTotalVolume(), 4.0));
    return gvv;
  }
}

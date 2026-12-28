/*
 * PhaseSolid.java
 *
 * Created on 18. august 2001, 12:38
 */

package neqsim.thermo.phase;

import neqsim.thermo.component.ComponentSolid;

/**
 * Abstract PhaseSolid class.
 *
 * @author esol
 * @version $Id: $Id
 */
public abstract class PhaseSolid extends PhaseSrkEos {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Flag to control whether EOS-based properties should be used instead of literature-based values.
   *
   * <p>
   * When true, thermodynamic properties (density, entropy, enthalpy, heat capacities) are calculated using the
   * underlying equation of state (SRK EOS). This is useful for Pedersen's approach where asphaltene is modeled as a
   * heavy liquid phase with EOS-calculable properties.
   * </p>
   *
   * <p>
   * When false (default), solid densities are used (e.g., 1150 kg/m³ for asphaltene), and the residual enthalpy,
   * entropy and heat capacity follow from the solid fugacity coefficient.
   * </p>
   */
  private boolean useEosProperties = false;

  /** Mole fractions at or below this value are placeholders for components that are not in the solid. */
  private static final double MINIMUM_SOLID_FRACTION = 1.0e-15;
  /** Typical asphaltene density in kg/m3, literature 1100 to 1200. */
  private static final double ASPHALTENE_DENSITY = 1150.0;
  /** Typical resin density in kg/m3. */
  private static final double RESIN_DENSITY = 1080.0;

  /**
   * Constructor for PhaseSolid.
   */
  public PhaseSolid() {
    setType(PhaseType.SOLID);
    calcMolarVolume = false;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhaseSolid clone() {
    PhaseSolid clonedPhase = null;
    try {
      clonedPhase = (PhaseSolid) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhaseSolid", ex);
    }

    return clonedPhase;
  }

  /** {@inheritDoc} */
  @Override
  public void init(double totalNumberOfMoles, int numberOfComponents, int initType, PhaseType pt, double beta) {
    try {
      super.init(totalNumberOfMoles, numberOfComponents, initType, pt, beta);
      getDensityTemp();
    } catch (Exception ex) {
      logger.error(ex.getMessage());
    }
    // Set phase type based on composition: ASPHALTENE if > 50% asphaltene, else SOLID
    if (isAsphaltenePhase()) {
      setType(PhaseType.ASPHALTENE);
    } else {
      setType(PhaseType.SOLID);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String name, double moles, double molesInPhase, int compNumber) {
    super.addComponent(name, molesInPhase, compNumber);
    componentArray[compNumber] = new ComponentSolid(name, moles, molesInPhase, compNumber);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * The enthalpy is the ideal gas value plus {@link #getHresTP()}, which contains the heat of vaporization and the heat
   * of fusion. With EOS properties the phase is a heavy liquid and the heat of fusion is subtracted here.
   * </p>
   */
  @Override
  public double getEnthalpy() {
    if (!useEosProperties) {
      return super.getEnthalpy();
    }
    double fusionHeat = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      fusionHeat += getComponent(i).getNumberOfMolesInPhase() * getComponent(i).getHeatOfFusion();
    }
    return super.getEnthalpy() - fusionHeat;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * With EOS properties the phase is a heavy liquid and the heat of fusion is subtracted to match
   * {@link #getEnthalpy()}.
   * </p>
   */
  @Override
  public double getGibbsEnergy() {
    if (!useEosProperties) {
      return super.getGibbsEnergy();
    }
    double fusionHeat = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      fusionHeat += getComponent(i).getNumberOfMolesInPhase() * getComponent(i).getHeatOfFusion();
    }
    return super.getGibbsEnergy() - fusionHeat;
  }

  /**
   * Sum the residual Gibbs energy, enthalpy and heat capacity of the solid components.
   *
   * <p>
   * Each property is a temperature derivative of the solid fugacity coefficient that also decides if the solid forms.
   * At equilibrium the solid and the fluid therefore have the same chemical potential, and the enthalpy step is the
   * heat of fusion or sublimation of that model. Trace fractions that a flash keeps for components outside the solid
   * are left out, because their coefficient is only a large exclusion number.
   * </p>
   *
   * @return residual Gibbs energy in J, residual enthalpy in J and residual heat capacity in J/K of the phase
   */
  private double[] calcSolidResiduals() {
    double gibbs = 0.0;
    double enthalpy = 0.0;
    double heatCapacity = 0.0;
    double t = temperature;
    for (int i = 0; i < numberOfComponents; i++) {
      double fraction = componentArray[i].getx();
      if (!(fraction > MINIMUM_SOLID_FRACTION)) {
        continue;
      }
      double[] logPhi = ((ComponentSolid) componentArray[i]).getLogFugacityTemperatureDerivatives(this);
      gibbs += fraction * R * t * logPhi[0];
      enthalpy -= fraction * R * t * t * logPhi[1];
      heatCapacity -= fraction * R * (2.0 * t * logPhi[1] + t * t * logPhi[2]);
    }
    return new double[] {gibbs * numberOfMolesInPhase, enthalpy * numberOfMolesInPhase,
        heatCapacity * numberOfMolesInPhase};
  }

  /**
   * setSolidRefFluidPhase.
   *
   * @param refPhase a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public void setSolidRefFluidPhase(PhaseInterface refPhase) {
    for (int i = 0; i < numberOfComponents; i++) {
      ((ComponentSolid) componentArray[i]).setSolidRefFluidPhase(refPhase);
    }
  }

  /**
   * Calculate the density and update the molar volume from the additive volumes of the pure solids.
   *
   * @return density in kg/m3, or NaN when a component has no density data
   */
  public double getDensityTemp() {
    double volume = 0.0;
    double mass = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      double fraction = componentArray[i].getx();
      if (!(fraction > MINIMUM_SOLID_FRACTION)) {
        continue;
      }
      double componentMass = fraction * componentArray[i].getMolarMass();
      mass += componentMass;
      volume += componentMass / getSolidComponentDensity(i);
    }
    // NeqSim stores molar volume in 1e-5 m3/mol. A solid has no liquid EOS volume translation.
    molarVolume = volume > 0.0 ? volume * 1.0e5 : Double.NaN;
    return mass / volume;
  }

  /**
   * Return the pure solid density of one component, with literature values for asphaltenes and resins.
   *
   * @param index component index
   * @return density in kg/m3
   */
  private double getSolidComponentDensity(int index) {
    String name = componentArray[index].getComponentName().toLowerCase(java.util.Locale.ROOT);
    if (name.contains("asphaltene")) {
      return ASPHALTENE_DENSITY;
    }
    if (name.contains("resin")) {
      return RESIN_DENSITY;
    }
    return ((ComponentSolid) componentArray[index]).getSolidDensity(getTemperature());
  }

  /**
   * Checks if this solid phase is predominantly asphaltene (more than 50 % of the phase mass).
   *
   * @return true if phase contains majority asphaltene by mass
   */
  public boolean isAsphaltenePhase() {
    return neqsim.thermo.characterization.AsphalteneComponents.isAsphalteneRichByMass(this);
  }

  /**
   * Updates the phase type to ASPHALTENE if this phase is predominantly asphaltene. Call this after flash calculations
   * to properly identify asphaltene-rich solid phases.
   */
  public void updatePhaseTypeForAsphaltene() {
    if (isAsphaltenePhase()) {
      setType(PhaseType.ASPHALTENE);
    }
  }

  /**
   * Check if EOS-based properties are used for this solid phase.
   *
   * @return true if EOS properties are used, false if literature-based values are used
   */
  public boolean isUseEosProperties() {
    return useEosProperties;
  }

  /**
   * Set whether to use EOS-based properties for this solid phase.
   *
   * <p>
   * When enabled, thermodynamic properties (density, entropy, enthalpy, heat capacities) are calculated using the
   * underlying equation of state. This is useful for Pedersen's approach where asphaltene behaves more like a heavy
   * liquid phase.
   * </p>
   *
   * @param useEosProperties true to use EOS properties, false to use literature-based values
   */
  public void setUseEosProperties(boolean useEosProperties) {
    this.useEosProperties = useEosProperties;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Follows from the residual enthalpy and Gibbs energy, S = (H - G) / T, and contains the entropy of vaporization and
   * fusion. When {@link #isUseEosProperties()} is true, EOS-based calculation is used instead.
   * </p>
   */
  @Override
  public double getSresTP() {
    if (useEosProperties) {
      return super.getSresTP();
    }
    double[] residuals = calcSolidResiduals();
    return (residuals[1] - residuals[0]) / temperature;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns the solid residual Gibbs energy from the solid fugacity model, or the underlying EOS value when
   * {@link #isUseEosProperties()} is true.
   * </p>
   */
  @Override
  public double getGresTP() {
    if (useEosProperties) {
      return super.getGresTP();
    }
    return calcSolidResiduals()[0];
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For a freezing component this is the residual enthalpy of the pure liquid minus the heat of fusion. When
   * {@link #isUseEosProperties()} is true, EOS-based calculation is used instead.
   * </p>
   */
  @Override
  public double getHresTP() {
    if (useEosProperties) {
      return super.getHresTP();
    }
    return calcSolidResiduals()[1];
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * The temperature derivative of {@link #getHresTP()}. It is the residual heat capacity of the liquid, corrected with
   * the liquid and solid heat capacities where the component database has them. When {@link #isUseEosProperties()} is
   * true, EOS-based calculation is used instead.
   * </p>
   */
  @Override
  public double getCpres() {
    if (useEosProperties) {
      return super.getCpres();
    }
    return calcSolidResiduals()[2];
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For solids, the residual heat capacity at constant volume is approximated as zero. When
   * {@link #isUseEosProperties()} is true, EOS-based calculation is used instead.
   * </p>
   */
  @Override
  public double getCvres() {
    if (useEosProperties) {
      return super.getCvres();
    }
    return 0.0;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * The temperature derivative of {@link #getEnthalpy()} at constant pressure and composition.
   * </p>
   */
  @Override
  public double getCp() {
    if (useEosProperties) {
      return getCp0() * numberOfMolesInPhase;
    }
    return super.getCp();
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For solids, Cv is approximately equal to Cp since solids are nearly incompressible.
   * </p>
   */
  @Override
  public double getCv() {
    return getCp();
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Speed of sound in solids is typically 1500-4000 m/s for organic solids.
   * </p>
   */
  @Override
  public double getSoundSpeed() {
    double density = getDensity("kg/m3");
    if (density <= 0 || Double.isNaN(density)) {
      density = 1100.0;
    }

    // Bulk modulus for organic solids: typically 2-6 GPa
    double bulkModulus;
    if (isAsphaltenePhase()) {
      bulkModulus = 3.5e9; // Pa (3.5 GPa for asphaltene)
    } else if (getType() == PhaseType.HYDRATE) {
      bulkModulus = 9.0e9; // Pa (9 GPa for gas hydrate, ice-like)
    } else if (getType() == PhaseType.WAX) {
      bulkModulus = 2.5e9; // Pa (2.5 GPa for paraffin wax)
    } else {
      bulkModulus = 3.0e9; // Pa (default for organic solids)
    }

    return Math.sqrt(bulkModulus / density);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For solids, the Joule-Thomson coefficient is typically very small since solids are nearly incompressible. When
   * {@link #isUseEosProperties()} is true, EOS-based calculation is used instead.
   * </p>
   */
  @Override
  public double getJouleThomsonCoefficient() {
    if (useEosProperties) {
      return super.getJouleThomsonCoefficient();
    }
    return 0.0;
  }
}

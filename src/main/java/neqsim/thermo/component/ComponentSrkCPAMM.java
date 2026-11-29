/*
 * ComponentSrkCPAMM.java
 *
 * Component class for the Maribo-Mogensen electrolyte CPA model.
 */

package neqsim.thermo.component;

import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseCPAInterface;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.util.constants.IonParametersMM;

/**
 * Component of the electrolyte CPA model CPA-MM.
 *
 * <p>
 * Adds to {@link ComponentSrkCPAs} the composition derivatives of the Debye-Hückel, Born and short-range terms, and the
 * ion parameters of {@link neqsim.thermo.util.constants.IonParametersMM}.
 * </p>
 *
 * <p>
 * In the short-range form the ion-water energy is linear in temperature, {@code u(T) = u0 + uT (T - 298.15 K)}, and
 * every ion has the SRK parameters of its database critical properties. In the Huron-Vidal form
 * ({@link #setHuronVidalIonSolventModel(boolean)}) an ion has no SRK energy parameter and its co-volume follows from
 * the ion diameter.
 * </p>
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class ComponentSrkCPAMM extends ComponentSrkCPAs {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  // Physical constants
  /** Vacuum permittivity [F/m]. */
  private static final double EPSILON_0 = 8.854187817e-12;
  /** Elementary charge [C]. */
  private static final double E_CHARGE = 1.602176634e-19;
  /** Avogadro's number [1/mol]. */
  private static final double N_A = ThermodynamicConstantsInterface.avagadroNumber;
  /** Boltzmann constant [J/K]. */
  private static final double K_B = ThermodynamicConstantsInterface.R / N_A;
  /** Gas constant [J/(mol·K)]. */
  private static final double R = ThermodynamicConstantsInterface.R;

  /** Ion-solvent interaction parameter at reference temperature [K]. */
  private double u0_iw = 0.0;

  /** Temperature coefficient of ion-solvent interaction [K/K]. */
  private double uT_iw = 0.0;

  /** Born radius [Å]. */
  private double bornRadius = 0.0;

  /** Flag indicating if this component has MM ion parameters. */
  private boolean hasMMParameters = false;

  /** Ion parameters of the Huron-Vidal form of e-CPA; null while the short-range form is used. */
  private IonParametersMM.HuronVidalIonData huronVidalData = null;

  /**
   * Constructor for ComponentSrkCPAMM.
   *
   * @param name Name of component
   * @param moles Total number of moles of component
   * @param molesInPhase Number of moles in phase
   * @param compIndex Index number of component in phase object component array
   * @param phase Phase object
   */
  public ComponentSrkCPAMM(String name, double moles, double molesInPhase, int compIndex, PhaseInterface phase) {
    super(name, moles, molesInPhase, compIndex, phase);
    initMMParameters(name);
  }

  /**
   * Initialize Maribo-Mogensen parameters from the ion database.
   *
   * <p>
   * For ions, the following parameters are set:
   * </p>
   * <ul>
   * <li>Ion-solvent interaction energy ΔU_iw from MM thesis Table 6.11</li>
   * <li>Born radius from empirical correlations</li>
   * <li>Lennard-Jones diameter σ</li>
   * <li>SRK b parameter: b = (α × σ³ + β) following Furst correlation</li>
   * <li>SRK a parameter: set to ~0 for ions (no van der Waals attraction)</li>
   * </ul>
   *
   * @param name component name
   */
  private void initMMParameters(String name) {
    IonParametersMM.IonData ionData = IonParametersMM.getIonData(name);
    if (ionData != null) {
      this.u0_iw = ionData.u0_iw;
      this.uT_iw = ionData.uT_iw;
      this.bornRadius = ionData.getBornRadius();
      this.hasMMParameters = true;

      // Ions hold no association sites and keep their own (non-CPA) attraction and co-volume
      // parameters, which is what cpaon = 0 selects. The amount derivatives of the association
      // term are still included for ions (see dFdN): the term depends on their co-volume through
      // the radial distribution function. Its contribution of about -1.5 to ln(phi) of an ion is
      // nearly independent of molality and cancels against the infinite-dilution reference.
      this.cpaon = 0;

      // Override Lennard-Jones diameter if we have better data
      if (ionData.sigma > 0) {
        this.setLennardJonesMolecularDiameter(ionData.sigma);

        // Calculate ion b parameter from ionic diameter (same approach as Furst)
        // b = α × σ³ + β, using FurstElectrolyteConstants for CPA
        double sigma = ionData.sigma;
        double ionB = (neqsim.thermo.util.constants.FurstElectrolyteConstants.furstParamsCPA[0] * Math.pow(sigma, 3.0)
            + neqsim.thermo.util.constants.FurstElectrolyteConstants.furstParamsCPA[1]) * 1e5;
        this.setb(ionB);

        // Ion a parameter is essentially zero (no van der Waals attraction)
        this.seta(1.0e-35);
      }
    } else if (getIonicCharge() != 0) {
      // For ions without specific parameters, use empirical Born radius
      double sigma = getLennardJonesMolecularDiameter();
      if (sigma > 0) {
        if (getIonicCharge() > 0) {
          this.bornRadius = 0.5 * sigma + 0.1;
        } else {
          this.bornRadius = 0.5 * sigma + 0.85;
        }
      }
    }
  }

  /**
   * Selects the parameters of this component for the ion-water interaction model of the phase.
   *
   * <p>
   * With the Huron-Vidal form an ion takes the diameter, co-volume and Born radius of
   * {@link IonParametersMM.HuronVidalIonData} and has no SRK energy parameter. With the short-range form the parameters
   * of {@link IonParametersMM.IonData} are restored. Neutral components are not changed.
   * </p>
   *
   * @param huronVidal true for the Huron-Vidal form, false for the short-range form
   * @throws IllegalStateException if the Huron-Vidal form is requested for an ion without parameters
   */
  public void setHuronVidalIonSolventModel(boolean huronVidal) {
    if (getIonicCharge() == 0) {
      huronVidalData = null;
      return;
    }
    if (!huronVidal) {
      huronVidalData = null;
      initMMParameters(getComponentName());
      return;
    }
    IonParametersMM.HuronVidalIonData data = IonParametersMM.getHuronVidalIonData(getComponentName());
    if (data == null) {
      throw new IllegalStateException(
          "No Huron-Vidal e-CPA parameters for ion " + getComponentName() + "; use the short-range ion-solvent model");
    }
    huronVidalData = data;
    setLennardJonesMolecularDiameter(data.sigma);
    bornRadius = data.bornRadius;
  }

  /**
   * Get the ion parameters of the Huron-Vidal form.
   *
   * @return the parameters, or null if the short-range form is used or the component is neutral
   */
  public IonParametersMM.HuronVidalIonData getHuronVidalData() {
    return huronVidalData;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * An ion of the Huron-Vidal form has no SRK energy parameter; its attraction to water comes from the mixing rule. A
   * value that is negligible but not zero keeps the square roots and ratios of the classic mixing rule defined.
   * </p>
   */
  @Override
  public double calca() {
    if (huronVidalData != null) {
      return 1.0e-35;
    }
    return super.calca();
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * An ion of the Huron-Vidal form has the co-volume of a sphere of its diameter.
   * </p>
   */
  @Override
  public double calcb() {
    if (huronVidalData != null) {
      return huronVidalData.getCovolume() * 1.0e5;
    }
    return super.calcb();
  }

  /**
   * Stored log fugacity coefficient to avoid exp/log round-trip precision loss. For electrolyte systems, dF/dN can be
   * O(-800) for divalent ions, making Math.exp() underflow to 0 and Math.log(0) return -Infinity. This field stores the
   * raw value directly.
   */
  private double storedLogFugCoeff = 0.0;

  /** {@inheritDoc} */
  @Override
  public double fugcoef(PhaseInterface phase) {
    double temperature = phase.getTemperature();
    double pressure = phase.getPressure();
    storedLogFugCoeff = dFdN(phase, phase.getNumberOfComponents(), temperature, pressure)
        - Math.log(pressure * phase.getMolarVolume() / (ThermodynamicConstantsInterface.R * temperature));
    fugacityCoefficient = Math.exp(storedLogFugCoeff);
    return fugacityCoefficient;
  }

  /** {@inheritDoc} */
  @Override
  public double getLogFugacityCoefficient() {
    return storedLogFugCoeff;
  }

  /** {@inheritDoc} */
  @Override
  public ComponentSrkCPAMM clone() {
    ComponentSrkCPAMM clonedComponent = null;
    try {
      clonedComponent = (ComponentSrkCPAMM) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
    }
    return clonedComponent;
  }

  /**
   * Get the ion-solvent interaction energy at a given temperature.
   *
   * <pre>
   * ΔU_iw(T) = u⁰_iw + uᵀ_iw × (T - 298.15)
   * </pre>
   *
   * @param temperature temperature in Kelvin
   * @return interaction energy in Kelvin
   */
  public double getIonSolventInteractionEnergy(double temperature) {
    return u0_iw + uT_iw * (temperature - IonParametersMM.T_REF);
  }

  /**
   * Get the temperature derivative of ion-solvent interaction energy.
   *
   * @return dΔU_iw/dT in K/K
   */
  public double getIonSolventInteractionEnergydT() {
    return uT_iw;
  }

  /**
   * Get the Born radius.
   *
   * @return Born radius in Ångströms
   */
  public double getBornRadius() {
    return bornRadius;
  }

  /**
   * Get the Born radius in meters.
   *
   * @return Born radius in meters
   */
  public double getBornRadiusMeters() {
    return bornRadius * 1e-10;
  }

  /**
   * Set the Born radius.
   *
   * @param radius Born radius in Ångströms
   */
  public void setBornRadius(double radius) {
    this.bornRadius = radius;
  }

  /**
   * Get the u⁰_iw parameter.
   *
   * @return u⁰_iw in Kelvin
   */
  public double getU0_iw() {
    return u0_iw;
  }

  /**
   * Set the u⁰_iw parameter.
   *
   * @param u0_iw value in Kelvin
   */
  public void setU0_iw(double u0_iw) {
    this.u0_iw = u0_iw;
    this.hasMMParameters = true;
  }

  /**
   * Get the uᵀ_iw parameter.
   *
   * @return uᵀ_iw in K/K
   */
  public double getUT_iw() {
    return uT_iw;
  }

  /**
   * Set the uᵀ_iw parameter.
   *
   * @param uT_iw value in K/K
   */
  public void setUT_iw(double uT_iw) {
    this.uT_iw = uT_iw;
    this.hasMMParameters = true;
  }

  /**
   * Check if this component has Maribo-Mogensen parameters.
   *
   * @return true if MM parameters are available
   */
  public boolean hasMMParameters() {
    return hasMMParameters;
  }

  /**
   * Calculate the Born solvation contribution for this ion.
   *
   * <pre>
   * X_Born,i = z_i² / R_Born,i
   * </pre>
   *
   * @return Born contribution factor [1/Å]
   */
  public double getBornContribution() {
    if (bornRadius <= 0 || getIonicCharge() == 0) {
      return 0.0;
    }
    double z = getIonicCharge();
    return z * z / bornRadius;
  }

  // ==================== Electrolyte Contribution to Component Derivatives ====================

  /**
   * Check if phase is an electrolyte MM phase.
   *
   * @param phase the phase to check
   * @return the MM phase or null
   */
  private PhaseElectrolyteCPAMM getMMPhase(PhaseInterface phase) {
    if (phase instanceof PhaseElectrolyteCPAMM) {
      return (PhaseElectrolyteCPAMM) phase;
    }
    return null;
  }

  /**
   * Debye-Hückel contribution to dF/dN_i.
   *
   * <p>
   * For the Debye-Hückel term: F^DH = -κ³Vτ(κd) / (12πN_A)
   * </p>
   *
   * <p>
   * The derivative follows the fixed-temperature, fixed-total-volume Helmholtz contract used by {@link ComponentEos}.
   * It includes ionic strength, ion-packing dielectric, solvent dielectric and mean-ion-diameter paths.
   * </p>
   *
   * @param phase the phase
   * @param numberOfComponents number of components
   * @param temperature temperature in K
   * @param pressure pressure in bar
   * @return dF^DH/dn_i contribution
   */
  public double dFDebyeHuckeldN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    PhaseElectrolyteCPAMM mmPhase = getMMPhase(phase);
    if (mmPhase == null || !mmPhase.isDebyeHuckelOn()) {
      return 0.0;
    }
    return mmPhase.getDebyeHuckelDerivativeN(getComponentNumber());
  }

  /**
   * Born contribution to dF/dN_i.
   *
   * <p>
   * For the extensive Born term: F^Born = (N_Ae²/8πε₀RT) * (1/ε - 1) * X_Born
   * </p>
   *
   * <p>
   * The complete derivative is: dF^Born/dn_i = (∂F/∂X_Born) × (∂X_Born/∂n_i) + (∂F/∂ε) × (∂ε/∂n_i)
   * </p>
   *
   * @param phase the phase
   * @param numberOfComponents number of components
   * @param temperature temperature in K
   * @param pressure pressure in bar
   * @return dF^Born/dn_i contribution
   */
  public double dFBorndN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    PhaseElectrolyteCPAMM mmPhase = getMMPhase(phase);
    if (mmPhase == null || !mmPhase.isBornOn()) {
      return 0.0;
    }

    double eps = mmPhase.getSolventPermittivity();
    if (eps < 1.0) {
      return 0.0;
    }

    // Term 1: ∂F/∂X_Born × ∂X_Born/∂n_i
    // dX_Born/dn_i = z_i² / R_Born,i for ions, 0 for solvents
    double z = getIonicCharge();
    double dXBorndni = 0.0;
    if (bornRadius > 0 && z != 0) {
      dXBorndni = z * z / (bornRadius * 1e-10); // Convert Å to m
    }
    double FBornXTerm = mmPhase.FBornX() * dXBorndni;

    // Term 2: ∂F/∂ε × ∂ε/∂n_i (dielectric change term)
    // ∂ε/∂n_i is non-zero for solvent components (changing solvent composition)
    double dEpsdni = mmPhase.calcSolventPermittivitydn(this.getComponentNumber(), temperature);
    double FBornDTerm = mmPhase.FBornD() * dEpsdni;

    // Total: both terms contribute for solvents (only FBornD term since dX_Born/dn_i = 0)
    // For ions: FBornX term + FBornD term (if dielectric changes with ion concentration)
    return FBornXTerm + FBornDTerm;
  }

  /**
   * Temperature derivative of Debye-Hückel contribution to dF/dN_i.
   *
   * @param phase the phase
   * @param numberOfComponents number of components
   * @param temperature temperature in K
   * @param pressure pressure in bar
   * @return d²F^DH/(dn_i dT) contribution
   */
  public double dFDebyeHuckeldNdT(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    PhaseElectrolyteCPAMM mmPhase = getMMPhase(phase);
    if (mmPhase == null || !mmPhase.isDebyeHuckelOn()) {
      return 0.0;
    }

    return mmPhase.getDebyeHuckelDerivativeNT(getComponentNumber());
  }

  /**
   * Temperature derivative of Born contribution to dF/dN_i.
   *
   * <p>
   * The full derivative d²F^Born/(dn_i dT) includes temperature derivatives of both the FBornX term and the FBornD
   * term.
   * </p>
   *
   * @param phase the phase
   * @param numberOfComponents number of components
   * @param temperature temperature in K
   * @param pressure pressure in bar
   * @return d²F^Born/(dn_i dT) contribution
   */
  public double dFBorndNdT(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    PhaseElectrolyteCPAMM mmPhase = getMMPhase(phase);
    if (mmPhase == null || !mmPhase.isBornOn()) {
      return 0.0;
    }

    double eps = mmPhase.getSolventPermittivity();
    double epsdT = mmPhase.getSolventPermittivitydT();
    if (eps < 1.0) {
      return 0.0;
    }

    double prefactor = N_A * E_CHARGE * E_CHARGE / (8.0 * Math.PI * EPSILON_0 * R);
    double solventTerm = 1.0 / eps - 1.0;
    double dSolventTermdT = -epsdT / (eps * eps);

    double z = getIonicCharge();
    double dXBorndni = 0.0;
    if (bornRadius > 0 && z != 0) {
      dXBorndni = z * z / (bornRadius * 1e-10);
    }

    // Term 1: d/dT of [FBornX * dX/dn_i]
    // FBornX = prefactor/T * (1/ε - 1)
    // d(FBornX)/dT = -prefactor/T² * (1/ε - 1) + prefactor/T * (-dε/dT/ε²)
    double term1 = -prefactor / (temperature * temperature) * solventTerm * dXBorndni;
    double term2 = prefactor / temperature * dSolventTermdT * dXBorndni;

    // Term 2: d/dT of [FBornD * dε/dn_i]
    // FBornD = -prefactor/T * X_Born / ε²
    // For simplicity, use product rule approximation
    double dEpsdni = mmPhase.calcSolventPermittivitydn(this.getComponentNumber(), temperature);
    double dEpsdnidT = mmPhase.calcSolventPermittivitydndT(this.getComponentNumber(), temperature);
    double bornX = mmPhase.getBornX();
    // d(FBornD)/dT = prefactor/T² * X_Born / ε² - prefactor/T * X_Born * (-2/ε³) * dε/dT
    double dFBornDdT = prefactor / (temperature * temperature) * bornX / (eps * eps)
        + prefactor / temperature * bornX * 2.0 * epsdT / (eps * eps * eps);
    double term3 = dFBornDdT * dEpsdni + mmPhase.FBornD() * dEpsdnidT;

    return term1 + term2 + term3;
  }

  /**
   * Volume derivative of Debye-Hückel contribution to dF/dN_i.
   *
   * @param phase the phase
   * @param numberOfComponents number of components
   * @param temperature temperature in K
   * @param pressure pressure in bar
   * @return d²F^DH/(dn_i dV) contribution in NeqSim's {@code 1e-5 m3} volume coordinate
   */
  public double dFDebyeHuckeldNdV(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    PhaseElectrolyteCPAMM mmPhase = getMMPhase(phase);
    if (mmPhase == null || !mmPhase.isDebyeHuckelOn()) {
      return 0.0;
    }
    return mmPhase.getDebyeHuckelDerivativeNV(getComponentNumber());
  }

  /**
   * Volume derivative of Born contribution to dF/dN_i.
   *
   * @param phase the phase
   * @param numberOfComponents number of components
   * @param temperature temperature in K
   * @param pressure pressure in bar
   * @return d²F^Born/(dn_i dV) contribution
   */
  public double dFBorndNdV(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    // Born term has no direct volume dependence in the MM formulation
    PhaseElectrolyteCPAMM mmPhase = getMMPhase(phase);
    if (mmPhase == null || !mmPhase.isBornOn()) {
    }
    return 0.0;
  }

  /**
   * Composition derivative of Debye-Hückel contribution to dF/dN_i.
   *
   * @param j index of second component
   * @param phase the phase
   * @param numberOfComponents number of components
   * @param temperature temperature in K
   * @param pressure pressure in bar
   * @return d²F^DH/(dn_i dn_j) contribution
   */
  public double dFDebyeHuckeldNdN(int j, PhaseInterface phase, int numberOfComponents, double temperature,
      double pressure) {
    PhaseElectrolyteCPAMM mmPhase = getMMPhase(phase);
    if (mmPhase == null || !mmPhase.isDebyeHuckelOn()) {
      return 0.0;
    }

    return mmPhase.getDebyeHuckelDerivativeNN(getComponentNumber(), j);
  }

  /**
   * Composition derivative of Born contribution to dF/dN_i.
   *
   * <p>
   * d²F^Born/(dn_i dn_j) includes cross derivatives of FBornX and FBornD terms.
   * </p>
   *
   * @param j index of second component
   * @param phase the phase
   * @param numberOfComponents number of components
   * @param temperature temperature in K
   * @param pressure pressure in bar
   * @return d²F^Born/(dn_i dn_j) contribution
   */
  public double dFBorndNdN(int j, PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    PhaseElectrolyteCPAMM mmPhase = getMMPhase(phase);
    if (mmPhase == null || !mmPhase.isBornOn()) {
      return 0.0;
    }

    double eps = mmPhase.getSolventPermittivity();
    if (eps < 1.0) {
      return 0.0;
    }

    // dF/dn_i = FBornX * dXBorn/dn_i + FBornD * dε/dn_i
    // d²F/(dn_i dn_j) includes:
    // 1. FBornDD * dε/dn_i * dε/dn_j (from FBornD depending on ε)
    // 2. FBornDX * dXBorn/dn_i * dε/dn_j (cross term)
    // 3. FBornDX * dε/dn_i * dXBorn/dn_j (cross term)
    // 4. FBornD * d²ε/(dn_i dn_j) (from dε/dn_i depending on n_j)
    // Note: d²XBorn/(dn_i dn_j) = 0 since dXBorn/dn_i = z_i²/r_i is independent of n_j

    double dXBorndni = 0.0;
    double z = getIonicCharge();
    if (bornRadius > 0 && z != 0) {
      dXBorndni = z * z / (bornRadius * 1e-10);
    }

    double dXBorndnj = 0.0;
    ComponentSrkCPAMM compJ = null;
    if (phase.getComponent(j) instanceof ComponentSrkCPAMM) {
      compJ = (ComponentSrkCPAMM) phase.getComponent(j);
      double zj = compJ.getIonicCharge();
      double rj = compJ.getBornRadius();
      if (rj > 0 && zj != 0) {
        dXBorndnj = zj * zj / (rj * 1e-10);
      }
    }

    double dEpsdni = mmPhase.calcSolventPermittivitydn(this.getComponentNumber(), temperature);
    double dEpsdnj = mmPhase.calcSolventPermittivitydn(j, temperature);

    // Second derivative of dielectric (assuming molar average: d²ε/(dn_i dn_j) exists)
    double d2Epsdnidnj = mmPhase.calcSolventPermittivitydndn(this.getComponentNumber(), j, temperature);

    double term1 = mmPhase.FBornDD() * dEpsdni * dEpsdnj;
    double term2 = mmPhase.FBornDX() * dXBorndni * dEpsdnj;
    double term3 = mmPhase.FBornDX() * dEpsdni * dXBorndnj;
    double term4 = mmPhase.FBornD() * d2Epsdnidnj;

    return term1 + term2 + term3 + term4;
  }

  // ==================== Short-Range Ion-Solvent Methods (Furst FSR2 Framework)
  // ====================

  /** Wi = dW/dn_i from the electrolyte mixing rule. */
  private double srWi = 0.0;
  /** WiT = d²W/(dn_i dT) from the electrolyte mixing rule. */
  private double srWiT = 0.0;
  /** epsi = d(eps)/dn_i = packing fraction composition derivative. */
  private double srEpsi = 0.0;
  /** epsiV = d²(eps)/(dn_i dV). */
  private double srEpsiV = 0.0;

  /**
   * Initialize short-range parameters for this component from the electrolyte mixing rule.
   *
   * @param phase the MM phase
   * @param temperature temperature in K
   * @param pressure pressure in bar
   * @param numberOfComponents number of components
   */
  private void initSRParameters(PhaseElectrolyteCPAMM phase, double temperature, double pressure,
      int numberOfComponents) {
    if (!phase.isShortRangeOn()) {
      return;
    }
    srWi = phase.calcWi(getComponentNumber(), temperature, pressure, numberOfComponents);
    srWiT = phase.calcWiT(getComponentNumber(), temperature, pressure, numberOfComponents);

    // epsi = dEps/dn_i = N_A * pi/6 * sigma_i³ / V
    double V = phase.getMolarVolume() * 1e-5 * phase.getNumberOfMolesInPhase();
    if (V > 1e-30) {
      double sigma = getLennardJonesMolecularDiameter() * 1e-10; // m
      srEpsi = N_A * Math.PI / 6.0 * sigma * sigma * sigma / V;
      srEpsiV = -srEpsi / V;
    }
  }

  /**
   * Amount derivative of the packing fraction, {@code dη/dn_i = N_A π σ_i³ / (6 V)}.
   *
   * @param mmPhase the MM phase
   * @return packing-fraction derivative [1/mol], zero for a phase without volume
   */
  private double packingFractionDerivative(PhaseElectrolyteCPAMM mmPhase) {
    double volume = mmPhase.getMolarVolume() * 1e-5 * mmPhase.getNumberOfMolesInPhase();
    if (volume < 1e-30) {
      return 0.0;
    }
    double sigma = getLennardJonesMolecularDiameter() * 1e-10;
    return N_A * Math.PI / 6.0 * sigma * sigma * sigma / volume;
  }

  /**
   * Short-range ion-solvent contribution to dF/dN_i.
   *
   * <p>
   * With F_SR = W / (nT T (1 - η)), W = Σ Σ n_i n_j w_ij, nT = Σ n_k and η = Σ n_k κ_k / V:
   * </p>
   *
   * <pre>
   * dF_SR/dn_i = W_i / (nT T (1 - η)) - F_SR / nT + F_SR η_i / (1 - η)
   * </pre>
   *
   * <p>
   * The packing fraction sums all components, water included, and is about 0.29 in an aqueous liquid. Its derivative
   * η_i is therefore not negligible: without the last term the water activity of a 1 mol/kg NaCl solution is 1.075.
   * </p>
   *
   * @param phase the phase
   * @param numberOfComponents number of components
   * @param temperature temperature in K
   * @param pressure pressure in bar
   * @return dF_SR/dn_i contribution
   */
  public double dFShortRangedN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    PhaseElectrolyteCPAMM mmPhase = getMMPhase(phase);
    if (mmPhase == null || !mmPhase.isShortRangeOn()) {
      return 0.0;
    }
    double nT = mmPhase.getNumberOfMolesInPhase();
    if (nT < 1e-30) {
      return 0.0;
    }
    double Wi = mmPhase.calcMMWi(getComponentNumber());
    double fSR = mmPhase.FShortRange();
    double oneMinusEps = Math.max(1.0 - mmPhase.getPackingFraction(), 0.01);
    return Wi / (nT * temperature * oneMinusEps) - fSR / nT + fSR * packingFractionDerivative(mmPhase) / oneMinusEps;
  }

  /**
   * Temperature derivative of MM short-range contribution to dF/dN_i.
   *
   * <pre>
   * d²F_SR/(dn_i dT) = (W_iT - W_i / T) / (nT T (1 - η)) - F_T / nT + F_T η_i / (1 - η)
   * </pre>
   *
   * @param phase the phase
   * @param numberOfComponents number of components
   * @param temperature temperature in K
   * @param pressure pressure in bar
   * @return d²F_SR/(dn_i dT) contribution
   */
  public double dFShortRangedNdT(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    PhaseElectrolyteCPAMM mmPhase = getMMPhase(phase);
    if (mmPhase == null || !mmPhase.isShortRangeOn()) {
      return 0.0;
    }
    double nT = mmPhase.getNumberOfMolesInPhase();
    if (nT < 1e-30) {
      return 0.0;
    }
    double Wi = mmPhase.calcMMWi(getComponentNumber());
    double WiT = mmPhase.calcMMWiT(getComponentNumber());
    double oneMinusEps = Math.max(1.0 - mmPhase.getPackingFraction(), 0.01);
    double denom = nT * temperature * oneMinusEps;
    double fT = mmPhase.dFShortRangedT();
    return (WiT - Wi / temperature) / denom - fT / nT + fT * packingFractionDerivative(mmPhase) / oneMinusEps;
  }

  /**
   * Volume derivative of MM short-range contribution to dF/dN_i.
   *
   * <pre>
   * d²F_SR/(dn_i dV) = W_i η_V / (nT T (1 - η)²) - F_V / nT + F_V η_i / (1 - η) - F_SR η_i / (V (1 - η)²)
   * </pre>
   *
   * <p>
   * with η_V = -η / V and F_V = F_SR η_V / (1 - η).
   * </p>
   *
   * @param phase the phase
   * @param numberOfComponents number of components
   * @param temperature temperature in K
   * @param pressure pressure in bar
   * @return d²F_SR/(dn_i dV) contribution in NeqSim's {@code 1e-5 m3} volume coordinate
   */
  public double dFShortRangedNdV(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    PhaseElectrolyteCPAMM mmPhase = getMMPhase(phase);
    if (mmPhase == null || !mmPhase.isShortRangeOn()) {
      return 0.0;
    }
    double nT = mmPhase.getNumberOfMolesInPhase();
    double volume = mmPhase.getMolarVolume() * 1e-5 * nT;
    if (nT < 1e-30 || volume < 1e-30) {
      return 0.0;
    }
    double Wi = mmPhase.calcMMWi(getComponentNumber());
    double fSR = mmPhase.FShortRange();
    double oneMinusEps = Math.max(1.0 - mmPhase.getPackingFraction(), 0.01);
    double etaV = mmPhase.getPackingFractiondV();
    double etaI = packingFractionDerivative(mmPhase);
    double fV = fSR * etaV / oneMinusEps;
    double value = Wi * etaV / (nT * temperature * oneMinusEps * oneMinusEps) - fV / nT + fV * etaI / oneMinusEps
        - fSR * etaI / (volume * oneMinusEps * oneMinusEps);
    return value * 1e-5;
  }

  /**
   * Composition derivative of MM short-range contribution to dF/dN_i.
   *
   * <pre>
   * d²F_SR/(dn_i dn_j) = 2 w_ij / D - W_i / (D nT) + W_i η_j / (D (1 - η)) - F_j / nT + F_SR / nT²
   *                      + F_j η_i / (1 - η) + F_SR η_i η_j / (1 - η)²
   * </pre>
   *
   * <p>
   * with D = nT T (1 - η) and F_j = dF_SR/dn_j.
   * </p>
   *
   * @param j index of second component
   * @param phase the phase
   * @param numberOfComponents number of components
   * @param temperature temperature in K
   * @param pressure pressure in bar
   * @return d²F_SR/(dn_i dn_j) contribution
   */
  public double dFShortRangedNdN(int j, PhaseInterface phase, int numberOfComponents, double temperature,
      double pressure) {
    PhaseElectrolyteCPAMM mmPhase = getMMPhase(phase);
    if (mmPhase == null || !mmPhase.isShortRangeOn()) {
      return 0.0;
    }
    double nT = mmPhase.getNumberOfMolesInPhase();
    if (nT < 1e-30) {
      return 0.0;
    }
    double Wi = mmPhase.calcMMWi(getComponentNumber());
    double wijIJ = mmPhase.getWij(getComponentNumber(), j);
    double fSR = mmPhase.FShortRange();
    double oneMinusEps = Math.max(1.0 - mmPhase.getPackingFraction(), 0.01);
    double denom = nT * temperature * oneMinusEps;
    double etaI = packingFractionDerivative(mmPhase);
    ComponentSrkCPAMM other = (ComponentSrkCPAMM) mmPhase.getComponent(j);
    double etaJ = other.packingFractionDerivative(mmPhase);
    double fJ = other.dFShortRangedN(phase, numberOfComponents, temperature, pressure);
    return 2.0 * wijIJ / denom - Wi / (denom * nT) + Wi * etaJ / (denom * oneMinusEps) - fJ / nT + fSR / (nT * nT)
        + fJ * etaI / oneMinusEps + fSR * etaI * etaJ / (oneMinusEps * oneMinusEps);
  }

  // ==================== Override dFdN Methods ====================

  /** {@inheritDoc} */
  @Override
  public double dFdN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double dFdN = super.dFdN(phase, numberOfComponents, temperature, pressure);

    // The parent class multiplies the CPA term by cpaon, which is zero for ions. An ion holds no
    // association sites, but its co-volume enters the radial distribution function, so the
    // association Helmholtz energy depends on its amount.
    if (cpaon == 0 && ((PhaseCPAInterface) phase).getTotalNumberOfAccociationSites() > 0) {
      dFdN += dFCPAdN(phase, numberOfComponents, temperature, pressure);
    }

    // Add electrolyte contributions
    dFdN += dFDebyeHuckeldN(phase, numberOfComponents, temperature, pressure);
    dFdN += dFBorndN(phase, numberOfComponents, temperature, pressure);
    dFdN += dFShortRangedN(phase, numberOfComponents, temperature, pressure);

    return dFdN;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdT(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double dFdNdT = super.dFdNdT(phase, numberOfComponents, temperature, pressure);

    // Add electrolyte contributions
    dFdNdT += dFDebyeHuckeldNdT(phase, numberOfComponents, temperature, pressure);
    dFdNdT += dFBorndNdT(phase, numberOfComponents, temperature, pressure);
    dFdNdT += dFShortRangedNdT(phase, numberOfComponents, temperature, pressure);

    return dFdNdT;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdV(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double dFdNdV = super.dFdNdV(phase, numberOfComponents, temperature, pressure);

    // Add electrolyte contributions
    dFdNdV += dFDebyeHuckeldNdV(phase, numberOfComponents, temperature, pressure);
    dFdNdV += dFBorndNdV(phase, numberOfComponents, temperature, pressure);
    dFdNdV += dFShortRangedNdV(phase, numberOfComponents, temperature, pressure);

    return dFdNdV;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdN(int j, PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double dFdNdN = super.dFdNdN(j, phase, numberOfComponents, temperature, pressure);

    // Add electrolyte contributions
    dFdNdN += dFDebyeHuckeldNdN(j, phase, numberOfComponents, temperature, pressure);
    dFdNdN += dFBorndNdN(j, phase, numberOfComponents, temperature, pressure);
    dFdNdN += dFShortRangedNdN(j, phase, numberOfComponents, temperature, pressure);

    return dFdNdN;
  }
}

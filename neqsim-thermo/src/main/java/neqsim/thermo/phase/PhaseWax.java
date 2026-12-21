package neqsim.thermo.phase;

import neqsim.thermo.characterization.WaxCharacterise;
import neqsim.thermo.component.ComponentCoutinhoWax;
import neqsim.thermo.component.ComponentWax;
import neqsim.thermo.component.ComponentWaxWilson;
import neqsim.thermo.component.ComponentWonWax;

/**
 * PhaseWax class.
 *
 * <p>
 * Supports multiple wax thermodynamic models selectable via {@link #setWaxComponentModel(String)}. Available models:
 * </p>
 * <ul>
 * <li><b>"Pedersen"</b> (default) - Simple Clausius-Clapeyron model (ComponentWax)</li>
 * <li><b>"Won"</b> - Won model with activity coefficient (ComponentWonWax)</li>
 * <li><b>"Wilson"</b> - Wilson local-composition model (ComponentWaxWilson)</li>
 * <li><b>"Coutinho"</b> - Predictive UNIQUAC model (ComponentCoutinhoWax)</li>
 * </ul>
 *
 * @author esol
 * @version $Id: $Id
 */
public class PhaseWax extends PhaseSolid {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** The selected wax component model name. Default is Pedersen (ComponentWax). */
  private String waxComponentModelName = "Pedersen";

  /**
   * Constructor for PhaseWax.
   */
  public PhaseWax() {
    setType(PhaseType.WAX);
  }

  /** {@inheritDoc} */
  @Override
  public PhaseWax clone() {
    PhaseWax clonedPhase = null;
    try {
      clonedPhase = (PhaseWax) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
    }

    return clonedPhase;
  }

  /** {@inheritDoc} */
  @Override
  public void init(double totalNumberOfMoles, int numberOfComponents, int initType, PhaseType pt, double beta) {
    super.init(totalNumberOfMoles, numberOfComponents, initType, pt, beta);
    setType(PhaseType.WAX);
  }

  /**
   * Update the solid molar volume during {@link PhaseSolid#init(double, int, int, PhaseType, double)} from additive
   * component volumes.
   *
   * <p>
   * Use the same paraffin reference densities as the Pedersen wax split, with the composition of the precipitate. This
   * is a volume estimate for all wax activity models, not a temperature-dependent crystal equation of state.
   * </p>
   *
   * @return estimated wax density in kg/m3, or NaN for an empty or invalid composition
   */
  @Override
  public double getDensityTemp() {
    double volume = 0.0;
    for (int i = 0; i < getNumberOfComponents(); i++) {
      double fraction = getComponent(i).getx();
      if (fraction == 0.0) {
        continue;
      }
      double mass = getComponent(i).getMolarMass();
      double density = 1000.0 * WaxCharacterise.paraffinDensity(mass);
      if (!(fraction > 0.0) || !(density > 0.0) || !Double.isFinite(density)) {
        molarVolume = Double.NaN;
        return Double.NaN;
      }
      volume += fraction * mass / density;
    }
    // NeqSim stores molar volume in 1e-5 m3/mol. A solid has no liquid EOS volume translation.
    molarVolume = volume > 0.0 && Double.isFinite(volume) ? volume * 1.0e5 : Double.NaN;
    return getDensity();
  }

  /**
   * Sets the wax component model to use for fugacity calculations.
   *
   * @param modelName one of "Pedersen", "Won", "Wilson", "Coutinho"
   * @throws IllegalArgumentException for an unknown model
   * @throws IllegalStateException when changing the model of populated wax components
   */
  public void setWaxComponentModel(String modelName) {
    String selected = validateWaxComponentModel(modelName);
    if (getNumberOfComponents() > 0 && !selected.equalsIgnoreCase(waxComponentModelName)) {
      throw new IllegalStateException(
          "Select the wax model before adding wax components or calling addSolidComplexPhase");
    }
    this.waxComponentModelName = selected;
  }

  /**
   * Validate a model name before changing system or phase configuration.
   *
   * @param modelName requested model name
   * @return canonical model name
   * @throws IllegalArgumentException if the name is not supported
   */
  public static String validateWaxComponentModel(String modelName) {
    for (String supported : new String[] {"Pedersen", "Won", "Wilson", "Coutinho"}) {
      if (supported.equalsIgnoreCase(modelName)) {
        return supported;
      }
    }
    throw new IllegalArgumentException("Unknown wax model: " + modelName);
  }

  /**
   * Gets the name of the currently selected wax component model.
   *
   * @return the wax component model name
   */
  public String getWaxComponentModel() {
    return waxComponentModelName;
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String name, double moles, double molesInPhase, int compNumber) {
    super.addComponent(name, molesInPhase, compNumber);
    if ("Won".equalsIgnoreCase(waxComponentModelName)) {
      componentArray[compNumber] = new ComponentWonWax(name, moles, molesInPhase, compNumber);
    } else if ("Wilson".equalsIgnoreCase(waxComponentModelName)) {
      componentArray[compNumber] = new ComponentWaxWilson(name, moles, molesInPhase, compNumber);
    } else if ("Coutinho".equalsIgnoreCase(waxComponentModelName)) {
      componentArray[compNumber] = new ComponentCoutinhoWax(name, moles, molesInPhase, compNumber);
    } else {
      componentArray[compNumber] = new ComponentWax(name, moles, molesInPhase, compNumber);
    }
  }
}

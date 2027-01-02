package neqsim.thermo.util;

import java.util.Locale;
import java.util.Optional;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseGERG2004Eos;
import neqsim.thermo.phase.PhaseGERG2008Eos;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseSpanWagnerEos;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.gerg.GERG2008Type;
import neqsim.thermo.util.gerg.NeqSimGERG2008;
import neqsim.thermo.util.gerg.ReferenceFluidMapping;

/**
 * Compares the density of dense, CO2-rich phases with GERG-2008.
 *
 * <p>
 * Cubic equations of state, also with association (CPA), give a density of dense CO2 that is several percent wrong. The
 * error is largest near the critical point, 10 to 20 percent, and it changes with temperature, pressure and model. A
 * fixed rule for a region of pressure and temperature would therefore be too strict in one place and too mild in
 * another. This check solves the density of the same phase with GERG-2008 and gives the actual difference. One phase
 * needs one density solve and no flash.
 * </p>
 *
 * <p>
 * Phases that are not compared: gas with a low density, where the models agree within a few percent; phases with less
 * than 50 mol% CO2; phases with more than 1 mol% of components that GERG-2008 does not have; and phases that already
 * use a reference equation.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class DenseCo2DensityCheck {
  /** Logger for density-comparison diagnostics. */
  private static final Logger logger = LogManager.getLogger(DenseCo2DensityCheck.class);

  /** Smallest difference from GERG-2008 that is reported, as a fraction. */
  public static final double SIGNIFICANT_DEVIATION = 0.02;
  /** Smallest mole fraction of CO2 in a phase that is compared. */
  private static final double SMALLEST_CO2_FRACTION = 0.5;
  /** Largest mole fraction of components without own parameters in GERG-2008. */
  private static final double LARGEST_UNCOVERED_FRACTION = 0.01;
  /** Smallest molar density in mol/m3 that is compared, a little below 40 percent of the critical density of CO2. */
  private static final double SMALLEST_DENSE_MOLAR_DENSITY = 4000.0;
  /** Difference as a fraction above which the reference may have been solved on the gas side of the boiling point. */
  private static final double OTHER_ROOT_DEVIATION = 0.2;

  /** Prevents creation of objects. */
  private DenseCo2DensityCheck() {
  }

  /** Density of one phase from its own model and from GERG-2008. */
  public static final class Comparison {
    /** Name of the equation-of-state model being compared. */
    private final String modelName;
    /** Comparison temperature in kelvin. */
    private final double temperature;
    /** Comparison pressure in pascals. */
    private final double pressure;
    /** Density predicted by the model in kg/m3. */
    private final double density;
    /** Density predicted by GERG-2008 in kg/m3. */
    private final double referenceDensity;

    /**
     * Stores the two densities.
     *
     * @param phase compared phase
     * @param density density of the model in kg/m3
     * @param referenceDensity density of GERG-2008 in kg/m3
     * @param modelName name of the model
     */
    private Comparison(PhaseInterface phase, double density, double referenceDensity, String modelName) {
      this.modelName = modelName;
      this.temperature = phase.getTemperature();
      this.pressure = phase.getPressure();
      this.density = density;
      this.referenceDensity = referenceDensity;
    }

    /**
     * Gets the density of the model.
     *
     * @return density in kg/m3
     */
    public double getDensity() {
      return density;
    }

    /**
     * Gets the density of GERG-2008.
     *
     * @return density in kg/m3
     */
    public double getReferenceDensity() {
      return referenceDensity;
    }

    /**
     * Gets the difference between the model and GERG-2008.
     *
     * @return fraction of the GERG-2008 density, negative when the model is too low
     */
    public double getDeviation() {
      return density / referenceDensity - 1.0;
    }

    /**
     * Tells whether the difference is large enough to report.
     *
     * @return true from a difference of {@value DenseCo2DensityCheck#SIGNIFICANT_DEVIATION}
     */
    public boolean isSignificant() {
      return Math.abs(getDeviation()) >= SIGNIFICANT_DEVIATION;
    }

    /**
     * Explains the difference and what it affects.
     *
     * @return text for the user, without a full stop at the end
     */
    public String describe() {
      return String.format(Locale.ROOT,
          "%s gives %.1f kg/m3 for dense CO2 at %.1f °C and %.1f bara, %.1f %% %s than GERG-2008 (%.1f kg/m3). "
              + "The pressure of a fluid column, pressure drop and stored mass get a similar error",
          modelName, density, temperature - 273.15, pressure, 100.0 * Math.abs(getDeviation()),
          getDeviation() < 0.0 ? "lower" : "higher", referenceDensity);
    }
  }

  /**
   * Finds the dense CO2-rich phase with the largest reportable difference.
   *
   * @param fluid flashed fluid with calculated physical properties
   * @return comparison for that phase, or empty when no phase differs by more than the limit
   */
  public static Optional<Comparison> findSignificant(SystemInterface fluid) {
    if (!fluid.hasComponent("CO2")) {
      return Optional.empty();
    }
    Comparison worst = null;
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      Comparison comparison = compare(fluid.getPhase(i), fluid.getModelName()).orElse(null);
      if (comparison != null && comparison.isSignificant()
          && (worst == null || Math.abs(comparison.getDeviation()) > Math.abs(worst.getDeviation()))) {
        worst = comparison;
      }
    }
    return Optional.ofNullable(worst);
  }

  /**
   * Compares one phase with GERG-2008.
   *
   * @param phase phase of a flashed fluid with calculated physical properties
   * @param modelName name of the model, used in the text
   * @return the two densities, or empty when the phase is not dense, not rich in CO2 or not covered by GERG-2008
   */
  public static Optional<Comparison> compare(PhaseInterface phase, String modelName) {
    if (usesReferenceEquation(phase) || !isFluid(phase.getType()) || !isCoveredCo2Phase(phase)) {
      return Optional.empty();
    }
    double density = phase.getDensity("kg/m3");
    double molarDensity = density / phase.getMolarMass();
    if (!Double.isFinite(molarDensity) || molarDensity < SMALLEST_DENSE_MOLAR_DENSITY) {
      return Optional.empty();
    }
    double reference = solveReference(phase, molarDensity) * phase.getMolarMass();
    if (!(reference > 0.0) || !Double.isFinite(reference)) {
      return Optional.empty();
    }
    return Optional.of(new Comparison(phase, density, reference, modelName));
  }

  /**
   * Solves the GERG-2008 density on the same side of the boiling point as the model.
   *
   * <p>
   * A phase that is labelled gas gets the gas root when one exists. Dense CO2 is often labelled gas, and the model and
   * GERG-2008 have different boiling pressures. A large difference can therefore mean gas against liquid, which says
   * nothing about the density of the liquid. The liquid root is then solved too, and the nearest root is used. When
   * only one root exists, both requests give it, and a large difference is real.
   * </p>
   *
   * @param phase phase to solve
   * @param molarDensity density of the model in mol/m3
   * @return molar density in mol/m3, or NaN when GERG-2008 has no stable root
   */
  private static double solveReference(PhaseInterface phase, double molarDensity) {
    try {
      NeqSimGERG2008 gerg = new NeqSimGERG2008(phase);
      double labelled = 1000.0 * gerg.getMolarDensity();
      if (Math.abs(molarDensity / labelled - 1.0) <= OTHER_ROOT_DEVIATION) {
        return labelled;
      }
      double liquid = 1000.0 * gerg.getLiquidMolarDensity();
      return Math.abs(liquid - molarDensity) < Math.abs(labelled - molarDensity) ? liquid : labelled;
    } catch (IllegalStateException ex) {
      logger.debug("No GERG-2008 density at {} K and {} bara", phase.getTemperature(), phase.getPressure(), ex);
      return Double.NaN;
    }
  }

  /**
   * Tells whether the density of the phase already is from a reference equation for CO2.
   *
   * @param phase phase to check
   * @return true for Span-Wagner, GERG-2004, GERG-2008 and EOS-CG, which is a subclass of GERG-2008
   */
  private static boolean usesReferenceEquation(PhaseInterface phase) {
    return phase instanceof PhaseSpanWagnerEos || phase instanceof PhaseGERG2008Eos
        || phase instanceof PhaseGERG2004Eos;
  }

  /**
   * Tells whether a phase label is for a fluid. Solids and hydrate have no density in GERG-2008.
   *
   * @param type phase label
   * @return true for gas and liquids
   */
  private static boolean isFluid(PhaseType type) {
    return type == PhaseType.GAS || type == PhaseType.LIQUID || type == PhaseType.OIL || type == PhaseType.AQUEOUS;
  }

  /**
   * Tells whether the phase is rich in CO2 and has almost only components of GERG-2008.
   *
   * @param phase phase to check
   * @return true when the comparison is meaningful
   */
  private static boolean isCoveredCo2Phase(PhaseInterface phase) {
    double co2 = 0.0;
    double uncovered = 0.0;
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      ComponentInterface component = phase.getComponent(i);
      if ("CO2".equals(component.getComponentName())) {
        co2 = component.getx();
      } else if (!ReferenceFluidMapping.isCoveredByGerg(component.getComponentName(), GERG2008Type.STANDARD)) {
        uncovered += component.getx();
      }
    }
    return co2 >= SMALLEST_CO2_FRACTION && uncovered <= LARGEST_UNCOVERED_FRACTION;
  }
}

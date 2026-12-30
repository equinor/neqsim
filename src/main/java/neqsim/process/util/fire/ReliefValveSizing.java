package neqsim.process.util.fire;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import neqsim.thermo.ThermodynamicConstantsInterface;

/**
 * Dynamic relief valve (PSV) sizing for fire scenarios per API 521.
 *
 * <p>
 * This class provides methods for sizing pressure safety valves (PSVs) for gas-filled vessels subject to fire exposure.
 * Unlike the traditional conservative API 521 approach which sizes for peak flow, this implementation supports dynamic
 * sizing that accounts for the transient nature of fire-induced blowdown.
 * </p>
 *
 * <p>
 * Key features:
 * <ul>
 * <li>API 520/521-oriented screening equations for orifice area calculations</li>
 * <li>Support for both conventional and balanced-bellows PSVs</li>
 * <li>Dynamic fire scenarios with time-varying heat input</li>
 * <li>Back pressure effects for multiple PSV installations</li>
 * </ul>
 *
 * <p>
 * These calculations do not establish scenario completeness, installation acceptability, valve certification, or
 * conformity with a purchased standard edition. Project and independent engineering review remain required.
 * </p>
 *
 * <p>
 * References:
 * <ul>
 * <li>API Standard 521, 7th Edition (2020) - Pressure-relieving and Depressuring Systems</li>
 * <li>Andreasen, A. (2021). HydDown: A Python package for calculation of hydrogen (or other gas) pressure vessel
 * filling and discharge. Journal of Open Source Software, 6(66), 3695.</li>
 * </ul>
 *
 * @author ESOL
 * @see <a href="https://doi.org/10.21105/joss.03695">HydDown - JOSS Paper</a>
 */
public final class ReliefValveSizing {

  private ReliefValveSizing() {
  }

  /** Gas constant on the kilomole basis [J/(kmol*K)]. */
  public static final double R_GAS = 8314.0;

  /** Marks an optional input that the caller does not know. */
  private static final double NOT_GIVEN = Double.NaN;

  /**
   * Gauge back pressure, as a fraction of gauge set pressure, above which a balanced-bellows valve starts to lose lift.
   * The API 520 screening curve for 10% overpressure leaves 1.0 at about this value.
   */
  private static final double BELLOWS_LIFT_LOSS_START = 0.30;

  /** Standard API 520 orifice areas [in²]. */
  public static final double[] STANDARD_ORIFICE_AREAS_IN2 = {0.110, 0.196, 0.307, 0.503, 0.785, 1.287, 1.838, 2.853,
      3.600, 4.340, 6.380, 11.05, 16.0, 26.0};

  /** Standard API 520 orifice letter designations. */
  public static final String[] STANDARD_ORIFICE_LETTERS = {"D", "E", "F", "G", "H", "J", "K", "L", "M", "N", "P", "Q",
      "R", "T"};

  /** Square metres in one square inch. */
  private static final double M2_PER_IN2 = 6.4516e-4;

  /**
   * Relative area shortfall that is accepted as rounding. An area calculated back from a standard orifice can be a few
   * units in the last place above it and must not lead to the next size or to one more valve.
   */
  private static final double AREA_ROUNDING_TOLERANCE = 1.0e-9;

  /** Reynolds number in the orifice from which viscosity no longer reduces the liquid capacity. */
  private static final double INVISCID_REYNOLDS_NUMBER = 1.0e5;

  /** Lowest viscosity correction factor Kv that is used. The API 520 equation is not supported for thicker liquid. */
  private static final double MINIMUM_VISCOSITY_FACTOR = 0.2;

  /** Largest number of parallel valves that is reported. A larger demand points to a wrong unit in the input. */
  private static final int MAX_PARALLEL_VALVES = 1000;

  /**
   * Standard orifice and number of equal valves in parallel for a relief demand.
   *
   * <p>
   * Orifice, area and required area are given for each valve. The class is immutable.
   * </p>
   */
  public static final class OrificeSelection {
    private final int numberOfValves;
    private final String orifice;
    private final double areaIn2;
    private final double requiredAreaPerValveIn2;

    /**
     * Creates a selection.
     *
     * @param numberOfValves number of equal valves in parallel
     * @param orifice standard orifice letter of each valve
     * @param areaIn2 standard orifice area of each valve [in2]
     * @param requiredAreaPerValveIn2 required area of each valve [in2]
     */
    private OrificeSelection(int numberOfValves, String orifice, double areaIn2, double requiredAreaPerValveIn2) {
      this.numberOfValves = numberOfValves;
      this.orifice = orifice;
      this.areaIn2 = areaIn2;
      this.requiredAreaPerValveIn2 = requiredAreaPerValveIn2;
    }

    /**
     * Gets the number of equal valves in parallel.
     *
     * @return number of valves, 1 when one standard orifice covers the demand
     */
    public int getNumberOfValves() {
      return numberOfValves;
    }

    /**
     * Gets the standard orifice of each valve.
     *
     * @return orifice letter
     */
    public String getOrifice() {
      return orifice;
    }

    /**
     * Gets the standard orifice area of each valve.
     *
     * @return area of one valve [in2]
     */
    public double getAreaIn2() {
      return areaIn2;
    }

    /**
     * Gets the standard orifice area of all valves together.
     *
     * @return total area [in2]
     */
    public double getTotalAreaIn2() {
      return numberOfValves * areaIn2;
    }

    /**
     * Checks whether one standard orifice covers the demand.
     *
     * @return true when one valve is enough
     */
    public boolean isSingleOrificeAdequate() {
      return numberOfValves == 1 && areaIn2 >= requiredAreaPerValveIn2 * (1.0 - AREA_ROUNDING_TOLERANCE);
    }

    /**
     * Describes the valves in short form.
     *
     * @return orifice letter for one valve, for example "L", or number and letter for several, for example "3 x T"
     */
    public String getArrangement() {
      return numberOfValves == 1 ? orifice : numberOfValves + " x " + orifice;
    }

    /**
     * Calculates the capacity of one valve. The sizing equations are linear in flow and area, so the capacity follows
     * from the share of the flow that the valve was sized for and its area margin. All correction factors of the sizing
     * are thereby included.
     *
     * @param requiredMassFlow mass flow that all valves together were sized for [kg/s]
     * @return capacity of one valve [kg/s]
     */
    public double massFlowCapacityPerValve(double requiredMassFlow) {
      return requiredMassFlow / numberOfValves * (areaIn2 / requiredAreaPerValveIn2);
    }
  }

  /**
   * Selects standard API 526 orifices for a required area.
   *
   * <p>
   * The smallest letter that covers the area is used. When the area is larger than the largest letter (T, 26 in2), the
   * demand is divided over the smallest number of equal valves, and the letter is selected for the area of each valve.
   * </p>
   *
   * @param requiredAreaIn2 required effective area [in2]
   * @return orifice and number of valves
   * @throws IllegalArgumentException if the area is not finite and positive, or needs an unrealistic number of valves
   */
  public static OrificeSelection selectOrifices(double requiredAreaIn2) {
    int numberOfValves = minimumNumberOfValves(requiredAreaIn2);
    return selectForValves(numberOfValves, requiredAreaIn2 / numberOfValves);
  }

  /**
   * Records a single valve supplied by the caller, including a valve too small for the demand.
   *
   * @param orifice selected orifice letter
   * @param selectedAreaIn2 selected area in square inches
   * @param requiredAreaIn2 required area in square inches
   * @return the original selection for capacity and adequacy checks
   * @throws IllegalArgumentException if an area is not finite and positive
   */
  private static OrificeSelection suppliedOrifice(String orifice, double selectedAreaIn2, double requiredAreaIn2) {
    if (!Double.isFinite(selectedAreaIn2) || selectedAreaIn2 <= 0.0 || !Double.isFinite(requiredAreaIn2)
        || requiredAreaIn2 <= 0.0) {
      throw new IllegalArgumentException("Selected and required orifice areas must be finite and positive");
    }
    return new OrificeSelection(1, orifice, selectedAreaIn2, requiredAreaIn2);
  }

  /**
   * Calculates the smallest number of the largest standard orifice that covers an area.
   *
   * @param requiredAreaIn2 required effective area [in2]
   * @return number of valves
   * @throws IllegalArgumentException if the area is not finite and positive, or needs an unrealistic number of valves
   */
  private static int minimumNumberOfValves(double requiredAreaIn2) {
    if (!Double.isFinite(requiredAreaIn2) || requiredAreaIn2 <= 0.0) {
      throw new IllegalArgumentException("Orifice selection requires a finite positive area");
    }
    double largestAreaIn2 = STANDARD_ORIFICE_AREAS_IN2[STANDARD_ORIFICE_AREAS_IN2.length - 1];
    double numberOfValves = Math.ceil(requiredAreaIn2 / largestAreaIn2 * (1.0 - AREA_ROUNDING_TOLERANCE));
    if (numberOfValves > MAX_PARALLEL_VALVES) {
      throw new IllegalArgumentException("Relief demand needs more than " + MAX_PARALLEL_VALVES
          + " of the largest standard orifice; check the units of the input");
    }
    return Math.max(1, (int) numberOfValves);
  }

  /**
   * Selects the smallest standard orifice for one of several equal valves.
   *
   * @param numberOfValves number of equal valves in parallel
   * @param requiredAreaPerValveIn2 required area of each valve, not above the largest standard area [in2]
   * @return orifice and number of valves
   */
  private static OrificeSelection selectForValves(int numberOfValves, double requiredAreaPerValveIn2) {
    int index = 0;
    while (index < STANDARD_ORIFICE_AREAS_IN2.length - 1
        && STANDARD_ORIFICE_AREAS_IN2[index] < requiredAreaPerValveIn2 * (1.0 - AREA_ROUNDING_TOLERANCE)) {
      index++;
    }
    return new OrificeSelection(numberOfValves, STANDARD_ORIFICE_LETTERS[index], STANDARD_ORIFICE_AREAS_IN2[index],
        requiredAreaPerValveIn2);
  }

  /**
   * Result container for PSV sizing calculations.
   *
   * <p>
   * The recommended orifice, the selected area and the mass flow capacity describe one valve. When the demand is larger
   * than the largest standard orifice, {@link #getNumberOfValves()} gives the number of such valves in parallel.
   * </p>
   */
  public static final class PSVSizingResult {
    private final double requiredArea;
    private final double requiredAreaIn2;
    private final double massFlowCapacity;
    private final String recommendedOrifice;
    private final double selectedArea;
    private final double selectedAreaIn2;
    private final double overpressureFraction;
    private final double backPressureFraction;
    private final double kd;
    private final double kb;
    private final double kc;
    private final OrificeSelection selection;

    /**
     * Creates a PSV sizing result for one supplied valve. The selected area is retained even if it is undersized.
     *
     * @param requiredArea Required orifice area [m²]
     * @param requiredAreaIn2 Required orifice area [in²]
     * @param massFlowCapacity Mass flow capacity of one selected orifice at relieving pressure [kg/s]
     * @param recommendedOrifice Recommended standard orifice letter
     * @param selectedArea Selected standard orifice area [m²]
     * @param selectedAreaIn2 Selected standard orifice area [in²]
     * @param overpressureFraction Overpressure fraction (typically 0.1 or 0.21)
     * @param backPressureFraction Back pressure / set pressure ratio
     * @param kd Discharge coefficient
     * @param kb Back pressure correction factor
     * @param kc Combination correction factor
     */
    public PSVSizingResult(double requiredArea, double requiredAreaIn2, double massFlowCapacity,
        String recommendedOrifice, double selectedArea, double selectedAreaIn2, double overpressureFraction,
        double backPressureFraction, double kd, double kb, double kc) {
      this(requiredArea, requiredAreaIn2, massFlowCapacity, recommendedOrifice, selectedArea, selectedAreaIn2,
          overpressureFraction, backPressureFraction, kd, kb, kc,
          suppliedOrifice(recommendedOrifice, selectedAreaIn2, requiredAreaIn2));
    }

    /**
     * Creates a PSV sizing result with its orifice selection.
     *
     * @param requiredArea Required orifice area [m2]
     * @param requiredAreaIn2 Required orifice area [in2]
     * @param massFlowCapacity Mass flow capacity of one selected orifice at relieving pressure [kg/s]
     * @param recommendedOrifice Recommended standard orifice letter
     * @param selectedArea Selected standard orifice area [m2]
     * @param selectedAreaIn2 Selected standard orifice area [in2]
     * @param overpressureFraction Overpressure fraction (typically 0.1 or 0.21)
     * @param backPressureFraction Back pressure / set pressure ratio
     * @param kd Discharge coefficient
     * @param kb Back pressure correction factor
     * @param kc Combination correction factor
     * @param selection Orifice and number of valves for the required area
     */
    private PSVSizingResult(double requiredArea, double requiredAreaIn2, double massFlowCapacity,
        String recommendedOrifice, double selectedArea, double selectedAreaIn2, double overpressureFraction,
        double backPressureFraction, double kd, double kb, double kc, OrificeSelection selection) {
      this.selection = selection;
      this.requiredArea = requiredArea;
      this.requiredAreaIn2 = requiredAreaIn2;
      this.massFlowCapacity = massFlowCapacity;
      this.recommendedOrifice = recommendedOrifice;
      this.selectedArea = selectedArea;
      this.selectedAreaIn2 = selectedAreaIn2;
      this.overpressureFraction = overpressureFraction;
      this.backPressureFraction = backPressureFraction;
      this.kd = kd;
      this.kb = kb;
      this.kc = kc;
    }

    public double getRequiredArea() {
      return requiredArea;
    }

    public double getRequiredAreaIn2() {
      return requiredAreaIn2;
    }

    /**
     * Gets the mass flow capacity of one valve with the recommended orifice at relieving pressure.
     *
     * @return capacity of one valve [kg/s]
     */
    public double getMassFlowCapacity() {
      return massFlowCapacity;
    }

    /**
     * Gets the mass flow capacity of all recommended valves together.
     *
     * @return total capacity [kg/s]
     */
    public double getTotalMassFlowCapacity() {
      return selection.getNumberOfValves() * massFlowCapacity;
    }

    /**
     * Gets the number of equal valves in parallel that cover the required area.
     *
     * @return number of valves, 1 when one standard orifice is enough
     */
    public int getNumberOfValves() {
      return selection.getNumberOfValves();
    }

    /**
     * Checks whether one valve with the recommended orifice covers the required area.
     *
     * @return true when one valve is enough
     */
    public boolean isSingleOrificeAdequate() {
      return selection.isSingleOrificeAdequate();
    }

    /**
     * Gets the orifice selection behind this result.
     *
     * @return orifice and number of valves
     */
    public OrificeSelection getOrificeSelection() {
      return selection;
    }

    public String getRecommendedOrifice() {
      return recommendedOrifice;
    }

    public double getSelectedArea() {
      return selectedArea;
    }

    public double getSelectedAreaIn2() {
      return selectedAreaIn2;
    }

    public double getOverpressureFraction() {
      return overpressureFraction;
    }

    public double getBackPressureFraction() {
      return backPressureFraction;
    }

    public double getDischargeCoefficient() {
      return kd;
    }

    public double getBackPressureCorrectionFactor() {
      return kb;
    }

    public double getCombinationCorrectionFactor() {
      return kc;
    }
  }

  /**
   * Converts absolute set pressure and a fraction of gauge set pressure to absolute relieving pressure. Uses one
   * standard atmosphere as the gauge reference.
   * 
   * @param setPressurePa absolute set pressure in Pa
   * @param overpressureFraction fraction of gauge set pressure
   * @return absolute relieving pressure in Pa
   */
  public static double relievingPressurePa(double setPressurePa, double overpressureFraction) {
    return setPressurePa + (setPressurePa - ThermodynamicConstantsInterface.atm) * overpressureFraction;
  }

  /**
   * Validates the pressure head required to size an orifice for a positive forward flow.
   * 
   * @param relievingPressurePa absolute inlet pressure in Pa
   * @param backPressurePa absolute outlet pressure in Pa
   */
  private static void requireForwardPressure(double relievingPressurePa, double backPressurePa) {
    if (!Double.isFinite(relievingPressurePa) || !Double.isFinite(backPressurePa) || backPressurePa < 0.0
        || relievingPressurePa <= backPressurePa) {
      throw new IllegalArgumentException("Positive relief demand requires finite forward differential pressure");
    }
  }

  /**
   * Calculates the pressure ratio (outlet to inlet, absolute) below which the flow in the nozzle is critical (sonic).
   *
   * @param specificHeatRatio Cp/Cv ratio, above 1
   * @return critical pressure ratio
   * @throws IllegalArgumentException if the heat capacity ratio is not finite and above 1
   */
  public static double criticalPressureRatio(double specificHeatRatio) {
    if (!Double.isFinite(specificHeatRatio) || specificHeatRatio <= 1.0) {
      throw new IllegalArgumentException("Heat capacity ratio must be finite and greater than 1");
    }
    return Math.pow(2.0 / (specificHeatRatio + 1.0), specificHeatRatio / (specificHeatRatio - 1.0));
  }

  /**
   * Calculates the dimensionless mass flux of an ideal isentropic nozzle.
   *
   * <p>
   * The mass flux is {@code psi * P1 * sqrt(M / (Z R T))}, with
   * {@code psi = sqrt(2 k / (k - 1) * (r^(2/k) - r^((k+1)/k)))}. The ratio r is the outlet pressure divided by the
   * inlet pressure. It is never taken below the critical ratio, because a lower outlet pressure gives no more flow
   * after the gas has reached sonic velocity. The factor is therefore constant in critical flow, and falls smoothly to
   * zero when the outlet pressure approaches the inlet pressure.
   * </p>
   *
   * @param pressureRatio absolute outlet pressure divided by absolute inlet pressure, from 0 to 1
   * @param specificHeatRatio Cp/Cv ratio, above 1
   * @return dimensionless mass flux
   */
  private static double nozzleFlowFactor(double pressureRatio, double specificHeatRatio) {
    double k = specificHeatRatio;
    if (pressureRatio <= criticalPressureRatio(k)) {
      // The equation above with r equal to the critical ratio
      return Math.sqrt(k * Math.pow(2.0 / (k + 1.0), (k + 1.0) / (k - 1.0)));
    }
    double logRatio = Math.log(pressureRatio);
    // 1 - r^((k-1)/k) is written with expm1 to keep the digits when r is close to 1 or k is close to 1.
    double velocityTerm = -Math.expm1((k - 1.0) / k * logRatio);
    return Math.sqrt(2.0 * k / (k - 1.0) * Math.exp(2.0 / k * logRatio) * velocityTerm);
  }

  /**
   * Finds the back pressure correction factor Kb for the critical-flow sizing equation.
   *
   * <p>
   * Without a supplied factor, Kb is the nozzle ratio, which is 1.0 in critical flow. A supplied factor for a bellows
   * valve covers both subcritical flow and reduced lift, and replaces the calculated factor. The nozzle flow is still
   * an upper limit, since no valve passes more than a fully open nozzle.
   * </p>
   *
   * @param nozzleKb nozzle flow at the actual back pressure divided by the critical flow
   * @param isBalancedBellows true for a balanced-bellows valve
   * @param suppliedKb factor from the valve supplier or API 520, or NaN when not given
   * @return back pressure correction factor, above 0 and not above 1
   */
  private static double backPressureCorrection(double nozzleKb, boolean isBalancedBellows, double suppliedKb) {
    if (Double.isNaN(suppliedKb)) {
      return nozzleKb;
    }
    if (!isBalancedBellows) {
      throw new IllegalArgumentException("A supplied back pressure factor applies to balanced-bellows valves only");
    }
    if (suppliedKb <= 0.0 || suppliedKb > 1.0) {
      throw new IllegalArgumentException("Supplied back pressure factor must be above 0 and not above 1");
    }
    return Math.min(suppliedKb, nozzleKb);
  }

  /**
   * Lists back pressure conditions that can reduce the lift of the valve and are not part of the calculated gas area.
   *
   * <p>
   * The area equation assumes a fully open valve. A conventional valve can close partly or chatter when the back
   * pressure that its own discharge builds up is above the allowable overpressure. A bellows valve loses lift at high
   * total back pressure.
   * </p>
   *
   * @param setPressure set pressure [Pa absolute]
   * @param overpressureFraction overpressure as a fraction of gauge set pressure
   * @param backPressure total back pressure [Pa absolute]
   * @param builtUpBackPressure part of the back pressure that the discharge of the valve creates [Pa], or NaN when not
   * known
   * @param isBalancedBellows true for a balanced-bellows valve
   * @param liftLossIncluded true when a supplied factor already covers the lift of the bellows valve
   * @return warnings in plain words, empty when there is nothing to report
   * @throws IllegalArgumentException if the built-up part is negative, infinite or above the total back pressure
   */
  public static List<String> backPressureWarnings(double setPressure, double overpressureFraction, double backPressure,
      double builtUpBackPressure, boolean isBalancedBellows, boolean liftLossIncluded) {
    boolean builtUpKnown = !Double.isNaN(builtUpBackPressure);
    if (builtUpKnown && (builtUpBackPressure < 0.0 || builtUpBackPressure > backPressure)) {
      throw new IllegalArgumentException("Built-up back pressure must be from 0 to the total back pressure");
    }
    double gaugeSetPressure = Math.max(0.0, setPressure - ThermodynamicConstantsInterface.atm);
    double gaugeBackPressure = Math.max(0.0, backPressure - ThermodynamicConstantsInterface.atm);
    List<String> warnings = new ArrayList<String>();
    if (isBalancedBellows) {
      if (!liftLossIncluded && gaugeBackPressure > BELLOWS_LIFT_LOSS_START * gaugeSetPressure) {
        warnings.add(String.format(Locale.ROOT,
            "Back pressure is %.1f barg, above about %.0f%% of the gauge set pressure. A bellows valve loses lift "
                + "there, and the area does not include this. Give the back pressure factor Kb from the valve supplier",
            gaugeBackPressure / 1.0e5, 100.0 * BELLOWS_LIFT_LOSS_START));
      }
      return warnings;
    }
    double allowableBuiltUp = overpressureFraction * gaugeSetPressure;
    if (builtUpKnown && builtUpBackPressure > allowableBuiltUp) {
      warnings.add(String.format(Locale.ROOT,
          "Built-up back pressure %.1f bar is above the allowable overpressure %.1f bar. A conventional valve can "
              + "chatter or lose lift, and the area does not include this. Consider a balanced-bellows or "
              + "pilot-operated valve",
          builtUpBackPressure / 1.0e5, allowableBuiltUp / 1.0e5));
    } else if (!builtUpKnown && gaugeBackPressure > allowableBuiltUp) {
      warnings.add(String.format(Locale.ROOT,
          "Back pressure is %.1f barg and the built-up part is not given. A conventional valve can chatter or lose "
              + "lift when the built-up part is above the allowable overpressure %.1f bar, and the area does not "
              + "include this",
          gaugeBackPressure / 1.0e5, allowableBuiltUp / 1.0e5));
    }
    return warnings;
  }

  /**
   * Calculates the required PSV orifice area for gas/vapor service per API 520.
   *
   * <p>
   * Uses the API 520 equation for critical (sonic) flow:
   *
   * <pre>
   * A = W / (C * Kd * P1 * Kb * Kc) * sqrt(T * Z / M)
   * </pre>
   *
   * <p>
   * Kb is the ratio of the isentropic nozzle flow at the actual back pressure to the critical flow. It is 1.0 until the
   * flow becomes subcritical, for both valve types. The lift of the valve is taken as full; see
   * {@link #backPressureWarnings} for conditions where this may not hold.
   * </p>
   *
   * @param massFlowRate Required relieving rate [kg/s]
   * @param setPressure PSV set pressure [Pa absolute]
   * @param overpressureFraction Overpressure fraction (0.10 for fire, 0.21 for external fire)
   * @param backPressure Downstream/back pressure [Pa absolute]
   * @param temperature Relieving temperature [K]
   * @param molecularWeight Molecular weight [kg/mol]
   * @param compressibility Compressibility factor Z
   * @param specificHeatRatio Cp/Cv ratio (gamma/k)
   * @param isBalancedBellows true for balanced-bellows PSV
   * @param hasRuptureDisk true if rupture disk is installed upstream
   * @return PSV sizing result
   */
  public static PSVSizingResult calculateRequiredArea(double massFlowRate, double setPressure,
      double overpressureFraction, double backPressure, double temperature, double molecularWeight,
      double compressibility, double specificHeatRatio, boolean isBalancedBellows, boolean hasRuptureDisk) {
    return calculateRequiredArea(massFlowRate, setPressure, overpressureFraction, backPressure, temperature,
        molecularWeight, compressibility, specificHeatRatio, isBalancedBellows, hasRuptureDisk, NOT_GIVEN);
  }

  /**
   * Calculates the required PSV orifice area for gas/vapor service with a back pressure factor from the valve supplier.
   *
   * @param massFlowRate Required relieving rate [kg/s]
   * @param setPressure PSV set pressure [Pa absolute]
   * @param overpressureFraction Overpressure fraction of gauge set pressure
   * @param backPressure Total back pressure [Pa absolute]
   * @param temperature Relieving temperature [K]
   * @param molecularWeight Molecular weight [kg/mol]
   * @param compressibility Compressibility factor Z
   * @param specificHeatRatio Cp/Cv ratio (gamma/k), above 1
   * @param isBalancedBellows true for balanced-bellows PSV
   * @param hasRuptureDisk true if rupture disk is installed upstream
   * @param suppliedKb back pressure factor of a balanced-bellows valve from the supplier or API 520, covering both
   * subcritical flow and reduced lift, or NaN to calculate the factor from the nozzle flow
   * @return PSV sizing result
   * @throws IllegalArgumentException if an input is outside its physical range, or a factor is supplied for a
   * conventional valve
   */
  public static PSVSizingResult calculateRequiredArea(double massFlowRate, double setPressure,
      double overpressureFraction, double backPressure, double temperature, double molecularWeight,
      double compressibility, double specificHeatRatio, boolean isBalancedBellows, boolean hasRuptureDisk,
      double suppliedKb) {
    if (massFlowRate <= 0.0) {
      throw new IllegalArgumentException("Mass flow rate must be positive");
    }
    if (setPressure <= 0.0 || temperature <= 0.0 || molecularWeight <= 0.0) {
      throw new IllegalArgumentException("Set pressure, temperature, and MW must be positive");
    }
    if (!Double.isFinite(compressibility) || compressibility <= 0.0) {
      throw new IllegalArgumentException("Compressibility factor must be finite and positive");
    }

    // Relieving pressure (set pressure + overpressure)
    double P1 = relievingPressurePa(setPressure, overpressureFraction);

    requireForwardPressure(P1, backPressure);

    // Back pressure ratio
    double backPressureFraction = backPressure / P1;

    // Discharge coefficient (Kd)
    // API 520: Kd = 0.975 for gas/vapor through certified PSV
    double kd = 0.975;

    // Capacity correction factor for subcritical flow (Kc)
    // If with rupture disk: Kc = 0.9, otherwise Kc = 1.0
    double kc = hasRuptureDisk ? 0.9 : 1.0;

    double criticalFlowFactor = nozzleFlowFactor(0.0, specificHeatRatio);
    double nozzleKb = nozzleFlowFactor(backPressureFraction, specificHeatRatio) / criticalFlowFactor;
    double kb = backPressureCorrection(nozzleKb, isBalancedBellows, suppliedKb);

    // Gas constant C per API 520 Table 9: 520 times the critical nozzle flow factor
    double C = 520.0 * criticalFlowFactor;

    // Convert to SI (API uses US customary units internally)
    // Original API equation: A[in²] = W[lb/hr] / (C * Kd * Kb * Kc * P[psia]) * sqrt(T[R] * Z / M)
    // We'll compute in SI and convert

    // Required area in SI [m²]
    // Using derived SI form of API equation
    double MWkg = molecularWeight * 1000.0; // kg/mol to g/mol
    double Ppsia = P1 / 6894.76; // Pa to psia
    double Wlbhr = massFlowRate * 7936.64; // kg/s to lb/hr
    double TR = temperature * 1.8; // K to Rankine

    double A_in2 = Wlbhr / (C * kd * kb * kc * Ppsia) * Math.sqrt(TR * compressibility / MWkg);
    double A_m2 = A_in2 * M2_PER_IN2; // in² to m²

    OrificeSelection selection = selectOrifices(A_in2);
    return new PSVSizingResult(A_m2, A_in2, selection.massFlowCapacityPerValve(massFlowRate), selection.getOrifice(),
        selection.getAreaIn2() * M2_PER_IN2, selection.getAreaIn2(), overpressureFraction, backPressureFraction, kd, kb,
        kc, selection);
  }

  /**
   * Calculates the mass flow capacity of a PSV for gas/vapor service.
   *
   * @param orificeArea Effective orifice area [m²]
   * @param setPressure PSV set pressure [Pa absolute]
   * @param overpressureFraction Overpressure fraction
   * @param backPressure Back pressure [Pa absolute]
   * @param temperature Relieving temperature [K]
   * @param molecularWeight Molecular weight [kg/mol]
   * @param compressibility Compressibility factor Z
   * @param specificHeatRatio Cp/Cv ratio
   * @param dischargeCoefficient Discharge coefficient (typically 0.975)
   * @return forward mass flow capacity [kg/s], zero when back pressure meets or exceeds relieving pressure
   */
  public static double calculateMassFlowCapacity(double orificeArea, double setPressure, double overpressureFraction,
      double backPressure, double temperature, double molecularWeight, double compressibility, double specificHeatRatio,
      double dischargeCoefficient) {
    double P1 = relievingPressurePa(setPressure, overpressureFraction);
    if (backPressure >= P1) {
      return 0.0;
    }
    double C = nozzleFlowFactor(backPressure / P1, specificHeatRatio);

    // Mass flow rate
    return dischargeCoefficient * orificeArea * P1 * C
        * Math.sqrt(molecularWeight / (compressibility * ThermodynamicConstantsInterface.R * temperature));
  }

  /**
   * Calculates the required heat absorption rate for a given PSV size during fire.
   *
   * <p>
   * This is useful for determining if a given PSV size can handle the heat input from a fire scenario.
   * </p>
   *
   * @param massFlowCapacity PSV mass flow capacity [kg/s]
   * @param latentHeat Latent heat of vaporization (or Cp*dT for sensible heating) [J/kg]
   * @return Maximum heat absorption rate [W]
   */
  public static double calculateMaxHeatAbsorption(double massFlowCapacity, double latentHeat) {
    return massFlowCapacity * latentHeat;
  }

  /**
   * Dynamic sizing calculation for fire scenarios.
   *
   * <p>
   * Unlike static sizing which uses peak flow, this method evaluates the transient response and can result in smaller
   * (more realistic) PSV sizes.
   * </p>
   *
   * @param initialMass Initial fluid inventory [kg]
   * @param initialPressure Initial pressure [Pa]
   * @param setPressure PSV set pressure [Pa]
   * @param initialTemperature Initial temperature [K]
   * @param fireHeatInput Constant fire heat input [W]
   * @param vesselVolume Vessel volume [m³]
   * @param molecularWeight Molecular weight [kg/mol]
   * @param specificHeatRatio Cp/Cv ratio
   * @param compressibility Compressibility factor
   * @param heatCapacity Heat capacity [J/(kg*K)]
   * @param blowdownTime Target blowdown time [s] (typically 15 minutes = 900s per API 521)
   * @return PSV sizing result for fire case
   */
  public static PSVSizingResult dynamicFireSizing(double initialMass, double initialPressure, double setPressure,
      double initialTemperature, double fireHeatInput, double vesselVolume, double molecularWeight,
      double specificHeatRatio, double compressibility, double heatCapacity, double blowdownTime) {
    // API 521 fire case: 21% overpressure for first PSV, 16% for additional
    double overpressureFraction = 0.21;
    // Estimate relieving temperature (assume some superheat from fire)
    // Simple estimate: T increases due to fire heat input during pressurization
    double deltaT = fireHeatInput * 60.0 / (initialMass * heatCapacity); // 1 minute heat-up
    double relievingTemperature = initialTemperature + deltaT;

    // Peak mass flow required to prevent further pressure rise
    // At relief: d(mU)/dt = Q_fire - mdot*h
    // For gas: approximately Q_fire = mdot * Cp * (T - T_ambient)
    // Simplified: mdot = Q_fire / (Cp * deltaT_superheat)
    double deltaT_superheat = 50.0; // Assume 50K superheat
    double peakMassFlow = fireHeatInput / (heatCapacity * deltaT_superheat);

    // Alternative: size for average flow to empty vessel in blowdown time
    double averageMassFlow = initialMass / blowdownTime;

    // Use the larger of peak and average requirements
    double designMassFlow = Math.max(peakMassFlow, averageMassFlow);

    // Atmospheric back pressure
    double backPressure = 101325.0;

    return calculateRequiredArea(designMassFlow, setPressure, overpressureFraction, backPressure, relievingTemperature,
        molecularWeight, compressibility, specificHeatRatio, false, false);
  }

  /**
   * Calculates the blowdown (reseat) pressure for a PSV.
   *
   * @param setPressure PSV set pressure [Pa]
   * @param blowdownPercent Blowdown percentage (typically 7-10%)
   * @return Blowdown/reseat pressure [Pa]
   */
  public static double calculateBlowdownPressure(double setPressure, double blowdownPercent) {
    return setPressure * (1.0 - blowdownPercent / 100.0);
  }

  /**
   * Calculates the flow coefficient Cv for a PSV at given conditions.
   *
   * <p>
   * This allows the PSV to be modeled as an equivalent control valve in process simulations.
   * </p>
   *
   * @param orificeArea Orifice area [m²]
   * @param dischargeCoefficient Discharge coefficient
   * @return Flow coefficient Cv [gpm/sqrt(psi)]
   */
  public static double calculateCv(double orificeArea, double dischargeCoefficient) {
    // Cv relationship for gas: roughly Cv = 24.6 * Cd * A[in²] for liquids
    // For gases, the relationship is more complex but this gives approximate sizing
    double A_in2 = orificeArea / M2_PER_IN2;
    return 24.6 * dischargeCoefficient * A_in2;
  }

  /**
   * Validates PSV sizing against API 521 requirements.
   *
   * @param result PSV sizing result to validate
   * @param isFireCase true if this is a fire scenario
   * @return Validation message (empty if valid, otherwise describes issues)
   */
  public static String validateSizing(PSVSizingResult result, boolean isFireCase) {
    return validateSizing(result, isFireCase, true);
  }

  /**
   * Checks the selected orifice and pressure factors. Callers that already report detailed lift warnings can omit the
   * generic back-pressure advisory while retaining separate capacity and derating findings.
   *
   * @param result sizing result
   * @param isFireCase whether the demand is a fire case
   * @param includeBackPressureAdvisory include the generic high back-pressure advisory
   * @return validation findings, or an empty string
   */
  public static String validateSizing(PSVSizingResult result, boolean isFireCase, boolean includeBackPressureAdvisory) {
    StringBuilder issues = new StringBuilder();

    // Check overpressure is appropriate
    if (isFireCase && result.getOverpressureFraction() < 0.21) {
      issues.append("Fire case should use 21% overpressure per API 521. ");
    }

    // Check back pressure
    if (includeBackPressureAdvisory && result.getBackPressureFraction() > 0.5) {
      issues.append("High back pressure (>50%) - consider balanced-bellows PSV. ");
    }

    // Check selected orifice is adequate
    issues.append(undersizedMessage(result.getRequiredAreaIn2(), result.getOrificeSelection()));

    // Check Kb factor
    if (result.getBackPressureCorrectionFactor() < 0.5) {
      issues.append("Severe Kb derating - review back pressure system. ");
    }

    return issues.toString();
  }

  /**
   * Validates that one standard orifice covers a liquid relief demand, and that the liquid is not too thick for the
   * viscosity correction.
   *
   * @param result liquid PSV sizing result to validate
   * @return validation message (empty if valid, otherwise describes the issue)
   */
  public static String validateSizing(LiquidPSVSizingResult result) {
    return undersizedMessage(result.getRequiredAreaIn2(), result.getOrificeSelection()) + viscosityLimitMessage(result);
  }

  /**
   * Warns when the viscosity correction is held at its lower limit. The equation then asks for a larger area than the
   * one reported.
   *
   * @param result liquid PSV sizing result
   * @return message ending with a space, or an empty text when the correction is inside its range
   */
  public static String viscosityLimitMessage(LiquidPSVSizingResult result) {
    if (!result.isViscosityCorrectionAtLimit()) {
      return "";
    }
    return String.format(Locale.ROOT,
        "The liquid is too viscous for the API 520 viscosity correction: Kv is held at its lower limit of %.1f, so the "
            + "required area can be too small. Use a capacity tested for this viscosity. ",
        MINIMUM_VISCOSITY_FACTOR);
  }

  /**
   * Describes a demand that one standard orifice cannot cover.
   *
   * @param requiredAreaIn2 required area of all valves together [in2]
   * @param selection orifice and number of valves
   * @return message ending with a space, or an empty text when one valve is enough
   */
  public static String undersizedMessage(double requiredAreaIn2, OrificeSelection selection) {
    if (selection.isSingleOrificeAdequate()) {
      return "";
    }
    if (selection.getNumberOfValves() == 1) {
      return String.format(Locale.ROOT,
          "Selected orifice %s is undersized. It provides %.4g in2 for %.4g in2 required. ", selection.getOrifice(),
          selection.getAreaIn2(), requiredAreaIn2);
    }
    return String
        .format(Locale.ROOT,
            "One valve is undersized: the required area of %.1f in2 is larger than the largest standard orifice "
                + "(T, 26 in2). At least %s valves in parallel are needed. ",
            requiredAreaIn2, selection.getArrangement());
  }

  /**
   * Gets the next larger standard orifice size.
   *
   * @param currentOrifice Current orifice letter designation
   * @return Next larger orifice letter, or "T" if already at maximum
   */
  public static String getNextLargerOrifice(String currentOrifice) {
    for (int i = 0; i < STANDARD_ORIFICE_LETTERS.length - 1; i++) {
      if (STANDARD_ORIFICE_LETTERS[i].equals(currentOrifice)) {
        return STANDARD_ORIFICE_LETTERS[i + 1];
      }
    }
    return "T";
  }

  /**
   * Gets the orifice area for a standard API 520 orifice designation.
   *
   * @param orifice Orifice letter designation (D, E, F, G, H, J, K, L, M, N, P, Q, R, T)
   * @return Orifice area [m²]
   */
  public static double getStandardOrificeArea(String orifice) {
    for (int i = 0; i < STANDARD_ORIFICE_LETTERS.length; i++) {
      if (STANDARD_ORIFICE_LETTERS[i].equals(orifice)) {
        return STANDARD_ORIFICE_AREAS_IN2[i] * M2_PER_IN2;
      }
    }
    throw new IllegalArgumentException("Unknown orifice designation: " + orifice);
  }

  // ============================================================================
  // LIQUID RELIEF SIZING - API 520 Section 5.8
  // ============================================================================

  /**
   * Result container for liquid PSV sizing calculations per API 520 Section 5.8.
   *
   * <p>
   * The recommended orifice, the selected area and the mass flow capacity describe one valve. When the demand is larger
   * than the largest standard orifice, {@link #getNumberOfValves()} gives the number of such valves in parallel.
   * </p>
   */
  public static final class LiquidPSVSizingResult {
    private final double requiredAreaM2;
    private final double requiredAreaIn2;
    private final double massFlowRate;
    private final double volumeFlowRate;
    private final String recommendedOrifice;
    private final double selectedAreaIn2;
    private final double kd;
    private final double kw;
    private final double kv;
    private final double reynoldsNumber;
    private final OrificeSelection selection;

    /**
     * Creates a liquid PSV sizing result for one supplied valve, retaining its area for the capacity calculation.
     *
     * @param requiredAreaM2 Required orifice area [m2]
     * @param requiredAreaIn2 Required orifice area [in2]
     * @param massFlowRate Mass flow rate [kg/s]
     * @param volumeFlowRate Volume flow rate [m3/s]
     * @param recommendedOrifice Recommended standard orifice letter
     * @param selectedAreaIn2 Selected standard orifice area [in2]
     * @param kd Discharge coefficient
     * @param kw Back pressure correction factor
     * @param kv Viscosity correction factor
     */
    public LiquidPSVSizingResult(double requiredAreaM2, double requiredAreaIn2, double massFlowRate,
        double volumeFlowRate, String recommendedOrifice, double selectedAreaIn2, double kd, double kw, double kv) {
      this(requiredAreaM2, requiredAreaIn2, massFlowRate, volumeFlowRate, recommendedOrifice, selectedAreaIn2, kd, kw,
          kv, NOT_GIVEN, suppliedOrifice(recommendedOrifice, selectedAreaIn2, requiredAreaIn2));
    }

    /**
     * Creates a liquid PSV sizing result with its orifice selection.
     *
     * @param requiredAreaM2 Required orifice area [m2]
     * @param requiredAreaIn2 Required orifice area [in2]
     * @param massFlowRate Mass flow rate [kg/s]
     * @param volumeFlowRate Volume flow rate [m3/s]
     * @param recommendedOrifice Recommended standard orifice letter
     * @param selectedAreaIn2 Selected standard orifice area [in2]
     * @param kd Discharge coefficient
     * @param kw Back pressure correction factor
     * @param kv Viscosity correction factor
     * @param reynoldsNumber Reynolds number in one selected orifice, behind the viscosity correction
     * @param selection Orifice and number of valves for the demand
     */
    private LiquidPSVSizingResult(double requiredAreaM2, double requiredAreaIn2, double massFlowRate,
        double volumeFlowRate, String recommendedOrifice, double selectedAreaIn2, double kd, double kw, double kv,
        double reynoldsNumber, OrificeSelection selection) {
      this.selection = selection;
      this.requiredAreaM2 = requiredAreaM2;
      this.requiredAreaIn2 = requiredAreaIn2;
      this.massFlowRate = massFlowRate;
      this.volumeFlowRate = volumeFlowRate;
      this.recommendedOrifice = recommendedOrifice;
      this.selectedAreaIn2 = selectedAreaIn2;
      this.kd = kd;
      this.kw = kw;
      this.kv = kv;
      this.reynoldsNumber = reynoldsNumber;
    }

    /**
     * Gets the required orifice area in m2.
     *
     * @return required area [m2]
     */
    public double getRequiredAreaM2() {
      return requiredAreaM2;
    }

    /**
     * Gets the required orifice area in in2.
     *
     * @return required area [in2]
     */
    public double getRequiredAreaIn2() {
      return requiredAreaIn2;
    }

    /**
     * Gets the mass flow capacity of one valve with the recommended orifice at relieving pressure.
     *
     * @return capacity of one valve [kg/s]
     */
    public double getMassFlowCapacity() {
      return selection.massFlowCapacityPerValve(massFlowRate);
    }

    /**
     * Gets the mass flow capacity of all recommended valves together.
     *
     * @return total capacity [kg/s]
     */
    public double getTotalMassFlowCapacity() {
      return selection.getNumberOfValves() * getMassFlowCapacity();
    }

    /**
     * Gets the number of equal valves in parallel that cover the demand.
     *
     * @return number of valves, 1 when one standard orifice is enough
     */
    public int getNumberOfValves() {
      return selection.getNumberOfValves();
    }

    /**
     * Checks whether one valve with the recommended orifice covers the required area.
     *
     * @return true when one valve is enough
     */
    public boolean isSingleOrificeAdequate() {
      return selection.isSingleOrificeAdequate();
    }

    /**
     * Gets the orifice selection behind this result.
     *
     * @return orifice and number of valves
     */
    public OrificeSelection getOrificeSelection() {
      return selection;
    }

    /**
     * Gets the required mass flow rate.
     *
     * @return mass flow rate [kg/s]
     */
    public double getMassFlowRate() {
      return massFlowRate;
    }

    /**
     * Gets the volume flow rate.
     *
     * @return volume flow rate [m3/s]
     */
    public double getVolumeFlowRate() {
      return volumeFlowRate;
    }

    /**
     * Gets the recommended standard orifice letter.
     *
     * @return orifice letter designation
     */
    public String getRecommendedOrifice() {
      return recommendedOrifice;
    }

    /**
     * Gets the selected standard orifice area in in2.
     *
     * @return selected area [in2]
     */
    public double getSelectedAreaIn2() {
      return selectedAreaIn2;
    }

    /**
     * Gets the discharge coefficient.
     *
     * @return discharge coefficient Kd
     */
    public double getDischargeCoefficient() {
      return kd;
    }

    /**
     * Gets the back pressure correction factor.
     *
     * @return back pressure correction Kw
     */
    public double getBackPressureCorrectionFactor() {
      return kw;
    }

    /**
     * Gets the viscosity correction factor. It is calculated from {@link #getReynoldsNumber()}.
     *
     * @return viscosity correction Kv
     */
    public double getViscosityCorrectionFactor() {
      return kv;
    }

    /**
     * Gets the Reynolds number behind the viscosity correction. It is the one for the flow through one valve and the
     * selected standard orifice {@link #getSelectedAreaIn2()}, as in API 520.
     *
     * @return Reynolds number, infinite when no viscosity was given, NaN for a result created from supplied factors
     */
    public double getReynoldsNumber() {
      return reynoldsNumber;
    }

    /**
     * Checks whether the viscosity correction is held at its lower limit. The real correction is then stronger, and the
     * required area can be too small.
     *
     * @return true when the liquid is too viscous for the correction
     */
    public boolean isViscosityCorrectionAtLimit() {
      return kv <= MINIMUM_VISCOSITY_FACTOR;
    }
  }

  /**
   * Calculates required PSV orifice area for liquid service per API 520 Section 5.8.
   *
   * <p>
   * Uses the API 520 liquid relief equation:
   * </p>
   *
   * <pre>
   * A = Q / (38 * Kd * Kw * Kv * Kp) * sqrt(G / (P1 - P2))
   * </pre>
   *
   * <p>
   * where Q is volume flow in US gpm, G is specific gravity, P1 is upstream relieving pressure [psig], and P2 is back
   * pressure [psig].
   * </p>
   *
   * <p>
   * The viscosity correction Kv depends on the Reynolds number in the standard orifice that is fitted, not in the
   * calculated area. The orifice is therefore selected without Kv first, Kv is calculated for that orifice, and the
   * next larger orifice is tried until the corrected area fits. For several valves the required area is the sum for all
   * valves, each with its own share of the flow.
   * </p>
   *
   * @param volumeFlowRate Volume flow rate at relieving conditions [m3/s]
   * @param liquidDensity Liquid density at relieving conditions [kg/m3]
   * @param setPressure PSV set pressure [Pa absolute]
   * @param overpressureFraction Overpressure fraction (0.10 or 0.25 for fire)
   * @param backPressure Downstream/back pressure [Pa absolute]
   * @param viscosity Dynamic viscosity [Pa*s], zero or less for no viscosity correction
   * @param isBalancedBellows true for balanced-bellows PSV
   * @return Liquid PSV sizing result
   * @throws IllegalArgumentException if an input is outside its physical range or more than 1000 valves are needed
   */
  public static LiquidPSVSizingResult calculateLiquidReliefArea(double volumeFlowRate, double liquidDensity,
      double setPressure, double overpressureFraction, double backPressure, double viscosity,
      boolean isBalancedBellows) {
    if (volumeFlowRate <= 0.0) {
      throw new IllegalArgumentException("Volume flow rate must be positive");
    }
    if (setPressure <= 0.0 || liquidDensity <= 0.0) {
      throw new IllegalArgumentException("Set pressure and density must be positive");
    }
    if (!Double.isFinite(viscosity)) {
      throw new IllegalArgumentException("Viscosity must be finite");
    }

    double waterDensity = 999.0;
    double specificGravity = liquidDensity / waterDensity;
    double relievingPressure = relievingPressurePa(setPressure, overpressureFraction);

    requireForwardPressure(relievingPressure, backPressure);

    // Convert to US customary for API 520 equation
    double QGpm = volumeFlowRate * 15850.3; // m3/s to US gpm

    // Discharge coefficient for liquid
    double kd = 0.65;

    // Back pressure correction factor (Kw)
    double kw = 1.0;
    if (isBalancedBellows) {
      double bpRatio = backPressure / relievingPressure;
      if (bpRatio > 0.5) {
        kw = 1.0 - 0.5 * (bpRatio - 0.5);
        kw = Math.max(kw, 0.1);
      }
    }

    double dp = (relievingPressure - backPressure) / 6894.76;

    // Overpressure correction (Kp)
    double kp = 1.0;
    if (overpressureFraction < 0.25) {
      kp = 0.6 + 4.0 * overpressureFraction; // Linear from 0.6 at 0% to 1.0 at 10%
      kp = Math.min(kp, 1.0);
    }

    // Area without viscosity correction. It is linear in the flow, so n valves need 1/n of it each.
    double inviscidAreaIn2 = QGpm / (38.0 * kd * kw * kp) * Math.sqrt(specificGravity / dp);
    OrificeSelection selection = selectLiquidOrifices(inviscidAreaIn2, volumeFlowRate, liquidDensity, viscosity);

    // Kv of the selected orifice, so that the reported factor, orifice and area belong together.
    int numberOfValves = selection.getNumberOfValves();
    double reynolds = orificeReynoldsNumber(volumeFlowRate / numberOfValves, liquidDensity, viscosity,
        selection.getAreaIn2());
    double kv = viscosityCorrectionFactor(reynolds);
    double aIn2 = inviscidAreaIn2 / kv;
    double aM2 = aIn2 * M2_PER_IN2;
    double massFlowRate = volumeFlowRate * liquidDensity;

    return new LiquidPSVSizingResult(aM2, aIn2, massFlowRate, volumeFlowRate, selection.getOrifice(),
        selection.getAreaIn2(), kd, kw, kv, reynolds, selection);
  }

  /**
   * Calculates the Reynolds number in an orifice, with the diameter of a circle of the same area.
   *
   * @param volumeFlowRate flow through the orifice [m3/s]
   * @param liquidDensity liquid density [kg/m3]
   * @param viscosity dynamic viscosity [Pa*s], zero or less when viscosity is ignored
   * @param areaIn2 orifice area [in2]
   * @return Reynolds number, infinite when viscosity is ignored
   */
  private static double orificeReynoldsNumber(double volumeFlowRate, double liquidDensity, double viscosity,
      double areaIn2) {
    if (viscosity <= 0.0) {
      return Double.POSITIVE_INFINITY;
    }
    double areaM2 = areaIn2 * M2_PER_IN2;
    double equivalentDiameter = Math.sqrt(4.0 * areaM2 / Math.PI);
    double velocity = volumeFlowRate / areaM2;
    return liquidDensity * velocity * equivalentDiameter / viscosity;
  }

  /**
   * Calculates the API 520 viscosity correction factor.
   *
   * @param reynolds Reynolds number in the selected orifice
   * @return correction factor Kv from 0.2 to 1
   */
  private static double viscosityCorrectionFactor(double reynolds) {
    if (reynolds >= INVISCID_REYNOLDS_NUMBER) {
      return 1.0;
    }
    // API 520 viscosity correction: Kv = (0.9935 + 2.878/Re^0.5 + 342.75/Re^1.5)^(-1)
    double rootReynolds = Math.sqrt(reynolds);
    double kv = 1.0 / (0.9935 + 2.878 / rootReynolds + 342.75 / (reynolds * rootReynolds));
    return Math.min(Math.max(kv, MINIMUM_VISCOSITY_FACTOR), 1.0);
  }

  /**
   * Selects the orifice and number of valves for liquid service.
   *
   * <p>
   * The search starts with the smallest number of valves that could pass the liquid without viscosity. When no standard
   * orifice is large enough after the viscosity correction, one more valve is tried. Each valve is sized for its own
   * share of the flow.
   * </p>
   *
   * @param inviscidAreaIn2 area for the full flow without viscosity correction [in2]
   * @param volumeFlowRate full volume flow [m3/s]
   * @param liquidDensity liquid density [kg/m3]
   * @param viscosity dynamic viscosity [Pa*s]
   * @return orifice and number of valves
   * @throws IllegalArgumentException if the area is not finite and positive, or needs an unrealistic number of valves
   */
  private static OrificeSelection selectLiquidOrifices(double inviscidAreaIn2, double volumeFlowRate,
      double liquidDensity, double viscosity) {
    int firstNumberOfValves = minimumNumberOfValves(inviscidAreaIn2);
    for (int valves = firstNumberOfValves; valves <= MAX_PARALLEL_VALVES; valves++) {
      OrificeSelection selection = selectViscousOrifice(valves, inviscidAreaIn2 / valves, volumeFlowRate / valves,
          liquidDensity, viscosity);
      if (selection != null) {
        return selection;
      }
    }
    throw new IllegalArgumentException(
        "Viscous relief demand needs more than " + MAX_PARALLEL_VALVES + " parallel valves. Check the input units.");
  }

  /**
   * Finds the smallest standard orifice that passes the flow of one valve after its own viscosity correction.
   *
   * <p>
   * The same flow has a lower Reynolds number in a larger orifice, so the required area grows a little with every step.
   * The sizes are tried in rising order. The first one that covers its own required area is the smallest that does, and
   * no iteration is needed.
   * </p>
   *
   * @param numberOfValves number of equal valves in parallel
   * @param inviscidAreaIn2 area of one valve without viscosity correction [in2]
   * @param volumeFlowRate flow through one valve [m3/s]
   * @param liquidDensity liquid density [kg/m3]
   * @param viscosity dynamic viscosity [Pa*s]
   * @return selection, or null when the largest standard orifice is too small
   */
  private static OrificeSelection selectViscousOrifice(int numberOfValves, double inviscidAreaIn2,
      double volumeFlowRate, double liquidDensity, double viscosity) {
    for (int i = 0; i < STANDARD_ORIFICE_AREAS_IN2.length; i++) {
      double orificeAreaIn2 = STANDARD_ORIFICE_AREAS_IN2[i];
      if (orificeAreaIn2 < inviscidAreaIn2 * (1.0 - AREA_ROUNDING_TOLERANCE)) {
        continue; // Too small even without viscosity, so its correction is not needed.
      }
      double kv = viscosityCorrectionFactor(
          orificeReynoldsNumber(volumeFlowRate, liquidDensity, viscosity, orificeAreaIn2));
      double requiredAreaIn2 = inviscidAreaIn2 / kv;
      if (orificeAreaIn2 >= requiredAreaIn2 * (1.0 - AREA_ROUNDING_TOLERANCE)) {
        return new OrificeSelection(numberOfValves, STANDARD_ORIFICE_LETTERS[i], orificeAreaIn2, requiredAreaIn2);
      }
    }
    return null;
  }

  // ============================================================================
  // TWO-PHASE RELIEF SIZING - API 520 Appendix D
  // ============================================================================

  /** Discharge coefficient used for two-phase relief. */
  public static final double TWO_PHASE_DISCHARGE_COEFFICIENT = 0.85;

  /**
   * Calculates the required relief area for gas and liquid together with the omega method (Leung 1986, API 520 Part I).
   *
   * <p>
   * The area is the mass flow divided by the discharge coefficient and the mass flux of an ideal nozzle. See
   * {@link OmegaMethodNozzle} for the equations. The inlet must be a mixture at boiling conditions, or liquid at its
   * boiling point. Liquid below its boiling point is not covered.
   * </p>
   *
   * @param massFlowRate Total two-phase mass flow rate [kg/s]
   * @param setPressure PSV set pressure [Pa absolute]
   * @param overpressureFraction Overpressure fraction
   * @param backPressure Back pressure [Pa absolute]
   * @param inletTemperature Inlet temperature [K]
   * @param gasFraction Mass fraction of gas at inlet conditions
   * @param gasDensity Gas density at inlet [kg/m3]
   * @param liquidDensity Liquid density at inlet [kg/m3]
   * @param latentHeat Latent heat of vaporization [J/kg]
   * @param liquidCp Liquid heat capacity [J/(kg*K)]
   * @return Required orifice area [m2]
   * @throws IllegalArgumentException if an input is outside its physical range
   */
  public static double calculateTwoPhaseReliefArea(double massFlowRate, double setPressure, double overpressureFraction,
      double backPressure, double inletTemperature, double gasFraction, double gasDensity, double liquidDensity,
      double latentHeat, double liquidCp) {
    if (!Double.isFinite(massFlowRate) || massFlowRate <= 0.0) {
      throw new IllegalArgumentException("Mass flow rate must be finite and greater than zero");
    }
    OmegaMethodNozzle nozzle = calculateTwoPhaseNozzle(setPressure, overpressureFraction, backPressure,
        inletTemperature, gasFraction, gasDensity, liquidDensity, latentHeat, liquidCp);
    return massFlowRate / (TWO_PHASE_DISCHARGE_COEFFICIENT * nozzle.getMassFlux());
  }

  /**
   * Calculates the nozzle flow behind {@link #calculateTwoPhaseReliefArea}, so that omega, the critical pressure ratio
   * and the mass flux can be checked.
   *
   * @param setPressure PSV set pressure [Pa absolute]
   * @param overpressureFraction Overpressure fraction
   * @param backPressure Back pressure [Pa absolute]
   * @param inletTemperature Inlet temperature [K]
   * @param gasFraction Mass fraction of gas at inlet conditions
   * @param gasDensity Gas density at inlet [kg/m3]
   * @param liquidDensity Liquid density at inlet [kg/m3]
   * @param latentHeat Latent heat of vaporization [J/kg]
   * @param liquidCp Liquid heat capacity [J/(kg*K)]
   * @return nozzle state at relieving pressure, without discharge coefficient
   * @throws IllegalArgumentException if an input is outside its physical range
   */
  public static OmegaMethodNozzle calculateTwoPhaseNozzle(double setPressure, double overpressureFraction,
      double backPressure, double inletTemperature, double gasFraction, double gasDensity, double liquidDensity,
      double latentHeat, double liquidCp) {
    double relievingPressure = relievingPressurePa(setPressure, overpressureFraction);
    requireForwardPressure(relievingPressure, backPressure);
    return OmegaMethodNozzle.calculate(relievingPressure, backPressure, inletTemperature, gasFraction, gasDensity,
        liquidDensity, latentHeat, liquidCp);
  }

  // ============================================================================
  // API 521 FIRE HEAT INPUT
  // ============================================================================

  /**
   * Calculates fire heat input per API 521 Table 4 for wetted surface.
   *
   * <p>
   * Uses Q = C1 * F * Aws^alpha with a fixed exponent of 0.82 and an environmental factor of one. The lower coefficient
   * requires both adequate drainage and prompt firefighting.
   * </p>
   *
   * @param wettedAreaM2 Wetted surface area [m2]
   * @param hasDrainage true if adequate drainage exists
   * @param hasFireFighting true if prompt firefighting is credited in the scenario
   * @return Heat absorption rate [W]
   */
  public static double calculateAPI521FireHeatInput(double wettedAreaM2, boolean hasDrainage, boolean hasFireFighting) {
    if (!Double.isFinite(wettedAreaM2) || wettedAreaM2 < 0.0) {
      throw new IllegalArgumentException("Wetted area must be finite and non-negative");
    }
    double coefficient = hasDrainage && hasFireFighting ? 21000.0 : 34500.0;
    return coefficient * Math.pow(wettedAreaM2 * 10.7639, 0.82) * 0.29307107;
  }
}

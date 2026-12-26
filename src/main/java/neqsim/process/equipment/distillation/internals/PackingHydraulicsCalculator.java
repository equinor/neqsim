package neqsim.process.equipment.distillation.internals;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Packing hydraulics calculator for packed distillation columns.
 *
 * <p>
 * Calculates hydraulic performance and HETP for random and structured packing using industry-standard correlations:
 * </p>
 * <ul>
 * <li>Flooding velocity — Eckert generalized correlation (GPDC chart)</li>
 * <li>Pressure drop — Robbins correlation, limited to the Kister and Gill pressure drop at flooding</li>
 * <li>HETP of random packing — Onda correlation for mass transfer coefficients, then HETP from HTU</li>
 * <li>HETP of structured packing — Kister rule of thumb, because Onda was made for random packing</li>
 * <li>Liquid distribution — minimum wetting rate check</li>
 * <li>Loading/flooding transition</li>
 * </ul>
 *
 * <p>
 * References: Eckert, J.S. Chem. Eng. Prog. (1970); Robbins, L.A. Chem. Eng. Prog. 87 (May 1991); Kister, H.Z. and
 * Gill, D.R. Chem. Eng. Prog. 87 (February 1991); Onda, K. J. Chem. Eng. Japan (1968); Kister, H.Z. "Distillation
 * Design" (1992).
 * </p>
 *
 * <p>
 * Results that are estimated, limited or outside the range of a correlation are listed by {@link #getWarnings()}.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class PackingHydraulicsCalculator implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(PackingHydraulicsCalculator.class);

  /** Gravitational acceleration [m/s2]. */
  private static final double GRAVITY = 9.81;

  /** Factor from kg/(m2.s) to lb/(h.ft2), the mass velocity unit of the Robbins correlation. */
  private static final double KG_M2S_TO_LB_HFT2 = 737.33812;

  /** Factor from kg/m3 to lb/ft3. */
  private static final double KG_M3_TO_LB_FT3 = 0.062427961;

  /** Factor from inches of water per foot of packing to Pa/m. */
  private static final double IN_H2O_PER_FT_TO_PA_PER_M = 817.22083;

  /** Feet per metre, used to convert a packing factor from 1/m to 1/ft. */
  private static final double FEET_PER_METRE = 3.28084;

  /** Highest Robbins liquid loading factor [lb/(h.ft2)] for which the correlation is recommended. */
  private static final double ROBBINS_MAX_LIQUID_LOADING = 20000.0;

  /** Ratio between calculated HETP and rule of thumb above which a warning is given. */
  private static final double HETP_WARNING_RATIO = 2.0;

  /** Basis text for HETP from the Onda mass transfer coefficients. */
  private static final String HETP_BASIS_ONDA = "Onda (1968) mass transfer";

  /** Basis text for HETP from a rule of thumb. */
  private static final String HETP_BASIS_RULE_OF_THUMB = "rule of thumb";

  // ======================== Packing specification ========================

  /** Packing category: "random" or "structured". */
  private String packingCategory = "random";

  /** Packing type name (e.g., "Pall-Ring-50", "Mellapak-250Y"). */
  private String packingName = "Pall-Ring-50";

  /** Packing specific surface area [m2/m3]. */
  private double specificSurfaceArea = 120.0;

  /** Packing void fraction (porosity) [-]. */
  private double voidFraction = 0.96;

  /** Packing factor Fp [m-1] (used in Eckert GPDC correlation). */
  private double packingFactor = 66.0;

  /** Nominal packing size [mm] (for random packing). */
  private double nominalSize = 50.0;

  /** Critical surface tension of packing material [N/m] (for Onda). */
  private double criticalSurfaceTension = 0.075; // Metal ≈ 0.075, ceramic ≈ 0.061, plastic ≈ 0.033

  // ======================== Column geometry ========================

  /** Column internal diameter [m]. */
  private double columnDiameter = 1.0;

  /** Packed bed height [m]. */
  private double packedHeight = 5.0;

  /** Design flooding fraction (typically 0.65-0.75 for packed columns). */
  private double designFloodFraction = 0.70;

  /**
   * Relative hydraulic capacity factor applied to the calculated flooding velocity. A value of 1.0 uses the base GPDC
   * correlation, while values above 1.0 represent a vendor-supported high-capacity packing rating.
   */
  private double hydraulicCapacityFactor = 1.0;

  // ======================== Operating conditions ========================

  /** Vapor mass flow rate [kg/s]. */
  private double vaporMassFlow = 0.0;

  /** Liquid mass flow rate [kg/s]. */
  private double liquidMassFlow = 0.0;

  /** Vapor density [kg/m3]. */
  private double vaporDensity = 1.0;

  /** Liquid density [kg/m3]. */
  private double liquidDensity = 800.0;

  /** Vapor viscosity [Pa.s]. */
  private double vaporViscosity = 1.0e-5;

  /** Liquid viscosity [Pa.s]. */
  private double liquidViscosity = 0.001;

  /** Liquid surface tension [N/m]. */
  private double surfaceTension = 0.02;

  /** Vapor diffusivity [m2/s]. */
  private double vaporDiffusivity = 1.0e-5;

  /** Liquid diffusivity [m2/s]. */
  private double liquidDiffusivity = 1.0e-9;

  // ======================== Calculated results ========================

  /** Flooding gas velocity [m/s]. */
  private double floodingVelocity = 0.0;

  /** Actual gas superficial velocity [m/s]. */
  private double actualVelocity = 0.0;

  /** Percent of flooding [%]. */
  private double percentFlood = 0.0;

  /** Pressure drop [Pa/m of packing]. */
  private double pressureDropPerMeter = 0.0;

  /** Total pressure drop [Pa]. */
  private double totalPressureDrop = 0.0;

  /** Volumetric gas-phase mass transfer coefficient kG*aw [1/s]. */
  private double kGa = 0.0;

  /** Volumetric liquid-phase mass transfer coefficient kL*aw [1/s]. */
  private double kLa = 0.0;

  /** Wetted specific area [m2/m3]. */
  private double wettedArea = 0.0;

  /** Height of a gas-phase transfer unit [m]. */
  private double htuG = 0.0;

  /** Height of a liquid-phase transfer unit [m]. */
  private double htuL = 0.0;

  /** Height of an overall gas-phase transfer unit [m]. */
  private double htuOG = 0.0;

  /** HETP — Height Equivalent to a Theoretical Plate [m]. */
  private double hetp = 0.0;

  /** HETP from the Onda mass transfer coefficients [m], NaN when it can not be calculated. */
  private double massTransferHetp = Double.NaN;

  /** HETP from the rule of thumb for the packing category [m]. */
  private double ruleOfThumbHetp = 0.0;

  /** Method behind the reported HETP. */
  private String hetpBasis = "";

  /** Warnings from the last calculation. */
  private List<String> warnings = new ArrayList<String>();

  /** Warnings about the input, given by the class that filled in the operating conditions. */
  private List<String> inputWarnings = new ArrayList<String>();

  /** Number of theoretical stages in packed height. */
  private double numberOfTheoreticalStages = 0.0;

  /** Minimum liquid wetting rate [m3/(m2.s)]. */
  private double minimumWettingRate = 0.0;

  /** Actual liquid superficial velocity [m/s]. */
  private double actualLiquidVelocity = 0.0;

  /** Wetting check: true if liquid rate exceeds minimum. */
  private boolean wettingOk = true;

  /** F-factor = u_v * sqrt(rho_v) [Pa^0.5]. */
  private double fsFactor = 0.0;

  /** Overall design verdict. */
  private boolean designOk = false;

  /**
   * Default constructor.
   */
  public PackingHydraulicsCalculator() {
    setPackingSpecification(PackingSpecificationLibrary.require("Pall-Ring-50"));
  }

  /**
   * Perform all packing hydraulic calculations.
   *
   * <p>
   * Call after setting packing specs and operating conditions. Results available through getters.
   * </p>
   */
  public void calculate() {
    resetResults();
    calculateFloodingVelocity();
    calculateActualVelocity();
    calculatePressureDrop();
    calculateMassTransfer();
    calculateHETP();
    calculateWettingCheck();
    assessDesign();
  }

  /**
   * Clear the results of an earlier calculation, so that a calculator that is used again never reports old numbers.
   */
  private void resetResults() {
    warnings = new ArrayList<String>(inputWarnings);
    percentFlood = 0.0;
    fsFactor = 0.0;
    actualLiquidVelocity = 0.0;
    kGa = 0.0;
    kLa = 0.0;
    wettedArea = 0.0;
    htuG = 0.0;
    htuL = 0.0;
    htuOG = 0.0;
    massTransferHetp = Double.NaN;
  }

  /**
   * Add a warning to the result.
   *
   * <p>
   * The log only gets it at debug level, because iterative columns rate the packing many times in one solve.
   * </p>
   *
   * @param message warning text
   */
  private void warn(String message) {
    warnings.add(message);
    logger.debug("{}: {}", packingName, message);
  }

  /**
   * Add a warning about the input that is repeated in the result of every calculation.
   *
   * @param message warning text
   */
  void addInputWarning(String message) {
    inputWarnings.add(message);
  }

  /**
   * Calculate flooding velocity using the Eckert Generalized Pressure Drop Correlation (GPDC).
   *
   * <p>
   * The GPDC relates the flow parameter FLV to the capacity parameter Y at flooding. The Sherwood/Leva/Eckert chart is
   * fitted with a polynomial in log-log space.
   * </p>
   */
  private void calculateFloodingVelocity() {
    // Flow parameter
    double flv = 0.0;
    if (vaporMassFlow > 0) {
      flv = (liquidMassFlow / vaporMassFlow) * Math.sqrt(vaporDensity / liquidDensity);
    }
    flv = Math.max(flv, 0.005);
    flv = Math.min(flv, 5.0);

    // GPDC flooding line: Y_flood = f(FLV)
    // Y = u_v^2 * Fp * rho_v / (g * (rho_L - rho_v)) * (mu_L/mu_water)^0.1
    // At flooding, log10(Y_flood) = a0 + a1*X + a2*X^2 + a3*X^3
    // where X = log10(FLV)
    // Coefficients from Kister/Eckert flooding fit:
    double x = Math.log10(flv);
    double logYflood = -1.668 - 1.085 * x - 0.297 * x * x;

    double yFlood = Math.pow(10.0, logYflood);

    // Solve for u_v_flood from Y
    double rhoFactor = vaporDensity / (GRAVITY * (liquidDensity - vaporDensity));
    double muFactor = Math.pow(liquidViscosity / 0.001, 0.1); // Reference: water viscosity

    double uFloodSq = yFlood / (packingFactor * rhoFactor * muFactor);
    floodingVelocity = Math.sqrt(Math.max(uFloodSq, 0.0)) * hydraulicCapacityFactor;
  }

  /**
   * Calculate actual velocity and percent flooding.
   */
  private void calculateActualVelocity() {
    double columnArea = Math.PI / 4.0 * columnDiameter * columnDiameter;
    if (columnArea <= 0 || vaporDensity <= 0) {
      actualVelocity = 0.0;
      return;
    }

    actualVelocity = (vaporMassFlow / vaporDensity) / columnArea;
    fsFactor = actualVelocity * Math.sqrt(vaporDensity);

    if (floodingVelocity > 0) {
      percentFlood = (actualVelocity / floodingVelocity) * 100.0;
    }

    actualLiquidVelocity = (liquidMassFlow / liquidDensity) / columnArea;
  }

  /**
   * Calculate the pressure drop of the irrigated packing.
   *
   * <p>
   * The Robbins correlation is used up to the point where it reaches the pressure drop at flooding of Kister and Gill.
   * A bed can not hold more than that before it floods, and Robbins rises with the eighth power of the gas rate there.
   * The limit is therefore the better estimate close to flooding. A warning tells when it is used.
   * </p>
   */
  private void calculatePressureDrop() {
    double columnArea = Math.PI / 4.0 * columnDiameter * columnDiameter;
    double robbins = calculateRobbinsPressureDrop(vaporMassFlow / columnArea, liquidMassFlow / columnArea);
    double atFlooding = calculateFloodingPressureDrop();

    if (percentFlood > 100.0) {
      pressureDropPerMeter = atFlooding;
      warn(String.format(Locale.ROOT,
          "The bed is flooded (%.0f %% of flooding). The pressure drop %.0f Pa/m is for the flooding point and too low",
          percentFlood, atFlooding));
    } else if (robbins > atFlooding) {
      pressureDropPerMeter = atFlooding;
      warn(String.format(Locale.ROOT,
          "The Robbins pressure drop %.0f Pa/m is above the value at flooding, so %.0f Pa/m is used (Kister and Gill)",
          robbins, atFlooding));
    } else {
      pressureDropPerMeter = robbins;
    }
    totalPressureDrop = pressureDropPerMeter * packedHeight;
  }

  /**
   * Calculate the pressure drop with the correlation of Robbins (1991).
   *
   * <p>
   * With the loading factors Gf = G (0.075 / rhoV)^0.5 (Fpd / 20)^0.5 and Lf = L (62.4 / rhoL) (Fpd / 20)^0.5 muL^0.1
   * the pressure drop in inches of water per foot of packing is dP = x + 0.4 (Lf / 20000)^0.1 x^4, where x = 7.4e-8
   * Gf^2 10^(2.7e-5 Lf). The first term is the pressure drop of the gas through the wetted bed. The second term is the
   * extra pressure drop from the liquid that the gas holds back when the bed gets close to flooding.
   * </p>
   *
   * <p>
   * The correlation has its own US units: mass velocities in lb/(h.ft2), densities in lb/ft3, viscosity in cP and the
   * packing factor in 1/ft. The packing factor of the flooding correlation is used for the dry packing factor Fpd.
   * </p>
   *
   * @param vaporMassVelocity vapor mass velocity based on the empty column [kg/(m2.s)]
   * @param liquidMassVelocity liquid mass velocity based on the empty column [kg/(m2.s)]
   * @return pressure drop [Pa/m]
   */
  private double calculateRobbinsPressureDrop(double vaporMassVelocity, double liquidMassVelocity) {
    double packingTerm = Math.sqrt(packingFactor / FEET_PER_METRE / 20.0);
    double gasLoading = vaporMassVelocity * KG_M2S_TO_LB_HFT2 * Math.sqrt(0.075 / (vaporDensity * KG_M3_TO_LB_FT3))
        * packingTerm;
    double liquidLoading = liquidMassVelocity * KG_M2S_TO_LB_HFT2 * 62.4 / (liquidDensity * KG_M3_TO_LB_FT3)
        * packingTerm * Math.pow(liquidViscosity * 1000.0, 0.1);
    if (liquidLoading > ROBBINS_MAX_LIQUID_LOADING) {
      warn("The liquid load is above the range of the Robbins correlation, so the pressure drop is uncertain");
    }
    double wettedBedTerm = 7.4e-8 * gasLoading * gasLoading * Math.pow(10.0, 2.7e-5 * liquidLoading);
    double liquidHoldupTerm = 0.4 * Math.pow(liquidLoading / 20000.0, 0.1) * Math.pow(wettedBedTerm, 4.0);
    return (wettedBedTerm + liquidHoldupTerm) * IN_H2O_PER_FT_TO_PA_PER_M;
  }

  /**
   * Calculate the pressure drop at flooding with the correlation of Kister and Gill (1991).
   *
   * <p>
   * The pressure drop at flooding is 0.12 Fp^0.7 inches of water per foot, with the packing factor Fp in 1/ft. It is
   * constant, 2 inches of water per foot, for small packings with a packing factor above 60 1/ft.
   * </p>
   *
   * @return pressure drop at flooding [Pa/m]
   */
  private double calculateFloodingPressureDrop() {
    double inchesOfWaterPerFoot = Math.min(0.12 * Math.pow(packingFactor / FEET_PER_METRE, 0.7), 2.0);
    return inchesOfWaterPerFoot * IN_H2O_PER_FT_TO_PA_PER_M;
  }

  /**
   * Calculate mass transfer coefficients using the Onda correlation.
   *
   * <p>
   * The Onda correlation (1968) predicts gas and liquid phase mass transfer coefficients and the effective wetted area
   * for random packings. For structured packing the coefficients are a rough estimate, based on the hydraulic diameter.
   * </p>
   */
  private void calculateMassTransfer() {
    double columnArea = Math.PI / 4.0 * columnDiameter * columnDiameter;
    if (columnArea <= 0) {
      return;
    }

    // Superficial mass velocities [kg/(m2.s)]
    double gV = vaporMassFlow / columnArea;
    double gL = liquidMassFlow / columnArea;
    if (gV <= 0 || gL <= 0) {
      return;
    }

    // Liquid superficial velocity [m/s]
    double uL = gL / liquidDensity;

    // === Wetted area (Onda) ===
    // aw/a = 1 - exp(-1.45 * (sigma_c/sigma)^0.75 * (uL*a*rhoL/(muL*g))^0.1
    // * (uL^2*a/g)^(-0.05) * (uL^2*rhoL/(sigma*a))^0.2)
    double reL = uL * liquidDensity / (liquidViscosity * specificSurfaceArea); // Modified Re_L
    double frL = uL * uL * specificSurfaceArea / GRAVITY;
    double weL = uL * uL * liquidDensity / (surfaceTension * specificSurfaceArea);
    double sigmaRatio = criticalSurfaceTension / surfaceTension;

    double exponent = -1.45 * Math.pow(sigmaRatio, 0.75) * Math.pow(reL, 0.1) * Math.pow(frL, -0.05)
        * Math.pow(weL, 0.2);
    double awRatio = 1.0 - Math.exp(exponent);
    awRatio = Math.max(awRatio, 0.2);
    awRatio = Math.min(awRatio, 1.0);
    wettedArea = awRatio * specificSurfaceArea;

    // === Gas-phase mass transfer coefficient (Onda) ===
    // kG / (a * D_G) = C * (G_V / (a * mu_V))^0.7 * (mu_V / (rho_V * D_G))^(1/3) * (a * dp)^(-2)
    // where kG is a velocity [m/s]. Multiplied by the wetted area it becomes kG*aw [1/s].
    double reV = gV / (specificSurfaceArea * vaporViscosity);
    double scV = vaporViscosity / (vaporDensity * vaporDiffusivity);
    double dp = getEffectivePackingDiameter();

    // Onda found a lower constant for packings of 15 mm and smaller
    double ondaConstant = dp > 0.015 ? 5.23 : 2.0;
    double gasFilmCoefficient = ondaConstant * vaporDiffusivity / (specificSurfaceArea * dp * dp) * Math.pow(reV, 0.7)
        * Math.pow(scV, 1.0 / 3.0);
    kGa = gasFilmCoefficient * wettedArea;

    // === Liquid-phase mass transfer coefficient (Onda) ===
    // kL * (rho_L / (mu_L * g))^(1/3) = 0.0051 * (L/(aw*mu_L))^(2/3) * (mu_L/(rho_L*D_L))^(-1/2) *
    // (a*dp)^0.4
    double reL2 = gL / (wettedArea * liquidViscosity);
    double scL = liquidViscosity / (liquidDensity * liquidDiffusivity);

    double lhsFactor = Math.pow(liquidDensity / (liquidViscosity * GRAVITY), 1.0 / 3.0);
    kLa = 0.0051 * Math.pow(reL2, 2.0 / 3.0) * Math.pow(scL, -0.5) * Math.pow(specificSurfaceArea * dp, 0.4)
        / lhsFactor;
    kLa = kLa * wettedArea; // volumetric coefficient [1/s]
  }

  /**
   * Calculate HETP and the number of theoretical stages.
   *
   * <p>
   * Random packing gets the HETP from the Onda mass transfer coefficients. Structured packing gets the rule of thumb,
   * because Onda has no data for it and gives a too low HETP. Both values are kept, and a warning tells when they
   * differ by more than a factor of two. The result is never cut to the rule of thumb.
   * </p>
   */
  private void calculateHETP() {
    ruleOfThumbHetp = estimateHETP();
    massTransferHetp = calculateMassTransferHetp();

    boolean massTransferAvailable = massTransferHetp > 0.0 && !Double.isInfinite(massTransferHetp);
    if ("structured".equalsIgnoreCase(packingCategory)) {
      hetp = ruleOfThumbHetp;
      hetpBasis = HETP_BASIS_RULE_OF_THUMB;
    } else if (massTransferAvailable) {
      hetp = massTransferHetp;
      hetpBasis = HETP_BASIS_ONDA;
      warnWhenHetpDiffersFromRuleOfThumb();
    } else {
      hetp = ruleOfThumbHetp;
      hetpBasis = HETP_BASIS_RULE_OF_THUMB;
      warn("HETP is a rule of thumb, because the flows or properties for mass transfer are not positive");
    }
    numberOfTheoreticalStages = packedHeight / hetp;
  }

  /**
   * Calculate HETP from the heights of the gas and liquid transfer units.
   *
   * <p>
   * The two film resistances are in series, so HTU_OG = HTU_G + lambda * HTU_L, and HETP = HTU_OG * ln(lambda) /
   * (lambda - 1). The stripping factor lambda = m * G / L is close to 1 on average in a distillation column. For
   * lambda = 1 the last factor is 1, and HETP = HTU_G + HTU_L.
   * </p>
   *
   * @return HETP [m], or NaN when flows or coefficients are not positive
   */
  private double calculateMassTransferHetp() {
    double columnArea = Math.PI / 4.0 * columnDiameter * columnDiameter;
    if (!(kGa > 0.0 && kLa > 0.0)) {
      return Double.NaN;
    }
    // Height of a transfer unit = superficial velocity [m/s] / volumetric coefficient [1/s]
    htuG = vaporMassFlow / columnArea / vaporDensity / kGa;
    htuL = liquidMassFlow / columnArea / liquidDensity / kLa;
    htuOG = htuG + htuL;
    return htuOG;
  }

  /**
   * Warn when the calculated HETP and the rule of thumb disagree by more than a factor of two.
   */
  private void warnWhenHetpDiffersFromRuleOfThumb() {
    double ratio = Math.max(massTransferHetp / ruleOfThumbHetp, ruleOfThumbHetp / massTransferHetp);
    if (ratio > HETP_WARNING_RATIO) {
      warn(String.format(Locale.ROOT,
          "HETP is %.2f m from Onda and %.2f m from the rule of thumb. Check it with supplier data", massTransferHetp,
          ruleOfThumbHetp));
    }
  }

  /**
   * Estimate HETP from empirical rules of thumb.
   *
   * <p>
   * The rules are for organic liquids with a low surface tension. Water-rich liquids can need a clearly higher bed.
   * </p>
   *
   * @return estimated HETP [m]
   */
  private double estimateHETP() {
    if ("structured".equalsIgnoreCase(packingCategory)) {
      // Structured packing: HETP ≈ 100/a + 0.1 (Kister rule)
      double hetpEst = 100.0 / specificSurfaceArea + 0.1;
      return Math.max(hetpEst, 0.15);
    } else {
      // Random packing: HETP ≈ 0.12 + 0.012 * dp (mm) per Kister/Strigle rules
      // Typical: 25mm Pall Ring → 0.42m, 50mm Pall Ring → 0.72m
      double hetpEst = 0.12 + 0.012 * nominalSize;
      if (columnDiameter > 1.0) {
        hetpEst *= (1.0 + 0.1 * (columnDiameter - 1.0));
      }
      return Math.max(hetpEst, 0.15);
    }
  }

  /**
   * Get effective packing diameter for mass-transfer correlations.
   *
   * <p>
   * Random packings normally provide a nominal size. Structured packings often do not, so an equivalent hydraulic
   * diameter {@code 4 epsilon / a} is used as a finite fallback.
   * </p>
   *
   * @return effective packing diameter in metres
   */
  private double getEffectivePackingDiameter() {
    if (nominalSize > 0.0) {
      return nominalSize / 1000.0;
    }
    if (specificSurfaceArea > 0.0 && voidFraction > 0.0) {
      return Math.max(4.0 * voidFraction / specificSurfaceArea, 1.0e-4);
    }
    return 0.025;
  }

  /**
   * Check minimum liquid wetting rate.
   */
  private void calculateWettingCheck() {
    // Minimum wetting rate: MWR = 1.5e-5 m3/(m2.s) for unglazed ceramic
    // MWR = 5e-5 for metal, plastic
    if ("structured".equalsIgnoreCase(packingCategory)) {
      minimumWettingRate = 2.5e-5; // m3/(m2.s) — structured more sensitive
    } else {
      minimumWettingRate = 5.0e-5; // m3/(m2.s) — random packing typical
    }

    double columnArea = Math.PI / 4.0 * columnDiameter * columnDiameter;
    double actualRate = 0.0;
    if (columnArea > 0 && liquidDensity > 0 && specificSurfaceArea > 0) {
      actualRate = (liquidMassFlow / liquidDensity) / (columnArea * specificSurfaceArea);
    }

    wettingOk = actualRate >= minimumWettingRate;
    if (!wettingOk) {
      logger.warn("Liquid rate below minimum wetting rate for packing. " + "Actual: " + actualRate + " m3/(m2.s), Min: "
          + minimumWettingRate);
    }
  }

  /**
   * Assess overall design.
   */
  private void assessDesign() {
    designOk = wettingOk && percentFlood >= 40.0 && percentFlood <= 80.0;
    if (!designOk) {
      StringBuilder sb = new StringBuilder("Packing hydraulics issues: ");
      if (!wettingOk) {
        sb.append("[WETTING: liquid rate below minimum for packing] ");
      }
      if (percentFlood > 80.0) {
        sb.append("[FLOODING: > 80% of packing flood, increase diameter] ");
      }
      if (percentFlood < 40.0) {
        sb.append("[LOW LOAD: < 40% flood, column oversized] ");
      }
      logger.warn(sb.toString());
    }
  }

  /**
   * Size column diameter for packed column at the design flood fraction.
   *
   * @return required column diameter [m]
   */
  public double sizeColumnDiameter() {
    double trialDia = 1.0;
    columnDiameter = trialDia;
    calculateFloodingVelocity();

    double vaporVolFlow = vaporMassFlow / Math.max(vaporDensity, 0.01);
    double uDesign = floodingVelocity * designFloodFraction;
    if (uDesign <= 0) {
      return 1.0;
    }

    double requiredArea = vaporVolFlow / uDesign;
    double reqDiameter = Math.sqrt(4.0 * requiredArea / Math.PI);

    // Round up to standard
    columnDiameter = roundToStandardDiameter(reqDiameter);
    return columnDiameter;
  }

  /**
   * Round diameter to nearest standard vessel size.
   *
   * @param diameter raw diameter [m]
   * @return standard diameter [m]
   */
  private double roundToStandardDiameter(double diameter) {
    double[] standardSizes = {0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9, 1.0, 1.1, 1.2, 1.4, 1.5, 1.6, 1.8, 2.0, 2.2, 2.4, 2.6,
        2.8, 3.0, 3.2, 3.4, 3.6, 3.8, 4.0, 4.5, 5.0, 5.5, 6.0, 7.0, 8.0};
    for (double stdSize : standardSizes) {
      if (stdSize >= diameter) {
        return stdSize;
      }
    }
    return Math.ceil(diameter * 2.0) / 2.0;
  }

  // ========================== Packing Presets ==========================

  /**
   * Set packing to a standard random packing type.
   *
   * <p>
   * Supported presets are provided by {@link PackingSpecificationLibrary}. The old hard-coded names remain available,
   * and additional entries can be supplied through {@code designdata/Packing.csv}.
   * </p>
   *
   * @param preset packing name preset
   * @throws IllegalArgumentException if the name is not registered
   */
  public void setPackingPreset(String preset) {
    setPackingSpecification(PackingSpecificationLibrary.require(preset));
  }

  /**
   * Set packing to a standard structured packing type.
   *
   * <p>
   * Supported presets are provided by {@link PackingSpecificationLibrary}. The old hard-coded names remain available,
   * and additional entries can be supplied through {@code designdata/Packing.csv}.
   * </p>
   *
   * @param preset structured packing name preset
   * @throws IllegalArgumentException if the name is not registered
   */
  public void setStructuredPackingPreset(String preset) {
    setPackingSpecification(PackingSpecificationLibrary.require(preset));
  }

  /**
   * Apply a reusable packing specification.
   *
   * @param specification packing specification to apply
   * @throws IllegalArgumentException if the specification is null
   */
  public void setPackingSpecification(PackingSpecification specification) {
    if (specification == null) {
      throw new IllegalArgumentException("packing specification can not be null");
    }
    packingCategory = specification.getCategory();
    packingName = specification.getName();
    specificSurfaceArea = specification.getSpecificSurfaceArea();
    voidFraction = specification.getVoidFraction();
    packingFactor = specification.getPackingFactor();
    nominalSize = specification.getNominalSizeMm();
    criticalSurfaceTension = specification.getCriticalSurfaceTension();
  }

  // ========================== Getters and Setters ==========================

  /**
   * Get packing category ("random" or "structured").
   *
   * @return packing category
   */
  public String getPackingCategory() {
    return packingCategory;
  }

  /**
   * Set packing category.
   *
   * @param category "random" or "structured"
   */
  public void setPackingCategory(String category) {
    this.packingCategory = category;
  }

  /**
   * Get packing name.
   *
   * @return packing name
   */
  public String getPackingName() {
    return packingName;
  }

  /**
   * Set packing name.
   *
   * @param name packing name
   */
  public void setPackingName(String name) {
    this.packingName = name;
  }

  /**
   * Get specific surface area [m2/m3].
   *
   * @return specific surface area
   */
  public double getSpecificSurfaceArea() {
    return specificSurfaceArea;
  }

  /**
   * Set specific surface area [m2/m3].
   *
   * @param area specific surface area
   */
  public void setSpecificSurfaceArea(double area) {
    this.specificSurfaceArea = area;
  }

  /**
   * Get void fraction (porosity).
   *
   * @return void fraction
   */
  public double getVoidFraction() {
    return voidFraction;
  }

  /**
   * Set void fraction.
   *
   * @param fraction void fraction
   */
  public void setVoidFraction(double fraction) {
    this.voidFraction = fraction;
  }

  /**
   * Get packing factor [m-1].
   *
   * @return packing factor
   */
  public double getPackingFactor() {
    return packingFactor;
  }

  /**
   * Set packing factor [m-1].
   *
   * @param factor packing factor
   */
  public void setPackingFactor(double factor) {
    this.packingFactor = factor;
  }

  /**
   * Set nominal packing size [mm].
   *
   * @param size nominal size
   */
  public void setNominalSize(double size) {
    this.nominalSize = size;
  }

  /**
   * Set critical surface tension of packing material [N/m].
   *
   * @param tension critical surface tension
   */
  public void setCriticalSurfaceTension(double tension) {
    this.criticalSurfaceTension = tension;
  }

  /**
   * Set column diameter [m].
   *
   * @param diameter column diameter
   */
  public void setColumnDiameter(double diameter) {
    this.columnDiameter = diameter;
  }

  /**
   * Get column diameter [m].
   *
   * @return column diameter
   */
  public double getColumnDiameter() {
    return columnDiameter;
  }

  /**
   * Set packed bed height [m].
   *
   * @param height packed height
   */
  public void setPackedHeight(double height) {
    this.packedHeight = height;
  }

  /**
   * Get packed bed height [m].
   *
   * @return packed height
   */
  public double getPackedHeight() {
    return packedHeight;
  }

  /**
   * Set design flooding fraction (typical 0.65-0.75).
   *
   * @param fraction design flooding fraction
   */
  public void setDesignFloodFraction(double fraction) {
    this.designFloodFraction = fraction;
  }

  /**
   * Set the relative hydraulic capacity factor applied to the packing flooding velocity.
   *
   * <p>
   * Keep the default value of 1.0 for the base correlation. Values such as 1.20 or 1.30 should only be used when the
   * selected packing vendor supplies a defensible capacity rating for the relevant service and pressure range.
   * </p>
   *
   * @param factor positive relative capacity factor
   * @throws IllegalArgumentException if the factor is not positive and finite
   */
  public void setHydraulicCapacityFactor(double factor) {
    if (!Double.isFinite(factor) || factor <= 0.0) {
      throw new IllegalArgumentException("hydraulic capacity factor must be positive and finite");
    }
    this.hydraulicCapacityFactor = factor;
  }

  /**
   * Get the relative hydraulic capacity factor applied to the flooding velocity.
   *
   * @return relative hydraulic capacity factor
   */
  public double getHydraulicCapacityFactor() {
    return hydraulicCapacityFactor;
  }

  /**
   * Set vapor mass flow [kg/s].
   *
   * @param flow vapor mass flow
   */
  public void setVaporMassFlow(double flow) {
    this.vaporMassFlow = flow;
  }

  /**
   * Set liquid mass flow [kg/s].
   *
   * @param flow liquid mass flow
   */
  public void setLiquidMassFlow(double flow) {
    this.liquidMassFlow = flow;
  }

  /**
   * Set vapor density [kg/m3].
   *
   * @param density vapor density
   */
  public void setVaporDensity(double density) {
    this.vaporDensity = density;
  }

  /**
   * Set liquid density [kg/m3].
   *
   * @param density liquid density
   */
  public void setLiquidDensity(double density) {
    this.liquidDensity = density;
  }

  /**
   * Set vapor viscosity [Pa.s].
   *
   * @param viscosity vapor viscosity
   */
  public void setVaporViscosity(double viscosity) {
    this.vaporViscosity = viscosity;
  }

  /**
   * Set liquid viscosity [Pa.s].
   *
   * @param viscosity liquid viscosity
   */
  public void setLiquidViscosity(double viscosity) {
    this.liquidViscosity = viscosity;
  }

  /**
   * Set liquid surface tension [N/m].
   *
   * @param tension surface tension
   */
  public void setSurfaceTension(double tension) {
    this.surfaceTension = tension;
  }

  /**
   * Set vapor diffusivity [m2/s].
   *
   * @param diffusivity vapor diffusivity
   */
  public void setVaporDiffusivity(double diffusivity) {
    this.vaporDiffusivity = diffusivity;
  }

  /**
   * Set liquid diffusivity [m2/s].
   *
   * @param diffusivity liquid diffusivity
   */
  public void setLiquidDiffusivity(double diffusivity) {
    this.liquidDiffusivity = diffusivity;
  }

  // ========================== Result Getters ==========================

  /**
   * Get flooding velocity [m/s].
   *
   * @return flooding velocity
   */
  public double getFloodingVelocity() {
    return floodingVelocity;
  }

  /**
   * Get actual gas superficial velocity [m/s].
   *
   * @return actual velocity
   */
  public double getActualVelocity() {
    return actualVelocity;
  }

  /**
   * Get percent of flooding.
   *
   * @return percent flood
   */
  public double getPercentFlood() {
    return percentFlood;
  }

  /**
   * Get pressure drop per meter of packing [Pa/m].
   *
   * @return pressure drop per meter
   */
  public double getPressureDropPerMeter() {
    return pressureDropPerMeter;
  }

  /**
   * Get total pressure drop [Pa].
   *
   * @return total pressure drop
   */
  public double getTotalPressureDrop() {
    return totalPressureDrop;
  }

  /**
   * Get HETP [m]. {@link #getHetpBasis()} tells which method it comes from.
   *
   * @return height equivalent to a theoretical plate
   */
  public double getHETP() {
    return hetp;
  }

  /**
   * Get HETP from the Onda mass transfer coefficients [m]. For structured packing this is only a rough lower estimate.
   *
   * @return HETP from mass transfer, or NaN when it could not be calculated
   */
  public double getMassTransferHETP() {
    return massTransferHetp;
  }

  /**
   * Get HETP from the rule of thumb for the packing category [m].
   *
   * @return HETP from the rule of thumb
   */
  public double getRuleOfThumbHETP() {
    return ruleOfThumbHetp;
  }

  /**
   * Get the method behind the value from {@link #getHETP()}.
   *
   * @return "Onda (1968) mass transfer" or "rule of thumb"
   */
  public String getHetpBasis() {
    return hetpBasis;
  }

  /**
   * Get warnings from the last calculation, for example a limited pressure drop or an estimated HETP.
   *
   * @return unmodifiable list of warnings, empty when there are none
   */
  public List<String> getWarnings() {
    return Collections.unmodifiableList(warnings);
  }

  /**
   * Get number of theoretical stages in the packed bed.
   *
   * @return number of theoretical stages
   */
  public double getNumberOfTheoreticalStages() {
    return numberOfTheoreticalStages;
  }

  /**
   * Get gas-phase mass transfer coefficient [1/s].
   *
   * @return kG*a
   */
  public double getKGa() {
    return kGa;
  }

  /**
   * Get liquid-phase mass transfer coefficient [1/s].
   *
   * @return kL*a
   */
  public double getKLa() {
    return kLa;
  }

  /**
   * Get wetted specific area [m2/m3].
   *
   * @return wetted area
   */
  public double getWettedArea() {
    return wettedArea;
  }

  /**
   * Get HTU_G [m].
   *
   * @return gas-phase height of transfer unit
   */
  public double getHtuG() {
    return htuG;
  }

  /**
   * Get HTU_L [m].
   *
   * @return liquid-phase height of transfer unit
   */
  public double getHtuL() {
    return htuL;
  }

  /**
   * Get HTU_OG [m].
   *
   * @return overall gas-phase height of transfer unit
   */
  public double getHtuOG() {
    return htuOG;
  }

  /**
   * Get F-factor [Pa^0.5].
   *
   * @return F-factor
   */
  public double getFsFactor() {
    return fsFactor;
  }

  /**
   * Check if wetting is adequate.
   *
   * @return true if above minimum wetting rate
   */
  public boolean isWettingOk() {
    return wettingOk;
  }

  /**
   * Check if overall design is feasible.
   *
   * @return true if all checks pass
   */
  public boolean isDesignOk() {
    return designOk;
  }
}

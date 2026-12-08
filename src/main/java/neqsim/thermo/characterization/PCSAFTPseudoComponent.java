package neqsim.thermo.characterization;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPCSAFT;

/**
 * A large or complex molecule described by its PC-SAFT segment parameters.
 *
 * <p>
 * Asphaltenes, resins, polymers and oligomeric production chemicals have no usable critical point, so the cubic
 * equation of state route through critical temperature, critical pressure and acentric factor does not apply to them.
 * PC-SAFT describes such a molecule as a chain of {@code m} spherical segments of diameter {@code sigma} that attract
 * each other with the energy {@code epsilon/k}. This class holds those three parameters with their molar mass and
 * source, and adds the molecule to a {@link SystemPCSAFT} fluid.
 * </p>
 *
 * <p>
 * Two published group correlations are provided for petroleum fractions: {@link #saturates(String, double)} and
 * {@link #aromaticsResins(String, double, double)}. Asphaltene and additive parameters are specific to the material and
 * have to come from a fit to measured data, see {@link #of(String, double, double, double, double, String)}.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class PCSAFTPseudoComponent implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Avogadro constant in 1/mol. */
  private static final double AVOGADRO = 6.02214076e23;

  /** Universal gas constant in J/(mol K). */
  private static final double GAS_CONSTANT = 8.314462618;

  /** Component name without the pseudo-component suffix. */
  private final String name;

  /** Molar mass in g/mol. */
  private final double molarMassGPerMol;

  /** Number of segments per molecule. */
  private final double segmentNumber;

  /** Segment diameter in angstrom. */
  private final double segmentDiameterAngstrom;

  /** Segment dispersion energy divided by the Boltzmann constant in kelvin. */
  private final double segmentEnergyK;

  /** Origin of the parameters. */
  private final String source;

  /**
   * Creates a pseudo-component.
   *
   * @param name component name without suffix
   * @param molarMassGPerMol molar mass in g/mol
   * @param segmentNumber number of segments per molecule
   * @param segmentDiameterAngstrom segment diameter in angstrom
   * @param segmentEnergyK segment dispersion energy divided by the Boltzmann constant in kelvin
   * @param source origin of the parameters
   * @throws IllegalArgumentException if the name is empty or a value is not positive and finite
   */
  private PCSAFTPseudoComponent(String name, double molarMassGPerMol, double segmentNumber,
      double segmentDiameterAngstrom, double segmentEnergyK, String source) {
    if (name == null || name.trim().isEmpty()) {
      throw new IllegalArgumentException("A PC-SAFT pseudo-component needs a name");
    }
    requirePositive("molar mass", molarMassGPerMol);
    requirePositive("segment number", segmentNumber);
    requirePositive("segment diameter", segmentDiameterAngstrom);
    requirePositive("segment energy", segmentEnergyK);
    this.name = name.trim();
    this.molarMassGPerMol = molarMassGPerMol;
    this.segmentNumber = segmentNumber;
    this.segmentDiameterAngstrom = segmentDiameterAngstrom;
    this.segmentEnergyK = segmentEnergyK;
    this.source = source;
  }

  /**
   * Creates a pseudo-component from stated segment parameters, for example an asphaltene or an additive fitted to
   * measured onset or cloud-point data.
   *
   * @param name component name
   * @param molarMassGPerMol molar mass in g/mol
   * @param segmentNumber number of segments per molecule
   * @param segmentDiameterAngstrom segment diameter in angstrom
   * @param segmentEnergyK segment dispersion energy divided by the Boltzmann constant in kelvin
   * @param source origin of the parameters, for example the data set they were fitted to
   * @return pseudo-component
   * @throws IllegalArgumentException if the name or source is empty or a value is not positive and finite
   */
  public static PCSAFTPseudoComponent of(String name, double molarMassGPerMol, double segmentNumber,
      double segmentDiameterAngstrom, double segmentEnergyK, String source) {
    if (source == null || source.trim().isEmpty()) {
      throw new IllegalArgumentException("State the source of the PC-SAFT parameters of " + name);
    }
    return new PCSAFTPseudoComponent(name, molarMassGPerMol, segmentNumber, segmentDiameterAngstrom, segmentEnergyK,
        source.trim());
  }

  /**
   * Creates a saturates pseudo-component from its molar mass.
   *
   * <p>
   * Uses the correlation of Gonzalez, Hirasaki, Creek and Chapman, Energy and Fuels 21 (2007) 1231: m = 0.0257 M +
   * 0.8444, sigma = 4.047 - 4.8013 ln(M) / M and ln(epsilon/k) = 5.5769 - 9.523 / M, with M in g/mol and sigma in
   * angstrom.
   * </p>
   *
   * @param name component name
   * @param molarMassGPerMol molar mass in g/mol
   * @return saturates pseudo-component
   */
  public static PCSAFTPseudoComponent saturates(String name, double molarMassGPerMol) {
    requirePositive("molar mass", molarMassGPerMol);
    double m = 0.0257 * molarMassGPerMol + 0.8444;
    double sigma = 4.047 - 4.8013 * Math.log(molarMassGPerMol) / molarMassGPerMol;
    double energy = Math.exp(5.5769 - 9.523 / molarMassGPerMol);
    return new PCSAFTPseudoComponent(name, molarMassGPerMol, m, sigma, energy,
        "Gonzalez et al., Energy Fuels 21 (2007) 1231, saturates correlation");
  }

  /**
   * Creates an aromatics plus resins pseudo-component from its molar mass and aromaticity.
   *
   * <p>
   * Uses the correlation of Gonzalez, Hirasaki, Creek and Chapman, Energy and Fuels 21 (2007) 1231, which interpolates
   * linearly in the aromaticity between the benzene derivatives line (aromaticity 0) and the polynuclear aromatics line
   * (aromaticity 1). The aromaticity is a fitted characterisation parameter of the oil.
   * </p>
   *
   * @param name component name
   * @param molarMassGPerMol molar mass in g/mol
   * @param aromaticity aromaticity between 0 (benzene derivatives) and 1 (polynuclear aromatics)
   * @return aromatics plus resins pseudo-component
   * @throws IllegalArgumentException if the aromaticity is outside 0 to 1
   */
  public static PCSAFTPseudoComponent aromaticsResins(String name, double molarMassGPerMol, double aromaticity) {
    requirePositive("molar mass", molarMassGPerMol);
    if (!(aromaticity >= 0.0 && aromaticity <= 1.0)) {
      throw new IllegalArgumentException("Aromaticity must be between 0 and 1, got " + aromaticity);
    }
    double mw = molarMassGPerMol;
    double m = (1.0 - aromaticity) * (0.0223 * mw + 0.751) + aromaticity * (0.0101 * mw + 1.7296);
    double sigma = (1.0 - aromaticity) * (4.1377 - 38.1483 / mw) + aromaticity * (4.6169 - 93.98 / mw);
    double energy = (1.0 - aromaticity) * (0.00436 * mw + 283.93)
        + aromaticity * (508.0 - 234100.0 / Math.pow(mw, 1.5));
    return new PCSAFTPseudoComponent(name, mw, m, sigma, energy,
        "Gonzalez et al., Energy Fuels 21 (2007) 1231, aromatics+resins correlation, aromaticity " + aromaticity);
  }

  /**
   * Creates a polymer pseudo-component from the polymer convention of PC-SAFT, in which the segment number is
   * proportional to the molar mass.
   *
   * @param name component name
   * @param molarMassGPerMol number average molar mass of the polymer in g/mol
   * @param segmentsPerMolarMass segment number divided by molar mass in mol/g
   * @param segmentDiameterAngstrom segment diameter in angstrom
   * @param segmentEnergyK segment dispersion energy divided by the Boltzmann constant in kelvin
   * @param source origin of the parameters
   * @return polymer pseudo-component
   * @throws IllegalArgumentException if the source is empty or a value is not positive and finite
   */
  public static PCSAFTPseudoComponent polymer(String name, double molarMassGPerMol, double segmentsPerMolarMass,
      double segmentDiameterAngstrom, double segmentEnergyK, String source) {
    requirePositive("segments per molar mass", segmentsPerMolarMass);
    return of(name, molarMassGPerMol, segmentsPerMolarMass * molarMassGPerMol, segmentDiameterAngstrom, segmentEnergyK,
        source);
  }

  /**
   * Adds the pseudo-component to a PC-SAFT fluid.
   *
   * <p>
   * NeqSim needs a critical temperature, critical pressure, acentric factor and density for every component. PC-SAFT
   * does not use them in the equation of state; they only start the flash and the volume solver. They are estimated
   * here from the segment parameters, see {@link #getPlaceholderCriticalTemperatureK()}. Phase equilibrium and density
   * are therefore PC-SAFT results; caloric and transport properties of the pseudo-component are not qualified.
   * </p>
   *
   * @param system PC-SAFT fluid that receives the component; add it before the mixing rule is set
   * @param moles amount in mol
   * @return name of the component in the fluid, the given name with the suffix {@code _PC}
   * @throws IllegalArgumentException if the fluid is not a {@link SystemPCSAFT} or the amount is negative
   */
  public String addTo(SystemInterface system, double moles) {
    if (!(system instanceof SystemPCSAFT)) {
      throw new IllegalArgumentException(
          "PC-SAFT pseudo-components can only be added to a SystemPCSAFT fluid, got " + system.getModelName());
    }
    if (!(moles >= 0.0) || Double.isInfinite(moles)) {
      throw new IllegalArgumentException("Amount must be finite and not negative, got " + moles);
    }
    system.addTBPfraction(name, moles, molarMassGPerMol / 1000.0, getNominalLiquidDensityKgM3() / 1000.0,
        getPlaceholderCriticalTemperatureK(), getPlaceholderCriticalPressureBara(), getPlaceholderAcentricFactor());
    String componentName = getComponentName();
    for (int i = 0; i < system.getMaxNumberOfPhases(); i++) {
      if (system.getPhase(i) != null && system.getPhase(i).hasComponent(componentName)) {
        system.getPhase(i).getComponent(componentName).setmSAFTi(segmentNumber);
        system.getPhase(i).getComponent(componentName).setSigmaSAFTi(segmentDiameterAngstrom * 1.0e-10);
        system.getPhase(i).getComponent(componentName).setEpsikSAFT(segmentEnergyK);
      }
    }
    return componentName;
  }

  /**
   * Adds the pseudo-component to a PC-SAFT fluid by mass.
   *
   * @param system PC-SAFT fluid that receives the component; add it before the mixing rule is set
   * @param massKg amount in kg
   * @return name of the component in the fluid, the given name with the suffix {@code _PC}
   * @throws IllegalArgumentException if the fluid is not a {@link SystemPCSAFT} or the amount is negative
   */
  public String addMassTo(SystemInterface system, double massKg) {
    return addTo(system, massKg * 1000.0 / molarMassGPerMol);
  }

  /**
   * Returns the name the component has in a fluid.
   *
   * @return the given name with the suffix {@code _PC}
   */
  public String getComponentName() {
    return name.split("_PC")[0] + "_PC";
  }

  /**
   * Returns the molar mass.
   *
   * @return molar mass in g/mol
   */
  public double getMolarMassGPerMol() {
    return molarMassGPerMol;
  }

  /**
   * Returns the number of segments per molecule.
   *
   * @return segment number
   */
  public double getSegmentNumber() {
    return segmentNumber;
  }

  /**
   * Returns the segment diameter.
   *
   * @return segment diameter in angstrom
   */
  public double getSegmentDiameterAngstrom() {
    return segmentDiameterAngstrom;
  }

  /**
   * Returns the segment dispersion energy divided by the Boltzmann constant.
   *
   * @return segment energy in kelvin
   */
  public double getSegmentEnergyK() {
    return segmentEnergyK;
  }

  /**
   * Returns the origin of the parameters.
   *
   * @return source text
   */
  public String getSource() {
    return source;
  }

  /**
   * Returns the molar volume of the hard segments.
   *
   * @return hard-core molar volume in m3/mol
   */
  public double getHardCoreMolarVolumeM3PerMol() {
    double sigma = segmentDiameterAngstrom * 1.0e-10;
    return AVOGADRO * segmentNumber * Math.PI / 6.0 * sigma * sigma * sigma;
  }

  /**
   * Returns a nominal liquid density at a packing fraction of 0.5. Used as the density input of the fluid only.
   *
   * @return nominal liquid density in kg/m3
   */
  public double getNominalLiquidDensityKgM3() {
    return molarMassGPerMol * 1.0e-3 * 0.5 / getHardCoreMolarVolumeM3PerMol();
  }

  /**
   * Returns the placeholder critical temperature used to start flash calculations.
   *
   * <p>
   * The estimate epsilon/k (1.27 + 0.85 ln m) reproduces the critical temperature of methane, n-heptane and n-eicosane
   * within about 3 % with their published PC-SAFT parameters. It is not a property of the molecule.
   * </p>
   *
   * @return placeholder critical temperature in kelvin
   */
  public double getPlaceholderCriticalTemperatureK() {
    return segmentEnergyK * (1.27 + 0.85 * Math.log(segmentNumber));
  }

  /**
   * Returns the placeholder critical pressure used to start flash calculations.
   *
   * <p>
   * Chosen so that the cubic co-volume 0.08664 R Tc / Pc equals 2.35 times the hard-core molar volume, the ratio found
   * for n-heptane.
   * </p>
   *
   * @return placeholder critical pressure in bara
   */
  public double getPlaceholderCriticalPressureBara() {
    double coVolume = 2.35 * getHardCoreMolarVolumeM3PerMol();
    return 0.08664 * GAS_CONSTANT * getPlaceholderCriticalTemperatureK() / coVolume / 1.0e5;
  }

  /**
   * Returns the placeholder acentric factor used to start flash calculations.
   *
   * @return 0.14 (m - 1), limited to the range 0 to 2
   */
  public double getPlaceholderAcentricFactor() {
    return Math.max(0.0, Math.min(2.0, 0.14 * (segmentNumber - 1.0)));
  }

  /**
   * Exports the parameters.
   *
   * @return ordered map of the parameters and their source
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("name", name);
    map.put("componentName", getComponentName());
    map.put("molarMassGPerMol", Double.valueOf(molarMassGPerMol));
    map.put("segmentNumber", Double.valueOf(segmentNumber));
    map.put("segmentDiameterAngstrom", Double.valueOf(segmentDiameterAngstrom));
    map.put("segmentEnergyK", Double.valueOf(segmentEnergyK));
    map.put("source", source);
    return map;
  }

  /**
   * Checks that a value is positive and finite.
   *
   * @param quantity name of the quantity for the error message
   * @param value value to check
   * @throws IllegalArgumentException if the value is not positive and finite
   */
  private static void requirePositive(String quantity, double value) {
    if (!(value > 0.0) || Double.isInfinite(value)) {
      throw new IllegalArgumentException("PC-SAFT " + quantity + " must be positive and finite, got " + value);
    }
  }
}

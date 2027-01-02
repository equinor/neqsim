package neqsim.thermodynamicoperations.propertygenerator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import neqsim.thermo.system.SystemInterface;

/**
 * Constant density, viscosity and interfacial tension for incompressible two-phase volume-of-fluid (VOF) cases.
 *
 * <p>
 * The feed is flashed once at its own pressure and temperature, in the same way as in
 * {@link OpenFoamPropertyTable#writeFrozenPhases}. Two of the phases are then written as constant-property dictionaries
 * for interFoam in the OpenCFD releases (v2xxx), or for incompressibleVoF in the OpenFOAM Foundation releases. Use
 * {@link #largestChangeWithin} to see how far the properties move inside the operating window before relying on
 * constants.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class OpenFoamConstantProperties {
  /** Positions of density and dynamic viscosity in the array from {@link OpenFoamPropertyTable#evaluate}. */
  private static final int DENSITY = 0;
  private static final int VISCOSITY = 4;
  /** Samples per axis in the window check: both ends and the middle. */
  private static final int WINDOW_SAMPLES = 3;

  private final double referencePressure;
  private final double referenceTemperature;
  private final Map<String, SystemInterface> frozenPhases;
  private final Map<String, PhaseProperties> phases = new LinkedHashMap<>();
  private final Map<String, Double> tensions = new LinkedHashMap<>();

  /**
   * Properties of one phase at the reference state.
   *
   * @param density density in kg/m3
   * @param viscosity dynamic viscosity in Pa s
   * @param volumeFraction share of the total volume in the flash, which is the no-slip fraction and not a holdup
   * @author NeqSim
   * @version 1.0
   */
  public record PhaseProperties(double density, double viscosity, double volumeFraction) {
    /**
     * Viscosity as OpenFOAM reads it in constant-property cases.
     *
     * @return kinematic viscosity in m2/s
     */
    public double kinematicViscosity() {
      return viscosity / density;
    }
  }

  /**
   * Store the properties of a flashed fluid.
   *
   * @param split flashed and initialized fluid
   */
  private OpenFoamConstantProperties(SystemInterface split) {
    referencePressure = split.getPressure("Pa");
    referenceTemperature = split.getTemperature();
    frozenPhases = OpenFoamPropertyTable.freezePhases(split);

    String[] names = frozenPhases.keySet().toArray(new String[0]);
    double[][] values = new double[names.length][];
    double[] volumes = new double[names.length];
    double totalVolume = 0.0;
    for (int i = 0; i < names.length; i++) {
      values[i] = evaluate(names[i], referencePressure, referenceTemperature);
      // Volume from mass and the exported density, so that fractions and densities conserve mass together.
      volumes[i] = split.getPhase(i).getNumberOfMolesInPhase() * split.getPhase(i).getMolarMass() / values[i][DENSITY];
      totalVolume += volumes[i];
    }
    for (int i = 0; i < names.length; i++) {
      phases.put(names[i], new PhaseProperties(values[i][DENSITY], values[i][VISCOSITY], volumes[i] / totalVolume));
      for (int j = 0; j < i; j++) {
        tensions.put(pairKey(names[i], names[j]), split.getInterphaseProperties().getSurfaceTension(j, i));
      }
    }
  }

  /**
   * Flash the feed at its pressure and temperature and keep the properties of each phase.
   *
   * @param feed configured feed, left unchanged. Enable multiphase checking for gas, oil and water
   * @return constant properties of the phases in the split
   * @throws IllegalArgumentException if phase types are forced or a phase cannot be represented as a fluid
   */
  public static OpenFoamConstantProperties fromFeed(SystemInterface feed) {
    return new OpenFoamConstantProperties(OpenFoamPropertyTable.flashReference(feed));
  }

  /**
   * Get the phases found by the flash.
   *
   * @return properties by phase name, for example gas, oil and aqueous
   */
  public Map<String, PhaseProperties> getPhases() {
    return Collections.unmodifiableMap(phases);
  }

  /**
   * Get the interfacial tension between two phases, from the model of the feed or as set by the user.
   *
   * @param first name of one phase
   * @param second name of the other phase
   * @return interfacial tension in N/m. Zero from the model means that it has no usable value
   * @throws IllegalArgumentException if the names are equal or not in the split
   */
  public double getInterfacialTension(String first, String second) {
    requirePair(first, second);
    return tensions.get(pairKey(first, second));
  }

  /**
   * Replace the calculated interfacial tension, for example by a measured value.
   *
   * @param first name of one phase
   * @param second name of the other phase
   * @param tension interfacial tension in N/m, positive and finite
   * @throws IllegalArgumentException if the value is not positive and finite, or the names are not a pair in the split
   */
  public void setInterfacialTension(String first, String second, double tension) {
    requirePair(first, second);
    if (!(tension > 0 && Double.isFinite(tension))) {
      throw new IllegalArgumentException("Interfacial tension must be positive and finite, in N/m: " + tension);
    }
    tensions.put(pairKey(first, second), tension);
  }

  /**
   * Find how far density and viscosity move from the exported constants inside an operating window. Each phase keeps
   * its composition and is calculated at the ends and the middle of both axes, nine states in all.
   *
   * @param pLow lowest absolute pressure in Pa
   * @param pHigh highest absolute pressure in Pa
   * @param tLow lowest temperature in K
   * @param tHigh highest temperature in K
   * @return largest relative change by phase name, with the keys rho and mu. 0.01 means 1 %
   * @throws IllegalArgumentException if the limits are not positive, finite and in rising order, or a state is invalid
   */
  public Map<String, Map<String, Double>> largestChangeWithin(double pLow, double pHigh, double tLow, double tHigh) {
    if (!(pLow > 0 && pHigh >= pLow && Double.isFinite(pHigh) && tLow > 0 && tHigh >= tLow && Double.isFinite(tHigh))) {
      throw new IllegalArgumentException("Use positive limits in rising order, in Pa and K");
    }
    Map<String, Map<String, Double>> changes = new LinkedHashMap<>();
    for (Map.Entry<String, PhaseProperties> phase : phases.entrySet()) {
      double densityChange = 0.0;
      double viscosityChange = 0.0;
      for (int i = 0; i < WINDOW_SAMPLES; i++) {
        double pressure = pLow + i * (pHigh - pLow) / (WINDOW_SAMPLES - 1);
        for (int j = 0; j < WINDOW_SAMPLES; j++) {
          double temperature = tLow + j * (tHigh - tLow) / (WINDOW_SAMPLES - 1);
          double[] values = evaluate(phase.getKey(), pressure, temperature);
          densityChange = Math.max(densityChange, Math.abs(values[DENSITY] / phase.getValue().density() - 1));
          viscosityChange = Math.max(viscosityChange, Math.abs(values[VISCOSITY] / phase.getValue().viscosity() - 1));
        }
      }
      Map<String, Double> change = new LinkedHashMap<>();
      change.put("rho", densityChange);
      change.put("mu", viscosityChange);
      changes.put(phase.getKey(), change);
    }
    return changes;
  }

  /**
   * Write constant/transportProperties for interFoam in the OpenCFD releases.
   *
   * @param directory case constant directory
   * @param first phase that the solver transports, so that its field is alpha.first
   * @param second the other phase
   * @throws IOException if writing fails or the file exists
   * @throws IllegalArgumentException if the names are equal or not in the split
   * @throws IllegalStateException if no usable interfacial tension is known
   */
  public void writeOpenCfd(Path directory, String first, String second) throws IOException {
    String text = header("transportProperties") + "phases (" + first + " " + second + ");\n\n"
        + openCfdPhase(first, second) + openCfdPhase(second, first) + sigma(first, second);
    writeNew(directory, Map.of("transportProperties", text));
  }

  /**
   * Write constant/phaseProperties and one constant/physicalProperties file per phase for incompressibleVoF in the
   * OpenFOAM Foundation releases.
   *
   * @param directory case constant directory
   * @param first phase that the solver transports, so that its field is alpha.first
   * @param second the other phase
   * @throws IOException if writing fails or one of the files exists. Nothing is written if a file exists
   * @throws IllegalArgumentException if the names are equal or not in the split
   * @throws IllegalStateException if no usable interfacial tension is known
   */
  public void writeFoundation(Path directory, String first, String second) throws IOException {
    requirePair(first, second);
    Map<String, String> files = new LinkedHashMap<>();
    files.put("phaseProperties",
        header("phaseProperties") + "phases (" + first + " " + second + ");\n\n" + sigma(first, second));
    for (String name : new String[] {first, second}) {
      String object = "physicalProperties." + name;
      files.put(object, header(object) + "viscosityModel constant;\n" + constants(name, ""));
    }
    writeNew(directory, files);
  }

  /**
   * Calculate one frozen phase at another state.
   *
   * @param name phase name
   * @param pressure absolute pressure in Pa
   * @param temperature temperature in K
   * @return property array of {@link OpenFoamPropertyTable#evaluate}
   */
  private double[] evaluate(String name, double pressure, double temperature) {
    SystemInterface phase = frozenPhases.get(name);
    return OpenFoamPropertyTable.evaluate(phase, null, phase.getPhase(0).getType(), pressure, temperature);
  }

  /**
   * Check that two different phases of the split are named.
   *
   * @param first name of one phase
   * @param second name of the other phase
   */
  private void requirePair(String first, String second) {
    if (!phases.containsKey(first) || !phases.containsKey(second) || first.equals(second)) {
      throw new IllegalArgumentException("Name two different phases of " + phases.keySet() + " at " + referencePressure
          + " Pa and " + referenceTemperature + " K, not " + first + " and " + second);
    }
  }

  /**
   * Make one key for a pair, independent of the order of the names.
   *
   * @param first name of one phase
   * @param second name of the other phase
   * @return key in the interfacial tension map
   */
  private static String pairKey(String first, String second) {
    return first.compareTo(second) < 0 ? first + " " + second : second + " " + first;
  }

  /**
   * Format the block of one phase in transportProperties.
   *
   * @param name phase to write
   * @param other the other phase, used to check the pair
   * @return dictionary block
   */
  private String openCfdPhase(String name, String other) {
    requirePair(name, other);
    return name + "\n{\n    transportModel Newtonian;\n" + constants(name, "    ") + "}\n\n";
  }

  /**
   * Format density and kinematic viscosity. Both OpenFOAM lines use the same two keywords and SI units.
   *
   * @param name phase name
   * @param indent leading spaces
   * @return dictionary entries
   */
  private String constants(String name, String indent) {
    PhaseProperties phase = phases.get(name);
    return indent + "nu " + phase.kinematicViscosity() + ";\n" + indent + "rho " + phase.density() + ";\n";
  }

  /**
   * Format the interfacial tension. A zero from the model stands for a missing value, and it would remove the capillary
   * force from the case without a message, so it is refused.
   *
   * @param first name of one phase
   * @param second name of the other phase
   * @return dictionary entry in N/m
   */
  private String sigma(String first, String second) {
    double tension = getInterfacialTension(first, second);
    if (!(tension > 0 && Double.isFinite(tension))) {
      throw new IllegalStateException("The model gives no interfacial tension between " + first + " and " + second
          + ". Set a value with setInterfacialTension");
    }
    return "sigma " + tension + ";\n";
  }

  /**
   * Format the file header, with the reference state as a comment for later checks.
   *
   * @param object OpenFOAM object name
   * @return file header
   */
  private String header(String object) {
    return "FoamFile\n{\n    format ascii;\n    class dictionary;\n    location \"constant\";\n    object " + object
        + ";\n}\n\n// NeqSim flash at " + referencePressure + " Pa absolute and " + referenceTemperature
        + " K. SI units.\n\n";
  }

  /**
   * Write new files. All names are checked first, so that an existing file does not leave a half-written set.
   *
   * @param directory case constant directory
   * @param files text by file name
   * @throws IOException if writing fails or a file exists
   */
  private static void writeNew(Path directory, Map<String, String> files) throws IOException {
    for (String name : files.keySet()) {
      if (Files.exists(directory.resolve(name))) {
        throw new FileAlreadyExistsException(directory.resolve(name).toString());
      }
    }
    Files.createDirectories(directory);
    for (Map.Entry<String, String> file : files.entrySet()) {
      Files.writeString(directory.resolve(file.getKey()), file.getValue(), StandardCharsets.US_ASCII,
          StandardOpenOption.CREATE_NEW);
    }
  }
}

package neqsim.thermodynamicoperations.propertygenerator;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.StateOfMatter;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Uniform pressure-temperature mesh for OpenFOAM Foundation 13 physicalProperties dictionaries. The native heRhoThermo
 * package interpolates the tables without calling NeqSim at run time. Use a margin around the intended range since the
 * high limits are excluded by OpenFOAM. See the OpenFOAM Foundation (2025) <a href=
 * "https://github.com/OpenFOAM/OpenFOAM-13/blob/master/tutorials/multiphaseEuler/wallBoilingIATE/constant/physicalProperties.gas">multiphaseEuler
 * example</a> and <a href="https://cpp.openfoam.org/v13/UniformTable2_8C_source.html">UniformTable2 reader</a>.
 *
 * <p>
 * For non-reacting fluids. Enthalpy retains the NeqSim reference. No formation data, phase transfer or phase
 * equilibrium model is supplied to the solver. Each result reports maximum cell-centre errors relative to fresh
 * property evaluations. The hs error is absolute in J/kg, all others are fractions.
 * </p>
 *
 * @param pLow lower absolute pressure in Pa
 * @param pHigh upper absolute pressure in Pa
 * @param pressures number of pressure rows
 * @param tLow lower temperature in K
 * @param tHigh upper temperature in K
 * @param temperatures number of temperature columns
 * @author NeqSim
 * @version 1.0
 */
public record OpenFoamPropertyTable(double pLow, double pHigh, int pressures, double tLow, double tHigh,
    int temperatures) {

  private static final String[] KEYS = {"rho", "hs", "Cp", "Cv", "mu", "kappa"};

  /** Check the dimensions required by OpenFOAM's bilinear interpolator. */
  public OpenFoamPropertyTable {
    if (!(pLow > 0 && pHigh > pLow && Double.isFinite(pHigh) && tLow > 0 && tHigh > tLow && Double.isFinite(tHigh))
        || pressures < 2 || temperatures < 2 || (long) pressures * temperatures > Integer.MAX_VALUE / KEYS.length) {
      throw new IllegalArgumentException("Use positive increasing bounds in Pa and K with at least two nodes per axis");
    }
  }

  /**
   * Flash the supplied fluid at each point and create constant/physicalProperties in a single-phase case.
   *
   * @param fluid configured fixed-composition fluid, left unchanged
   * @param directory case constant directory
   * @return maximum interpolation errors keyed by property
   * @throws IOException if writing fails or the target exists
   * @throws IllegalArgumentException if a sampled state splits, changes phase or has unusable properties
   */
  public Map<String, Double> writeSingle(SystemInterface fluid, Path directory) throws IOException {
    return writePhase(fluid, directory, "");
  }

  /**
   * Generate an independently specified phase, for example a separate gas or liquid stream. A TP flash must retain one
   * phase throughout the sampled domain. Phase names are OpenFOAM identifiers, independent of NeqSim labels.
   *
   * @param fluid configured phase fluid, left unchanged
   * @param directory case constant directory
   * @param name case phase name, or empty for a single-phase case
   * @return maximum interpolation errors keyed by property
   * @throws IOException if writing fails or the target exists
   */
  public Map<String, Double> writePhase(SystemInterface fluid, Path directory, String name) throws IOException {
    if (!name.isEmpty() && !name.matches("[a-zA-Z][a-zA-Z0-9_]*")) {
      throw new IllegalArgumentException("Invalid OpenFOAM phase name: " + name);
    }
    if (fluid.isForcePhaseTypes()) {
      throw new IllegalArgumentException("Release forced phases before equilibrium sampling");
    }
    String object = name.isEmpty() ? "physicalProperties" : "physicalProperties." + name;
    return sample(fluid.clone(), null).write(directory, object);
  }

  /**
   * Flash the feed once at its specified pressure and temperature. Freeze the compositions and follow the individual
   * phase roots over the mesh, including possible metastable states. Use only in a locally continuous domain around the
   * reference split. A forced phase label alone cannot guarantee thermodynamic stability.
   *
   * @param feed configured feed, left unchanged. Enable multiphase checking for three phases
   * @param directory case constant directory, with no existing files for these phase names
   * @return maximum interpolation errors by NeqSim phase name and property
   * @throws IOException if writing fails or a target exists
   */
  public Map<String, Map<String, Double>> writeFrozenPhases(SystemInterface feed, Path directory) throws IOException {
    Map<String, SystemInterface> frozen = freezePhases(flashReference(feed));
    for (String name : frozen.keySet()) {
      Path target = directory.resolve("physicalProperties." + name);
      if (Files.exists(target)) {
        throw new java.nio.file.FileAlreadyExistsException(target.toString());
      }
    }
    Map<String, Data> phases = new LinkedHashMap<>();
    for (Map.Entry<String, SystemInterface> entry : frozen.entrySet()) {
      phases.put(entry.getKey(), sample(entry.getValue(), entry.getValue().getPhase(0).getType()));
    }
    Map<String, Map<String, Double>> errors = new LinkedHashMap<>();
    for (Map.Entry<String, Data> entry : phases.entrySet()) {
      errors.put(entry.getKey(), entry.getValue().write(directory, "physicalProperties." + entry.getKey()));
    }
    return errors;
  }

  /**
   * Flash a copy of the feed at its own pressure and temperature and calculate all properties of the split.
   *
   * @param feed configured feed, left unchanged
   * @return the initialized split
   * @throws IllegalArgumentException if phase types are forced, since the split would not be an equilibrium
   */
  static SystemInterface flashReference(SystemInterface feed) {
    if (feed.isForcePhaseTypes()) {
      throw new IllegalArgumentException("Release forced phases before the reference flash");
    }
    SystemInterface split = feed.clone();
    new ThermodynamicOperations(split).TPflash();
    split.init(3);
    split.initPhysicalProperties();
    return split;
  }

  /**
   * Turn each phase of a split into a fluid of its own, with fixed composition and a fixed equation-of-state root.
   *
   * @param split flashed and initialized fluid
   * @return single-phase fluids by NeqSim phase name, in the phase order of the split
   * @throws IllegalArgumentException for a solid, two phases with one name, or a density that cannot be reproduced
   */
  static Map<String, SystemInterface> freezePhases(SystemInterface split) {
    Map<String, SystemInterface> phases = new LinkedHashMap<>();
    for (int i = 0; i < split.getNumberOfPhases(); i++) {
      PhaseInterface source = split.getPhase(i);
      PhaseType type = source.getType();
      String name = type.getDesc();
      if (StateOfMatter.isSolid(type) || !name.matches("[a-zA-Z]+") || phases.containsKey(name)) {
        throw new IllegalArgumentException("Unsupported or ambiguous fluid phase: " + name);
      }
      SystemInterface phase = split.phaseToSystem(i);
      phase.setForceSinglePhase(type);
      // A forced cubic root can differ from the one the flash actually selected. Check before using it.
      double rho = evaluate(phase, null, type, split.getPressure("Pa"), split.getTemperature())[0];
      if (!(Math.abs(rho / source.getDensity("kg/m3") - 1) < 1e-6)) {
        throw new IllegalArgumentException("Cannot reproduce reference density for " + name);
      }
      phases.put(name, phase);
    }
    return phases;
  }

  /**
   * Calculate all six quantities in one state initialization, then independently check every cell centre.
   *
   * @param fluid working copy
   * @param frozen phase root or null for equilibrium sampling
   * @return checked matrices and error summary
   */
  private Data sample(SystemInterface fluid, PhaseType frozen) {
    ThermodynamicOperations flash = frozen == null ? new ThermodynamicOperations(fluid) : null;
    PhaseType expected = frozen;
    Data data = new Data();
    double dp = (pHigh - pLow) / (pressures - 1);
    double dt = (tHigh - tLow) / (temperatures - 1);
    for (int i = 0; i < pressures; i++) {
      for (int j = 0; j < temperatures; j++) {
        double p = pLow + i * dp;
        double t = tLow + j * dt;
        double[] values = evaluate(fluid, flash, expected, p, t);
        if (expected == null) {
          expected = fluid.getPhase(0).getType();
        }
        if (i == 0 && j == 0) {
          data.molWeight = fluid.getPhase(0).getMolarMass("kg/kmol");
          if (!(data.molWeight > 0 && Double.isFinite(data.molWeight))) {
            throw new IllegalArgumentException("Invalid molecular weight");
          }
        }
        // rhoTabulated differentiates rho with pressure. Energy inversion requires hs to increase with T.
        if ((i > 0 && values[0] < data.fields[0][i - 1][j]) || (j > 0 && values[1] <= data.fields[1][i][j - 1])) {
          throw new IllegalArgumentException("Non-monotone density or enthalpy at " + p + " Pa, " + t + " K");
        }
        for (int k = 0; k < KEYS.length; k++) {
          data.fields[k][i][j] = values[k];
        }
      }
    }
    for (int i = 0; i < pressures - 1; i++) {
      for (int j = 0; j < temperatures - 1; j++) {
        double[] direct = evaluate(fluid, flash, expected, pLow + (i + 0.5) * dp, tLow + (j + 0.5) * dt);
        for (int k = 0; k < KEYS.length; k++) {
          double[][] v = data.fields[k];
          // At a cell centre all four bilinear weights equal 1/4. Enthalpy may cross zero.
          double centre = 0.25 * (v[i][j] + v[i + 1][j] + v[i][j + 1] + v[i + 1][j + 1]);
          double error = Math.abs(centre - direct[k]) / (k == 1 ? 1.0 : direct[k]);
          data.errors[k] = Math.max(data.errors[k], error);
        }
      }
    }
    return data;
  }

  /**
   * Evaluate the selected phase in OpenFOAM SI units.
   *
   * @param fluid working copy
   * @param flash equilibrium operation, null for a fixed root
   * @param expected required phase type, null to infer at the first equilibrium node
   * @param p pressure in Pa
   * @param t temperature in K
   * @return density, enthalpy, both specific heats, dynamic viscosity and conductivity
   */
  static double[] evaluate(SystemInterface fluid, ThermodynamicOperations flash, PhaseType expected, double p,
      double t) {
    fluid.setPressure(p, "Pa");
    fluid.setTemperature(t);
    if (flash != null) {
      flash.TPflash();
    }
    fluid.init(3);
    PhaseInterface phase = fluid.getPhase(0);
    if (fluid.getNumberOfPhases() != 1 || StateOfMatter.isSolid(phase.getType())
        || (expected != null && phase.getType() != expected)) {
      throw new IllegalArgumentException("Phase change or unsupported state at " + p + " Pa, " + t + " K");
    }
    fluid.initPhysicalProperties();
    double[] values = {phase.getDensity("kg/m3"), phase.getEnthalpy("J/kg"), phase.getCp("J/kgK"), phase.getCv("J/kgK"),
        phase.getViscosity("Pas"), phase.getThermalConductivity("W/mK")};
    for (int k = 0; k < KEYS.length; k++) {
      if (!Double.isFinite(values[k]) || (k != 1 && values[k] <= 0)) {
        throw new IllegalArgumentException("Invalid " + KEYS[k] + " at " + p + " Pa, " + t + " K");
      }
    }
    return values;
  }

  /**
   * Pressure-major matrices for one OpenFOAM pureMixture.
   *
   * @author NeqSim
   * @version 1.0
   */
  private final class Data {
    private final double[][][] fields = new double[KEYS.length][pressures][temperatures];
    private final double[] errors = new double[KEYS.length];
    private double molWeight;

    /**
     * Write only after sampling and validation have completed.
     *
     * @param directory case constant directory
     * @param object OpenFOAM object name
     * @return interpolation errors
     * @throws IOException on file creation or write error
     */
    private Map<String, Double> write(Path directory, String object) throws IOException {
      Files.createDirectories(directory);
      try (BufferedWriter out = Files.newBufferedWriter(directory.resolve(object), StandardCharsets.US_ASCII,
          StandardOpenOption.CREATE_NEW)) {
        out.write("FoamFile\n{\n    format ascii;\n    class dictionary;\n    location \"constant\";\n    object "
            + object + ";\n}\n\n");
        out.write("thermoType\n{\n    type heRhoThermo;\n    mixture pureMixture;\n    transport tabulated;\n"
            + "    thermo hTabulated;\n    equationOfState rhoTabulated;\n    specie specie;\n"
            + "    energy sensibleEnthalpy;\n}\n\nmixture\n{\n    specie\n    {\n        molWeight " + molWeight
            + ";\n    }\n    equationOfState\n    {\n");
        matrix(out, 0);
        out.write("    }\n    thermodynamics\n    {\n        hf 0;\n        sf 0;\n");
        matrix(out, 1);
        matrix(out, 2);
        matrix(out, 3);
        out.write("    }\n    transport\n    {\n");
        matrix(out, 4);
        matrix(out, 5);
        out.write("    }\n}\n");
      }
      Map<String, Double> result = new LinkedHashMap<>();
      for (int k = 0; k < KEYS.length; k++) {
        result.put(KEYS[k], errors[k]);
      }
      return result;
    }

    /**
     * Write an OpenFOAM RectangularMatrix with pressure on the outer axis.
     *
     * @param out dictionary writer
     * @param k property index
     * @throws IOException on write error
     */
    private void matrix(BufferedWriter out, int k) throws IOException {
      out.write(
          "        " + KEYS[k] + "\n        {\n            low (" + pLow + " " + tLow + ");\n" + "            high ("
              + pHigh + " " + tHigh + ");\n            values " + pressures + " " + temperatures + "\n            (\n");
      for (double[] row : fields[k]) {
        out.write("                (");
        for (double value : row) {
          out.write(" " + Double.toString(value));
        }
        out.write(" )\n");
      }
      out.write("            );\n        }\n");
    }
  }
}

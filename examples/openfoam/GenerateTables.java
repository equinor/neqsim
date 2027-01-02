import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.propertygenerator.OpenFoamPropertyTable;

/**
 * Generate material inputs for the Foundation 13 cavity and laminar bubble column integration tests.
 *
 * @author NeqSim
 * @version 1.0
 */
class GenerateTables {
  /**
   * Generate dry air, water and n-decane as separately transported fluids. Use SRK to test the interface, with no mass transfer.
   *
   * @param args directory containing new cavity and column cases
   * @throws IOException if writing fails
   */
  public static void main(String[] args) throws IOException {
    Path root = Path.of(args[0]);
    var grid = new OpenFoamPropertyTable(50000, 500000, 46, 280, 325, 46);
    var air = new SystemSrkEos(300, 1);
    air.addComponent("nitrogen", 0.79);
    air.addComponent("oxygen", 0.21);
    air.setMixingRule("classic");
    var water = new SystemSrkEos(310, 1);
    water.addComponent("water", 1);
    water.setMixingRule("classic");
    check(grid.writeSingle(air, root.resolve("cavity/constant")));
    check(grid.writePhase(air, root.resolve("column/constant"), "air"));
    check(grid.writePhase(water, root.resolve("column/constant"), "water"));
    var oil = new SystemSrkEos(305, 1);
    oil.addComponent("n-decane", 1);
    oil.setMixingRule("classic");
    check(grid.writePhase(oil, root.resolve("three/constant"), "oil"));
  }

  /**
   * Bound the sampled interpolation error in this smoke test. Enthalpy uses J/kg and the other errors are relative.
   *
   * @param errors maximum deviations at cell centres
   */
  private static void check(Map<String, Double> errors) {
    errors.forEach((key, error) -> {
      if (!Double.isFinite(error) || error > ("hs".equals(key) ? 10.0 : 0.005)) {
        throw new IllegalStateException("Review the grid for " + key + ", error " + error);
      }
    });
  }
}

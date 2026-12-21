package neqsim;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.pipeline.IdealGasPiggingModel;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.ml.StateVector;
import neqsim.process.ml.StateVectorProvider;
import neqsim.pvtsimulation.util.CompositionalReservoirHistory;
import neqsim.pvtsimulation.util.ReservoirHistoryEnsemble;
import neqsim.standards.oilquality.CrudeDesalterCalculator;
import neqsim.util.validation.ValidationResult;

/**
 * Enforces the package layering that the planned multi-module split of NeqSim relies on.
 *
 * <p>
 * The rules describe the dependency direction between the future Maven modules while the code still lives in one
 * {@code neqsim-process} artifact. A violation means a class was added in a lower layer that reaches up into a higher
 * one, which would make the later extraction a code change instead of a {@code git mv}. Every tracked exception is
 * listed explicitly with its planned resolution; shrink the lists, never widen them.
 * </p>
 *
 * <table>
 * <caption>Planned layers and their allowed dependencies</caption>
 * <tr>
 * <th>Layer (future module)</th>
 * <th>Packages</th>
 * <th>May depend on</th>
 * </tr>
 * <tr>
 * <td>thermo</td>
 * <td>thermo, physicalproperties, thermodynamicoperations, chemicalreactions, mathlib, blackoil, statistics, util, api,
 * datapresentation (except process-level validation and agent utilities)</td>
 * <td>thermo only</td>
 * </tr>
 * <tr>
 * <td>fluidmechanics</td>
 * <td>fluidmechanics</td>
 * <td>thermo</td>
 * </tr>
 * <tr>
 * <td>pvt</td>
 * <td>pvtsimulation</td>
 * <td>thermo, fluidmechanics</td>
 * </tr>
 * <tr>
 * <td>process</td>
 * <td>process.equipment, process.processmodel and the control, dynamics, design-hook and utility packages that
 * {@code ProcessSystem} and the equipment classes need, including integration and process validation</td>
 * <td>thermo, fluidmechanics, pvt</td>
 * </tr>
 * <tr>
 * <td>peripheral process packages</td>
 * <td>safety, fielddevelopment, ml, costestimation, optimization, mpc, lng, hydrogen, ...</td>
 * <td>process and below</td>
 * </tr>
 * </table>
 *
 * <p>
 * Known thermo-level third-party dependency that is intentionally not a rule here: {@code org.jfree.chart.JFreeChart}
 * appears in the {@code OperationInterface#getJFreeChart} signature implemented by every flash and envelope operation,
 * so JFreeChart stays a dependency of the thermo layer until that API is changed.
 * </p>
 *
 * @author NeqSim maintainers
 * @version 1.0
 */
public class ArchitectureLayeringTest {
  private static final String[] THERMO_LAYER = {"neqsim.thermo..", "neqsim.physicalproperties..",
      "neqsim.thermodynamicoperations..", "neqsim.chemicalreactions..", "neqsim.mathlib..", "neqsim.blackoil..",
      "neqsim.statistics..", "neqsim.util..", "neqsim.api..", "neqsim.datapresentation..", "neqsim.standards.."};

  // Classify by purpose without breaking package names. The shared result includes nested types and the
  // arrays returned by enum values(), which ArchUnit models as separate classes.
  private static final DescribedPredicate<JavaClass> PROCESS_UTILITIES = resideInAnyPackage("neqsim.util.agentic..",
      "neqsim.integration..", "neqsim.util.validation..")
      .and(not(JavaClass.Predicates.belongToAnyOf(ValidationResult.class).onResultOf(JavaClass::getBaseComponentType)));

  private static final String[] ABOVE_THERMO = {"neqsim.process..", "neqsim.fluidmechanics..",
      "neqsim.pvtsimulation.."};

  private static final String[] ABOVE_FLUIDMECHANICS = {"neqsim.process..", "neqsim.pvtsimulation.."};

  /**
   * Process packages that will leave the process module. {@code mechanicaldesign}, {@code electricaldesign},
   * {@code instrumentdesign}, {@code design}, {@code automation}, {@code alarm}, {@code conditionmonitor} and
   * {@code engineering} are deliberately absent: the equipment classes own design hooks into them, so they stay with
   * the process module until a service-provider split is done.
   */
  private static final String[] PERIPHERAL_PROCESS = {"neqsim.process.safety..", "neqsim.process.fielddevelopment..",
      "neqsim.process.ml..", "neqsim.process.costestimation..", "neqsim.process.optimization..", "neqsim.process.mpc..",
      "neqsim.process.research..", "neqsim.process.examples..", "neqsim.process.sustainability..",
      "neqsim.process.hydrogen..", "neqsim.process.lng..", "neqsim.process.synthesis.."};

  private static JavaClasses classes;

  /**
   * Imports the production classes once for all rules.
   */
  @BeforeAll
  static void importClasses() {
    classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
        .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_JARS).importPackages("neqsim");
  }

  /**
   * The thermodynamics layer must stay usable without any process, flow or PVT code.
   */
  @Test
  void thermoLayerDoesNotDependOnHigherLayers() {
    noClasses().that().resideInAnyPackage(THERMO_LAYER).and(not(PROCESS_UTILITIES)).and()
        .doNotBelongToAnyOf(CrudeDesalterCalculator.class).should()
        .dependOnClassesThat(resideInAnyPackage(ABOVE_THERMO).or(PROCESS_UTILITIES))
        .because("neqsim-thermo must be publishable without process, fluidmechanics or pvtsimulation").check(classes);

    // The pre-existing stream descriptor is retained for compiled consumers. Before splitting thermo into a separate
    // artifact, resolve this compatibility contract through the API lifecycle process; do not remove it silently.
    for (String forbiddenPackage : ABOVE_THERMO) {
      noClasses().that().belongToAnyOf(CrudeDesalterCalculator.class).should()
          .dependOnClassesThat(resideInAPackage(forbiddenPackage).and(not(equivalentTo(StreamInterface.class))))
          .because("the desalter compatibility exception is limited to the legacy StreamInterface descriptor")
          .check(classes);
    }
  }

  /** The library must remain usable without the optional MCP application or its transport runtime. */
  @Test
  void libraryDoesNotDependOnMcp() {
    noClasses().that().resideOutsideOfPackage("neqsim.mcp..").should().dependOnClassesThat()
        .resideInAnyPackage("neqsim.mcp..", "io.quarkus..", "io.quarkiverse.mcp..").check(classes);
  }

  /**
   * Fluid mechanics sits directly on thermo.
   */
  @Test
  void fluidMechanicsDoesNotDependOnHigherLayers() {
    noClasses().that().resideInAPackage("neqsim.fluidmechanics..").should().dependOnClassesThat()
        .resideInAnyPackage(ABOVE_FLUIDMECHANICS).because("neqsim-fluidmechanics depends on thermo only")
        .check(classes);
  }

  /**
   * PVT simulation sits on thermo and fluid mechanics, not on process equipment.
   *
   * <p>
   * Tracked exception: {@link CompositionalReservoirHistory} and {@link ReservoirHistoryEnsemble} drive a
   * {@code SimpleReservoir} tank. Resolution: move both and their tests to {@code process.fielddevelopment.reservoir}
   * when the pvt module is extracted.
   * </p>
   */
  @Test
  void pvtDoesNotDependOnProcess() {
    noClasses().that().resideInAPackage("neqsim.pvtsimulation..").and()
        .doNotBelongToAnyOf(CompositionalReservoirHistory.class, ReservoirHistoryEnsemble.class).should()
        .dependOnClassesThat().resideInAPackage("neqsim.process..")
        .because("neqsim-pvt depends on thermo and fluidmechanics only").check(classes);

    noClasses().that().belongToAnyOf(CompositionalReservoirHistory.class, ReservoirHistoryEnsemble.class).should()
        .dependOnClassesThat(
            resideInAPackage("neqsim.process..").and(not(resideInAPackage("neqsim.process.equipment.reservoir.."))))
        .because("the tracked pvt exception is limited to the SimpleReservoir tank").check(classes);
  }

  /**
   * Equipment classes must not reach into the process packages that will move to peripheral modules.
   *
   * <p>
   * Tracked exceptions:
   * </p>
   * <ul>
   * <li>{@link DistillationColumn} creates a {@code costestimation.column.ColumnCostEstimate}. Resolution: route the
   * cost estimate through the same provider mechanism as the mechanical design classes.</li>
   * <li>{@link IdealGasPiggingModel} reuses the {@code safety.release} orifice flow model as pig bypass. Resolution:
   * decide at the safety-module extraction whether the release-flow core types move down to the process module.</li>
   * <li>{@link StateVector} and {@link StateVectorProvider} retain their published binary names. Treat these two
   * dependency-light types as process-layer contracts; before extracting the ML module, preserve them in the process
   * artifact or resolve the API lifecycle explicitly. No other ML dependencies are permitted.</li>
   * </ul>
   */
  @Test
  void equipmentDoesNotDependOnPeripheralProcessPackages() {
    noClasses().that().resideInAPackage("neqsim.process.equipment..").and()
        .doNotBelongToAnyOf(DistillationColumn.class, IdealGasPiggingModel.class).should().dependOnClassesThat()
        .resideInAnyPackage(peripheralExcept("neqsim.process.ml.."))
        .because("equipment stays in neqsim-process; safety, field development, cost and optimization leave it")
        .check(classes);

    noClasses().that().resideInAPackage("neqsim.process.equipment..").should()
        .dependOnClassesThat(resideInAPackage("neqsim.process.ml..").and(not(equivalentTo(StateVector.class)))
            .and(not(equivalentTo(StateVectorProvider.class))))
        .because("only the two published state-vector contracts belong to the process layer").check(classes);

    noClasses().that().belongToAnyOf(StateVector.class, StateVectorProvider.class).should()
        .dependOnClassesThat(resideInAPackage("neqsim.process.ml..").and(not(equivalentTo(StateVector.class)))
            .and(not(equivalentTo(StateVectorProvider.class))))
        .because("the legacy state-vector contracts must not depend on peripheral ML implementation").check(classes);

    noClasses().that().belongToAnyOf(DistillationColumn.class).should().dependOnClassesThat()
        .resideInAnyPackage(peripheralExcept("neqsim.process.costestimation.."))
        .because("the DistillationColumn exception is limited to cost estimation").check(classes);

    noClasses().that().belongToAnyOf(IdealGasPiggingModel.class).should().dependOnClassesThat()
        .resideInAnyPackage(peripheralExcept("neqsim.process.safety.."))
        .because("the IdealGasPiggingModel exception is limited to the release-flow model").check(classes);
  }

  /**
   * Returns the peripheral package list without one allowed package.
   *
   * @param allowed package pattern to leave out
   * @return remaining forbidden package patterns
   */
  private static String[] peripheralExcept(String allowed) {
    java.util.List<String> out = new java.util.ArrayList<String>();
    for (String pkg : PERIPHERAL_PROCESS) {
      if (!pkg.equals(allowed)) {
        out.add(pkg);
      }
    }
    return out.toArray(new String[0]);
  }
}

package neqsim.process.fielddevelopment.economics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import neqsim.process.fielddevelopment.economics.PortfolioOptimizer.OptimizationStrategy;
import neqsim.process.fielddevelopment.economics.PortfolioOptimizer.PortfolioResult;
import neqsim.process.fielddevelopment.economics.PortfolioOptimizer.Project;
import neqsim.process.fielddevelopment.economics.PortfolioOptimizer.ProjectType;

/**
 * Tests for PortfolioOptimizer multi-field portfolio optimization.
 *
 * @author ESOL
 * @version 1.0
 */
class PortfolioOptimizerTest {
  private PortfolioOptimizer optimizer;

  @BeforeEach
  void setUp() {
    optimizer = new PortfolioOptimizer();
  }

  @Test
  @DisplayName("Test adding projects to portfolio")
  void testAddProject() {
    optimizer.addProject("Field A", 2000.0, 500.0, ProjectType.DEVELOPMENT, 0.8);
    optimizer.addProject("Field B", 300.0, 100.0, ProjectType.TIEBACK, 0.9);

    assertEquals(2, optimizer.getProjects().size());
  }

  @Test
  @DisplayName("Test greedy NPV ratio optimization")
  void testGreedyNpvRatioOptimization() {
    optimizer.setTotalBudget(600.0); // 600 MUSD budget

    // Project A: NPV=500, CAPEX=400, ratio=1.25
    optimizer.addProject("Field A", 400.0, 500.0, ProjectType.DEVELOPMENT, 0.9);

    // Project B: NPV=200, CAPEX=150, ratio=1.33 (better ratio)
    optimizer.addProject("Field B", 150.0, 200.0, ProjectType.TIEBACK, 0.95);

    // Project C: NPV=100, CAPEX=100, ratio=1.0 (worst ratio)
    optimizer.addProject("Field C", 100.0, 100.0, ProjectType.IOR, 0.85);

    PortfolioResult result = optimizer.optimize(OptimizationStrategy.GREEDY_NPV_RATIO);

    assertNotNull(result);
    assertTrue(result.getTotalCapex() <= 600.0, "Should not exceed budget");
    assertTrue(result.getSelectedProjects().size() >= 1, "Should select at least one project");
  }

  @Test
  @DisplayName("Test risk-weighted optimization")
  void testRiskWeightedOptimization() {
    optimizer.setTotalBudget(500.0);

    // High NPV but low probability
    optimizer.addProject("Risky Field", 200.0, 500.0, ProjectType.EXPLORATION, 0.4);

    // Lower NPV but higher probability (EMV = 0.9 * 250 = 225)
    optimizer.addProject("Safe Field", 200.0, 250.0, ProjectType.DEVELOPMENT, 0.9);

    PortfolioResult result = optimizer.optimize(OptimizationStrategy.RISK_WEIGHTED);

    assertNotNull(result);
    // Risk-weighted should prefer the safer project
    assertTrue(result.getSelectedProjects().size() >= 1);
  }

  @Test
  @DisplayName("Test budget constraint enforcement")
  void testBudgetConstraint() {
    optimizer.setTotalBudget(100.0); // Small budget

    // Both projects exceed budget individually
    optimizer.addProject("Large Field A", 150.0, 500.0, ProjectType.DEVELOPMENT, 0.9);
    optimizer.addProject("Large Field B", 200.0, 700.0, ProjectType.DEVELOPMENT, 0.8);

    // Add one that fits
    optimizer.addProject("Small Field", 50.0, 80.0, ProjectType.TIEBACK, 0.95);

    PortfolioResult result = optimizer.optimize(OptimizationStrategy.GREEDY_NPV_RATIO);

    assertTrue(result.getTotalCapex() <= 100.0, "Must respect budget constraint");
    assertTrue(result.getSelectedProjects().size() >= 1);
  }

  @Test
  @DisplayName("Test comparison of strategies")
  void testCompareStrategies() {
    optimizer.setTotalBudget(300.0);

    optimizer.addProject("Field A", 100.0, 150.0, ProjectType.DEVELOPMENT, 0.9);
    optimizer.addProject("Field B", 80.0, 100.0, ProjectType.TIEBACK, 0.85);
    optimizer.addProject("Field C", 120.0, 180.0, ProjectType.IOR, 0.7);

    Map<OptimizationStrategy, PortfolioResult> results = optimizer.compareStrategies();

    assertNotNull(results);
    assertTrue(results.containsKey(OptimizationStrategy.GREEDY_NPV_RATIO));
    assertTrue(results.containsKey(OptimizationStrategy.RISK_WEIGHTED));
    assertTrue(results.containsKey(OptimizationStrategy.EMV_MAXIMIZATION));
  }

  @Test
  @DisplayName("Test report generation")
  void testGenerateComparisonReport() {
    optimizer.setTotalBudget(500.0);

    optimizer.addProject("Field A", 200.0, 350.0, ProjectType.DEVELOPMENT, 0.85);
    optimizer.addProject("Field B", 150.0, 400.0, ProjectType.EXPLORATION, 0.5);

    String report = optimizer.generateComparisonReport();

    assertNotNull(report);
    assertTrue(report.contains("PORTFOLIO STRATEGY COMPARISON"));
  }

  @Test
  @DisplayName("Test project creation through addProject method")
  void testProjectCreation() {
    Project project = optimizer.addProject("Test Field", 200.0, 400.0, ProjectType.DEVELOPMENT, 0.8);

    assertNotNull(project);
    assertEquals("Test Field", project.getName());
    assertEquals(200.0, project.getCapexMusd(), 0.01);
    assertEquals(400.0, project.getNpvMusd(), 0.01);
    assertEquals(0.8, project.getProbabilityOfSuccess(), 0.01);
  }

  @Test
  @DisplayName("Test annual budget constraints")
  void testAnnualBudgetConstraints() {
    optimizer.setAnnualBudget(2025, 200.0);
    optimizer.setAnnualBudget(2026, 250.0);

    optimizer.addProject("Field A", 300.0, 400.0, ProjectType.DEVELOPMENT, 0.9);

    PortfolioResult result = optimizer.optimize(OptimizationStrategy.GREEDY_NPV_RATIO);

    assertNotNull(result);
  }

  @ParameterizedTest
  @EnumSource(OptimizationStrategy.class)
  void enforcesTypeLimits(OptimizationStrategy strategy) {
    optimizer.setTotalBudget(1000.0);
    Project field = optimizer.addProject("Field A", 600, 900, ProjectType.DEVELOPMENT, 1.0);
    Project tieIn = optimizer.addProject("Tie-in B", 400, 500, ProjectType.TIEBACK, 1.0);
    Project well = optimizer.addProject("Well C", 300, 100, ProjectType.EXPLORATION, 1.0);
    optimizer.setMaxAllocation(ProjectType.DEVELOPMENT, 500.0);
    optimizer.setMinAllocation(ProjectType.EXPLORATION, 300.0);
    PortfolioResult result = optimizer.optimize(strategy);
    assertEquals(700.0, result.getTotalCapex(), 1e-9);
    assertEquals(600.0, result.getTotalNpv(), 1e-9);
    assertEquals(2, result.getSelectedProjects().size());
    assertTrue(result.getSelectedProjects().containsAll(List.of(tieIn, well)));
    assertEquals(List.of(field), result.getDeferredProjects());
  }

  @ParameterizedTest
  @EnumSource(OptimizationStrategy.class)
  void reconsidersDependentProjects(OptimizationStrategy strategy) {
    optimizer.setTotalBudget(1000.0);
    Project hub = optimizer.addProject("Hub", 600, 300, ProjectType.INFRASTRUCTURE, 1.0);
    Project tieIn = optimizer.addProject("Tie-in", 200, 600, ProjectType.TIEBACK, 1.0);
    tieIn.addDependency("Hub");
    PortfolioResult result = optimizer.optimize(strategy);
    assertEquals(List.of(hub, tieIn), result.getSelectedProjects());
    assertTrue(result.getDeferredProjects().isEmpty());
    assertEquals(800.0, result.getTotalCapex(), 1e-9);
    assertEquals(900.0, result.getTotalNpv(), 1e-9);
  }

  @ParameterizedTest
  @EnumSource(OptimizationStrategy.class)
  void rejectsUnaffordableMandatoryProject(OptimizationStrategy strategy) {
    optimizer.setTotalBudget(1000.0);
    optimizer.addProject("Safety upgrade", 1200, -50, ProjectType.INFRASTRUCTURE, 1.0).setMandatory(true);
    optimizer.addProject("Field A", 600, 900, ProjectType.DEVELOPMENT, 1.0);
    IllegalStateException failure = assertThrows(IllegalStateException.class, () -> optimizer.optimize(strategy));
    assertTrue(failure.getMessage().contains("Safety upgrade"));
  }

  @Test
  void selectsMandatoryPrerequisitesBeforeDiscretionaryProjects() {
    optimizer.setTotalBudget(800);
    Project hub = optimizer.addProject("Hub", 300, -20, ProjectType.INFRASTRUCTURE, 1.0);
    Project pipe = optimizer.addProject("Pipe", 200, 0, ProjectType.TIEBACK, 1.0);
    pipe.addDependency("Hub");
    Project safety = optimizer.addProject("Safety", 100, -40, ProjectType.IOR, 1.0);
    safety.addDependency("Pipe");
    safety.setMandatory(true);
    Project optional = optimizer.addProject("Optional", 300, 1000, ProjectType.DEVELOPMENT, 1.0);
    PortfolioResult result = optimizer.optimize(OptimizationStrategy.GREEDY_NPV_RATIO);
    assertEquals(List.of(hub, pipe, safety), result.getSelectedProjects());
    assertEquals(List.of(optional), result.getDeferredProjects());
    assertEquals(600.0, result.getTotalCapex(), 1e-9);
  }

  @Test
  void rejectsMissingAndCyclicMandatoryDependencies() {
    Project safety = optimizer.addProject("Safety", 30, -40, ProjectType.IOR, 1.0);
    safety.setMandatory(true);
    safety.addDependency("Hub");
    assertThrows(IllegalStateException.class, () -> optimizer.optimize(OptimizationStrategy.GREEDY_NPV_RATIO));
    Project hub = optimizer.addProject("Hub", 100, 200, ProjectType.INFRASTRUCTURE, 1.0);
    hub.addDependency("Safety");
    assertThrows(IllegalStateException.class, () -> optimizer.optimize(OptimizationStrategy.GREEDY_NPV_RATIO));
  }

  @Test
  void enforcesCumulativeTypeLimitAndPrioritizesMinimum() {
    optimizer.setTotalBudget(1000.0);
    Project field = optimizer.addProject("Field", 500, 1500, ProjectType.DEVELOPMENT, 1.0);
    Project expansion = optimizer.addProject("Expansion", 200, 300, ProjectType.DEVELOPMENT, 1.0);
    Project well = optimizer.addProject("Well", 500, 100, ProjectType.EXPLORATION, 1.0);
    optimizer.setMaxAllocation(ProjectType.DEVELOPMENT, 600.0);
    optimizer.setMinAllocation(ProjectType.EXPLORATION, 500.0);
    PortfolioResult result = optimizer.optimize(OptimizationStrategy.GREEDY_NPV_RATIO);
    assertEquals(List.of(well, field), result.getSelectedProjects());
    assertEquals(List.of(expansion), result.getDeferredProjects());
    optimizer.setTotalBudget(1200);
    result = optimizer.optimize(OptimizationStrategy.GREEDY_NPV_RATIO);
    assertEquals(List.of(well, field), result.getSelectedProjects());
    assertEquals(List.of(expansion), result.getDeferredProjects());
  }

  @Test
  void explicitlyRejectsUnmetMinimum() {
    optimizer.setTotalBudget(1000.0);
    optimizer.addProject("Well", 200, 100, ProjectType.EXPLORATION, 1.0);
    optimizer.setMinAllocation(ProjectType.EXPLORATION, 300.0);
    IllegalStateException failure = assertThrows(IllegalStateException.class,
        () -> optimizer.optimize(OptimizationStrategy.GREEDY_NPV_RATIO));
    assertTrue(failure.getMessage().contains("EXPLORATION"));
  }

  @Test
  void rejectsMandatoryAnnualAndTypeBudgetViolations() {
    optimizer.setTotalBudget(1000.0);
    optimizer.addProject("Safety", 300, -40, ProjectType.IOR, 1.0).setMandatory(true);
    optimizer.setAnnualBudget(2025, 100.0);
    assertThrows(IllegalStateException.class, () -> optimizer.optimize(OptimizationStrategy.GREEDY_NPV_RATIO));
    optimizer.setAnnualBudget(2025, 200.0);
    optimizer.setMaxAllocation(ProjectType.IOR, 250.0);
    assertThrows(IllegalStateException.class, () -> optimizer.optimize(OptimizationStrategy.GREEDY_NPV_RATIO));
  }

  @ParameterizedTest
  @EnumSource(value = OptimizationStrategy.class, names = {"GREEDY_NPV_RATIO", "GREEDY_ABSOLUTE_NPV"})
  void preservesUnconstrainedRanking(OptimizationStrategy strategy) {
    optimizer.setTotalBudget(1000.0);
    Project a = optimizer.addProject("Field A", 660, 700, ProjectType.DEVELOPMENT, 1.0);
    Project b = optimizer.addProject("Field B", 340, 330, ProjectType.DEVELOPMENT, 1.0);
    Project c = optimizer.addProject("Field C", 340, 330, ProjectType.DEVELOPMENT, 1.0);
    PortfolioResult result = optimizer.optimize(strategy);
    assertEquals(List.of(a, b), result.getSelectedProjects());
    assertEquals(List.of(c), result.getDeferredProjects());
    assertEquals(1030.0, result.getTotalNpv(), 1e-9);
  }

  @Test
  void rejectsInvalidAllocations() {
    assertThrows(IllegalArgumentException.class, () -> optimizer.setMaxAllocation(ProjectType.DEVELOPMENT, Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> optimizer.setMinAllocation(ProjectType.EXPLORATION, -1.0));
    assertThrows(IllegalArgumentException.class,
        () -> optimizer.setMinAllocation(ProjectType.EXPLORATION, Double.POSITIVE_INFINITY));
  }

  @Test
  void leavesOptionalMissingOrCyclicDependenciesDeferred() {
    Project a = optimizer.addProject("A", 100, 400, ProjectType.DEVELOPMENT, 1.0);
    Project b = optimizer.addProject("B", 100, 300, ProjectType.TIEBACK, 1.0);
    Project c = optimizer.addProject("C", 100, 200, ProjectType.IOR, 1.0);
    a.addDependency("B");
    b.addDependency("A");
    c.addDependency("Missing");
    PortfolioResult result = optimizer.optimize(OptimizationStrategy.GREEDY_NPV_RATIO);
    assertTrue(result.getSelectedProjects().isEmpty());
    assertEquals(List.of(a, b, c), result.getDeferredProjects());
  }
}

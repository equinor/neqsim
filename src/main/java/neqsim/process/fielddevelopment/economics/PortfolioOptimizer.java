package neqsim.process.fielddevelopment.economics;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Multi-field portfolio optimizer for capital-constrained investment decisions.
 *
 * <p>
 * Optimizes project selection across multiple fields subject to annual capital budget constraints. Uses value-based
 * ranking with optional risk weighting while respecting total, annual and project-type budget limits. The strategies
 * are greedy heuristics, not guarantees of a globally optimal or feasible portfolio.
 * </p>
 *
 * <h2>Optimization Approaches</h2>
 * <ul>
 * <li><b>Greedy NPV/CAPEX</b>: Rank by NPV/investment ratio, select until budget exhausted</li>
 * <li><b>Risk-Weighted</b>: Adjust ranking by probability of success</li>
 * <li><b>Balanced</b>: Ensure mix of project types (development, IOR, exploration)</li>
 * </ul>
 *
 * <h2>Example Usage</h2>
 *
 * <pre>{@code
 * PortfolioOptimizer optimizer = new PortfolioOptimizer();
 *
 * // Add projects
 * optimizer.addProject("Field A", 500.0, 850.0, ProjectType.DEVELOPMENT, 0.85);
 * optimizer.addProject("Field B", 300.0, 420.0, ProjectType.DEVELOPMENT, 0.90);
 * optimizer.addProject("Field C IOR", 100.0, 180.0, ProjectType.IOR, 0.95);
 * optimizer.addProject("Exploration X", 150.0, 600.0, ProjectType.EXPLORATION, 0.30);
 *
 * // Set annual budget constraints
 * optimizer.setAnnualBudget(2025, 400.0);
 * optimizer.setAnnualBudget(2026, 450.0);
 * optimizer.setAnnualBudget(2027, 350.0);
 *
 * // Optimize
 * PortfolioResult result = optimizer.optimize(OptimizationStrategy.GREEDY_NPV_RATIO);
 *
 * // Results
 * System.out.println("Selected projects: " + result.getSelectedProjects());
 * System.out.println("Portfolio NPV: " + result.getTotalNpv() + " MUSD");
 * System.out.println("Capital efficiency: " + result.getCapitalEfficiency());
 * }</pre>
 *
 * @author ESOL
 * @version 1.0
 */
public class PortfolioOptimizer implements Serializable {
  private static final long serialVersionUID = 1000L;

  /** Logger instance. */
  private static final Logger logger = LogManager.getLogger(PortfolioOptimizer.class);

  /**
   * Project type classification.
   */
  public enum ProjectType {
    /** New field development. */
    DEVELOPMENT,
    /** Improved oil recovery / infill. */
    IOR,
    /** Exploration / appraisal. */
    EXPLORATION,
    /** Tie-back to existing infrastructure. */
    TIEBACK,
    /** Infrastructure sharing. */
    INFRASTRUCTURE
  }

  /**
   * Optimization strategy.
   */
  public enum OptimizationStrategy {
    /** Greedy selection by NPV/CAPEX ratio. */
    GREEDY_NPV_RATIO,
    /** Greedy selection by absolute NPV. */
    GREEDY_ABSOLUTE_NPV,
    /** Risk-weighted NPV ranking. */
    RISK_WEIGHTED,
    /** Balanced portfolio across project types. */
    BALANCED,
    /** Maximize expected monetary value. */
    EMV_MAXIMIZATION
  }

  /**
   * Single project in the portfolio.
   */
  public static class Project implements Serializable {
    private static final long serialVersionUID = 1001L;

    private String name;
    private double capexMusd;
    private double npvMusd;
    private ProjectType type;
    private double probabilityOfSuccess;
    private int startYear;
    private Map<Integer, Double> capexProfile;
    private boolean mandatory;
    private List<String> dependencies;

    /**
     * Creates a new project.
     *
     * @param name project name
     * @param capexMusd total CAPEX in MUSD
     * @param npvMusd NPV in MUSD
     * @param type project type
     * @param probabilityOfSuccess probability (0-1)
     */
    public Project(String name, double capexMusd, double npvMusd, ProjectType type, double probabilityOfSuccess) {
      this.name = name;
      this.capexMusd = capexMusd;
      this.npvMusd = npvMusd;
      this.type = type;
      this.probabilityOfSuccess = probabilityOfSuccess;
      this.startYear = 2025;
      this.capexProfile = new HashMap<Integer, Double>();
      this.mandatory = false;
      this.dependencies = new ArrayList<String>();
    }

    /**
     * Get project name.
     *
     * @return project name
     */
    public String getName() {
      return name;
    }

    /**
     * Get total CAPEX.
     *
     * @return total CAPEX in MUSD
     */
    public double getCapexMusd() {
      return capexMusd;
    }

    /**
     * Get NPV.
     *
     * @return NPV in MUSD
     */
    public double getNpvMusd() {
      return npvMusd;
    }

    /**
     * Get project type.
     *
     * @return project type
     */
    public ProjectType getType() {
      return type;
    }

    /**
     * Get probability of success.
     *
     * @return probability of success (0-1)
     */
    public double getProbabilityOfSuccess() {
      return probabilityOfSuccess;
    }

    /**
     * Get start year.
     *
     * @return start year
     */
    public int getStartYear() {
      return startYear;
    }

    /**
     * Set start year.
     *
     * @param year the start year to set
     */
    public void setStartYear(int year) {
      this.startYear = year;
    }

    /**
     * Set CAPEX profile by year.
     *
     * @param profile the CAPEX profile map with year as key and CAPEX value as value
     */
    public void setCapexProfile(Map<Integer, Double> profile) {
      this.capexProfile = profile;
    }

    /**
     * Get CAPEX profile.
     *
     * @return the CAPEX profile map with year as key and CAPEX value as value
     */
    public Map<Integer, Double> getCapexProfile() {
      return capexProfile;
    }

    /**
     * Get CAPEX for specific year.
     *
     * @param year the year to get CAPEX for
     * @return the CAPEX value for the specified year, or 0.0 if not defined
     */
    public double getCapexForYear(int year) {
      if (capexProfile.isEmpty()) {
        // Default: spread evenly over 2 years starting from startYear
        if (year == startYear || year == startYear + 1) {
          return capexMusd / 2.0;
        }
        return 0.0;
      }
      Double value = capexProfile.get(Integer.valueOf(year));
      return value != null ? value.doubleValue() : 0.0;
    }

    /**
     * Check if mandatory.
     *
     * @return true if this project is mandatory, false otherwise
     */
    public boolean isMandatory() {
      return mandatory;
    }

    /**
     * Set mandatory flag.
     *
     * @param mandatory true if this project is mandatory
     */
    public void setMandatory(boolean mandatory) {
      this.mandatory = mandatory;
    }

    /**
     * Get dependencies.
     *
     * @return the list of project names this project depends on
     */
    public List<String> getDependencies() {
      return dependencies;
    }

    /**
     * Add dependency.
     *
     * @param projectName the name of the project this project depends on
     */
    public void addDependency(String projectName) {
      dependencies.add(projectName);
    }

    /**
     * Calculate NPV/CAPEX ratio.
     *
     * @return the NPV divided by CAPEX, or 0.0 if CAPEX is zero
     */
    public double getNpvCapexRatio() {
      return capexMusd > 0 ? npvMusd / capexMusd : 0.0;
    }

    /**
     * Calculate expected monetary value.
     *
     * @return the expected monetary value (NPV times probability of success)
     */
    public double getEmv() {
      return npvMusd * probabilityOfSuccess;
    }

    /**
     * Calculate risk-weighted NPV ratio.
     *
     * @return the NPV/CAPEX ratio multiplied by probability of success
     */
    public double getRiskWeightedRatio() {
      return getNpvCapexRatio() * probabilityOfSuccess;
    }
  }

  /**
   * Portfolio optimization result.
   */
  public static class PortfolioResult implements Serializable {
    private static final long serialVersionUID = 1002L;

    private List<Project> selectedProjects;
    private List<Project> deferredProjects;
    private double totalNpv;
    private double totalCapex;
    private double totalEmv;
    private Map<Integer, Double> annualCapexUsed;
    private Map<Integer, Double> annualBudgetRemaining;
    private OptimizationStrategy strategy;

    /**
     * Creates a new result.
     */
    public PortfolioResult() {
      this.selectedProjects = new ArrayList<Project>();
      this.deferredProjects = new ArrayList<Project>();
      this.annualCapexUsed = new HashMap<Integer, Double>();
      this.annualBudgetRemaining = new HashMap<Integer, Double>();
    }

    /**
     * Get selected projects.
     *
     * @return list of selected projects
     */
    public List<Project> getSelectedProjects() {
      return selectedProjects;
    }

    /**
     * Get deferred projects.
     *
     * @return list of deferred projects
     */
    public List<Project> getDeferredProjects() {
      return deferredProjects;
    }

    /**
     * Get total NPV.
     *
     * @return total NPV value
     */
    public double getTotalNpv() {
      return totalNpv;
    }

    /**
     * Set total NPV.
     *
     * @param npv the total NPV value to set
     */
    public void setTotalNpv(double npv) {
      this.totalNpv = npv;
    }

    /**
     * Get total CAPEX.
     *
     * @return total CAPEX value
     */
    public double getTotalCapex() {
      return totalCapex;
    }

    /**
     * Set total CAPEX.
     *
     * @param capex the total CAPEX value to set
     */
    public void setTotalCapex(double capex) {
      this.totalCapex = capex;
    }

    /**
     * Get total EMV.
     *
     * @return total EMV value
     */
    public double getTotalEmv() {
      return totalEmv;
    }

    /**
     * Set total EMV.
     *
     * @param emv the total EMV value to set
     */
    public void setTotalEmv(double emv) {
      this.totalEmv = emv;
    }

    /**
     * Get capital efficiency (NPV/CAPEX).
     *
     * @return capital efficiency ratio
     */
    public double getCapitalEfficiency() {
      return totalCapex > 0 ? totalNpv / totalCapex : 0.0;
    }

    /**
     * Get annual CAPEX used.
     *
     * @return map of year to CAPEX used
     */
    public Map<Integer, Double> getAnnualCapexUsed() {
      return annualCapexUsed;
    }

    /**
     * Get annual budget remaining.
     *
     * @return map of year to budget remaining
     */
    public Map<Integer, Double> getAnnualBudgetRemaining() {
      return annualBudgetRemaining;
    }

    /**
     * Get strategy used.
     *
     * @return optimization strategy
     */
    public OptimizationStrategy getStrategy() {
      return strategy;
    }

    /**
     * Set strategy.
     *
     * @param strategy the optimization strategy to set
     */
    public void setStrategy(OptimizationStrategy strategy) {
      this.strategy = strategy;
    }

    /**
     * Get project count.
     *
     * @return number of selected projects
     */
    public int getProjectCount() {
      return selectedProjects.size();
    }

    /**
     * Generate summary report.
     *
     * @return formatted report string
     */
    public String generateReport() {
      StringBuilder sb = new StringBuilder();
      sb.append("=== PORTFOLIO OPTIMIZATION RESULT ===\n\n");
      sb.append("Strategy: ").append(strategy).append("\n\n");

      sb.append("SELECTED PROJECTS:\n");
      sb.append(String.format("%-20s %10s %10s %10s %8s%n", "Project", "CAPEX", "NPV", "NPV/CAPEX", "PoS"));
      sb.append("--------------------------------------------------------------------------------\n");

      for (Project p : selectedProjects) {
        sb.append(String.format("%-20s %10.1f %10.1f %10.2f %8.0f%%%n", p.getName(), p.getCapexMusd(), p.getNpvMusd(),
            p.getNpvCapexRatio(), p.getProbabilityOfSuccess() * 100));
      }

      sb.append("--------------------------------------------------------------------------------\n");
      sb.append(String.format("%-20s %10.1f %10.1f %10.2f%n", "TOTAL", totalCapex, totalNpv, getCapitalEfficiency()));

      if (!deferredProjects.isEmpty()) {
        sb.append("\nDEFERRED PROJECTS:\n");
        for (Project p : deferredProjects) {
          sb.append(String.format("  - %s (CAPEX: %.1f, NPV: %.1f)%n", p.getName(), p.getCapexMusd(), p.getNpvMusd()));
        }
      }

      sb.append("\nANNUAL BUDGET UTILIZATION:\n");
      for (Map.Entry<Integer, Double> entry : annualCapexUsed.entrySet()) {
        Double remaining = annualBudgetRemaining.get(entry.getKey());
        double budget = entry.getValue().doubleValue() + (remaining != null ? remaining.doubleValue() : 0.0);
        double utilization = budget > 0 ? entry.getValue().doubleValue() / budget * 100 : 0;
        sb.append(String.format("  %d: %.1f / %.1f MUSD (%.0f%% utilized)%n", entry.getKey(), entry.getValue(), budget,
            utilization));
      }

      return sb.toString();
    }
  }

  // ============================================================================
  // INSTANCE VARIABLES
  // ============================================================================

  /** List of candidate projects. */
  private List<Project> projects;

  /** Annual budget constraints (year to budget in MUSD). */
  private Map<Integer, Double> annualBudgets;

  /** Total budget constraint (across all years). */
  private double totalBudgetMusd;

  /** Minimum allocation per project type. */
  private Map<ProjectType, Double> minAllocationByType;

  /** Maximum allocation per project type. */
  private Map<ProjectType, Double> maxAllocationByType;

  // ============================================================================
  // CONSTRUCTORS
  // ============================================================================

  /**
   * Creates a new portfolio optimizer.
   */
  public PortfolioOptimizer() {
    this.projects = new ArrayList<Project>();
    this.annualBudgets = new HashMap<Integer, Double>();
    this.totalBudgetMusd = Double.MAX_VALUE;
    this.minAllocationByType = new HashMap<ProjectType, Double>();
    this.maxAllocationByType = new HashMap<ProjectType, Double>();
  }

  // ============================================================================
  // PROJECT MANAGEMENT
  // ============================================================================

  /**
   * Add a project to the portfolio candidates.
   *
   * @param name project name
   * @param capexMusd total CAPEX in MUSD
   * @param npvMusd NPV in MUSD
   * @param type project type
   * @param probabilityOfSuccess probability of success (0-1)
   * @return the created project for further configuration
   */
  public Project addProject(String name, double capexMusd, double npvMusd, ProjectType type,
      double probabilityOfSuccess) {
    Project p = new Project(name, capexMusd, npvMusd, type, probabilityOfSuccess);
    projects.add(p);
    return p;
  }

  /**
   * Add a project with detailed CAPEX profile.
   *
   * @param name project name
   * @param npvMusd NPV in MUSD
   * @param type project type
   * @param probabilityOfSuccess probability of success
   * @param capexProfile yearly CAPEX profile
   * @return the created project
   */
  public Project addProject(String name, double npvMusd, ProjectType type, double probabilityOfSuccess,
      Map<Integer, Double> capexProfile) {
    double totalCapex = 0.0;
    for (Double v : capexProfile.values()) {
      totalCapex += v.doubleValue();
    }
    Project p = new Project(name, totalCapex, npvMusd, type, probabilityOfSuccess);
    p.setCapexProfile(capexProfile);
    projects.add(p);
    return p;
  }

  /**
   * Add a project directly.
   *
   * @param project the project to add
   */
  public void addProject(Project project) {
    projects.add(project);
  }

  /**
   * Get all candidate projects.
   *
   * @return list of projects
   */
  public List<Project> getProjects() {
    return projects;
  }

  /**
   * Clear all projects.
   */
  public void clearProjects() {
    projects.clear();
  }

  // ============================================================================
  // BUDGET CONSTRAINTS
  // ============================================================================

  /**
   * Set annual budget constraint.
   *
   * @param year the year
   * @param budgetMusd budget in MUSD
   */
  public void setAnnualBudget(int year, double budgetMusd) {
    annualBudgets.put(Integer.valueOf(year), Double.valueOf(budgetMusd));
  }

  /**
   * Set total budget constraint across all years.
   *
   * @param totalMusd total budget in MUSD
   */
  public void setTotalBudget(double totalMusd) {
    this.totalBudgetMusd = totalMusd;
  }

  /**
   * Set minimum total CAPEX allocation for a project type. The greedy selection prioritizes eligible projects of types
   * with unmet minimums and throws if the resulting allocation does not satisfy this minimum.
   *
   * @param type project type
   * @param minMusd minimum CAPEX allocation
   */
  public void setMinAllocation(ProjectType type, double minMusd) {
    if (type == null || !Double.isFinite(minMusd) || minMusd < 0.0) {
      throw new IllegalArgumentException("Minimum allocation must be finite and nonnegative, with a project type");
    }
    minAllocationByType.put(type, Double.valueOf(minMusd));
  }

  /**
   * Set maximum total CAPEX allocation for a project type, including mandatory projects.
   *
   * @param type project type
   * @param maxMusd maximum CAPEX allocation
   */
  public void setMaxAllocation(ProjectType type, double maxMusd) {
    if (type == null || Double.isNaN(maxMusd) || maxMusd < 0.0) {
      throw new IllegalArgumentException("Maximum allocation must be nonnegative, with a project type");
    }
    maxAllocationByType.put(type, Double.valueOf(maxMusd));
  }

  // ============================================================================
  // OPTIMIZATION
  // ============================================================================

  /**
   * Optimize the portfolio using the specified strategy.
   *
   * @param strategy optimization strategy
   * @return portfolio result
   * @throws IllegalStateException if mandatory projects or prerequisites cannot be selected, or the greedy result does
   * not meet the configured allocation floors
   */
  public PortfolioResult optimize(OptimizationStrategy strategy) {
    logger.info("Starting portfolio optimization with strategy: {}", strategy);

    switch (strategy) {
    case GREEDY_NPV_RATIO:
      return optimizeGreedyNpvRatio();
    case GREEDY_ABSOLUTE_NPV:
      return optimizeGreedyAbsoluteNpv();
    case RISK_WEIGHTED:
      return optimizeRiskWeighted();
    case EMV_MAXIMIZATION:
      return optimizeEmv();
    case BALANCED:
      return optimizeBalanced();
    default:
      return optimizeGreedyNpvRatio();
    }
  }

  /**
   * Optimize using greedy NPV/CAPEX ratio selection.
   *
   * @return optimized portfolio result
   */
  private PortfolioResult optimizeGreedyNpvRatio() {
    List<Project> sorted = new ArrayList<Project>(projects);
    Collections.sort(sorted, new Comparator<Project>() {
      @Override
      public int compare(Project a, Project b) {
        return Double.compare(b.getNpvCapexRatio(), a.getNpvCapexRatio());
      }
    });
    return selectProjects(sorted, OptimizationStrategy.GREEDY_NPV_RATIO);
  }

  /**
   * Optimize using greedy absolute NPV selection.
   *
   * @return optimized portfolio result
   */
  private PortfolioResult optimizeGreedyAbsoluteNpv() {
    List<Project> sorted = new ArrayList<Project>(projects);
    Collections.sort(sorted, new Comparator<Project>() {
      @Override
      public int compare(Project a, Project b) {
        return Double.compare(b.getNpvMusd(), a.getNpvMusd());
      }
    });
    return selectProjects(sorted, OptimizationStrategy.GREEDY_ABSOLUTE_NPV);
  }

  /**
   * Optimize using risk-weighted NPV ratio.
   *
   * @return optimized portfolio result
   */
  private PortfolioResult optimizeRiskWeighted() {
    List<Project> sorted = new ArrayList<Project>(projects);
    Collections.sort(sorted, new Comparator<Project>() {
      @Override
      public int compare(Project a, Project b) {
        return Double.compare(b.getRiskWeightedRatio(), a.getRiskWeightedRatio());
      }
    });
    return selectProjects(sorted, OptimizationStrategy.RISK_WEIGHTED);
  }

  /**
   * Optimize using expected monetary value.
   *
   * @return optimized portfolio result
   */
  private PortfolioResult optimizeEmv() {
    List<Project> sorted = new ArrayList<Project>(projects);
    Collections.sort(sorted, new Comparator<Project>() {
      @Override
      public int compare(Project a, Project b) {
        return Double.compare(b.getEmv(), a.getEmv());
      }
    });
    return selectProjects(sorted, OptimizationStrategy.EMV_MAXIMIZATION);
  }

  /**
   * Optimize with balanced allocation across project types.
   *
   * @return optimized portfolio result
   */
  private PortfolioResult optimizeBalanced() {
    // Group projects by type
    Map<ProjectType, List<Project>> byType = new HashMap<ProjectType, List<Project>>();
    for (Project p : projects) {
      List<Project> list = byType.get(p.getType());
      if (list == null) {
        list = new ArrayList<Project>();
        byType.put(p.getType(), list);
      }
      list.add(p);
    }

    // Sort each group by NPV/CAPEX ratio
    for (List<Project> list : byType.values()) {
      Collections.sort(list, new Comparator<Project>() {
        @Override
        public int compare(Project a, Project b) {
          return Double.compare(b.getNpvCapexRatio(), a.getNpvCapexRatio());
        }
      });
    }

    // Interleave selection from each type
    List<Project> balanced = new ArrayList<Project>();
    boolean added = true;
    int index = 0;
    while (added) {
      added = false;
      for (ProjectType type : ProjectType.values()) {
        List<Project> list = byType.get(type);
        if (list != null && index < list.size()) {
          balanced.add(list.get(index));
          added = true;
        }
      }
      index++;
    }

    return selectProjects(balanced, OptimizationStrategy.BALANCED);
  }

  /**
   * Select projects respecting budget constraints.
   *
   * @param ranked list of projects ranked by selection priority
   * @param strategy the optimization strategy being used
   * @return optimized portfolio result with selected projects
   */
  private PortfolioResult selectProjects(List<Project> ranked, OptimizationStrategy strategy) {
    PortfolioResult result = new PortfolioResult();
    result.setStrategy(strategy);

    // Initialize budget tracking
    Map<Integer, Double> remainingBudget = new HashMap<Integer, Double>(annualBudgets);
    double remainingTotal = totalBudgetMusd;

    List<Project> selected = result.getSelectedProjects();
    Set<Project> required = mandatoryClosure(ranked);

    // Select mandatory projects and their prerequisites before discretionary spending.
    while (!selected.containsAll(required)) {
      boolean added = false;
      for (Project p : ranked) {
        if (!required.contains(p) || selected.contains(p) || !dependenciesSatisfied(p, selected)) {
          continue;
        }
        if (!canAfford(p, remainingBudget, remainingTotal) || exceedsTypeLimit(p, selected)) {
          throw new IllegalStateException(
              "Mandatory project or prerequisite '" + p.getName() + "' does not fit total, annual or type budget");
        }
        selected.add(p);
        remainingTotal -= p.getCapexMusd();
        deductCapex(p, remainingBudget);
        added = true;
      }
      if (!added) {
        throw new IllegalStateException("Mandatory projects have cyclic dependencies");
      }
    }

    // Revisit the ranking after each addition: an earlier deferred project may now be eligible.
    // First consider eligible projects of types whose minimum allocation has not been reached.
    Set<Project> waiting = new LinkedHashSet<Project>(ranked);
    waiting.removeAll(required);
    waiting.removeIf(p -> p.getNpvMusd() <= 0.0);
    while (true) {
      Project next = minAllocationByType.isEmpty() ? null
          : nextEligible(waiting, selected, remainingBudget, remainingTotal, true);
      if (next == null) {
        next = nextEligible(waiting, selected, remainingBudget, remainingTotal, false);
      }
      if (next == null) {
        break;
      }
      waiting.remove(next);
      selected.add(next);
      remainingTotal -= next.getCapexMusd();
      deductCapex(next, remainingBudget);
    }

    for (Map.Entry<ProjectType, Double> entry : minAllocationByType.entrySet()) {
      double used = allocatedToType(entry.getKey(), selected);
      if (used < entry.getValue().doubleValue()) {
        throw new IllegalStateException("Greedy selection did not meet minimum allocation for " + entry.getKey() + ": "
            + used + " MUSD selected, requires " + entry.getValue() + " MUSD");
      }
    }
    Set<Project> selectedSet = new HashSet<Project>(selected);
    for (Project p : ranked) {
      if (!selectedSet.contains(p)) {
        result.getDeferredProjects().add(p);
      }
    }

    // Calculate totals
    double totalNpv = 0.0;
    double totalCapex = 0.0;
    double totalEmv = 0.0;
    for (Project p : result.getSelectedProjects()) {
      totalNpv += p.getNpvMusd();
      totalCapex += p.getCapexMusd();
      totalEmv += p.getEmv();
    }
    result.setTotalNpv(totalNpv);
    result.setTotalCapex(totalCapex);
    result.setTotalEmv(totalEmv);

    // Calculate budget utilization
    for (Map.Entry<Integer, Double> entry : annualBudgets.entrySet()) {
      double budget = entry.getValue().doubleValue();
      Double remaining = remainingBudget.get(entry.getKey());
      double used = budget - (remaining != null ? remaining.doubleValue() : 0.0);
      result.getAnnualCapexUsed().put(entry.getKey(), Double.valueOf(used));
      result.getAnnualBudgetRemaining().put(entry.getKey(), remaining);
    }

    logger.info("Portfolio optimization complete: {} projects selected, NPV = {} MUSD", result.getProjectCount(),
        result.getTotalNpv());

    return result;
  }

  /**
   * Find all mandatory projects and their transitive prerequisites, including nonpositive-NPV prerequisites.
   *
   * @param ranked candidate projects
   * @return required projects
   */
  private Set<Project> mandatoryClosure(List<Project> ranked) {
    Set<Project> required = new HashSet<Project>();
    List<Project> pending = new ArrayList<Project>();
    for (Project p : ranked) {
      if (p.isMandatory() && required.add(p)) {
        pending.add(p);
      }
    }
    for (int i = 0; i < pending.size(); i++) {
      Project p = pending.get(i);
      for (String name : p.getDependencies()) {
        Project dependency = null;
        for (Project candidate : ranked) {
          if (candidate.getName().equals(name)) {
            if (dependency != null) {
              throw new IllegalStateException("Ambiguous mandatory prerequisite '" + name + "' for " + p.getName());
            }
            dependency = candidate;
          }
        }
        if (dependency == null) {
          throw new IllegalStateException("Missing mandatory prerequisite '" + name + "' for " + p.getName());
        }
        if (required.add(dependency)) {
          pending.add(dependency);
        }
      }
    }
    return required;
  }

  /**
   * Select the first currently eligible optional project in rank order.
   *
   * @param waiting remaining positive-NPV projects in rank order
   * @param selected already selected projects
   * @param remainingBudget annual budget balances
   * @param remainingTotal remaining portfolio budget
   * @param floorsOnly consider only projects of types below their allocation floor
   * @return next project, or null if none fits
   */
  private Project nextEligible(Set<Project> waiting, List<Project> selected, Map<Integer, Double> remainingBudget,
      double remainingTotal, boolean floorsOnly) {
    for (Project p : waiting) {
      if (floorsOnly) {
        Double minimum = minAllocationByType.get(p.getType());
        if (minimum == null || allocatedToType(p.getType(), selected) >= minimum.doubleValue()) {
          continue;
        }
      }
      if (dependenciesSatisfied(p, selected) && canAfford(p, remainingBudget, remainingTotal)
          && !exceedsTypeLimit(p, selected)) {
        return p;
      }
    }
    return null;
  }

  /**
   * Determine whether selecting another project would exceed its type allocation limit.
   *
   * @param p candidate project
   * @param selected already selected projects
   * @return true if the limit would be exceeded
   */
  private boolean exceedsTypeLimit(Project p, List<Project> selected) {
    Double maximum = maxAllocationByType.get(p.getType());
    return maximum != null && allocatedToType(p.getType(), selected) + p.getCapexMusd() > maximum.doubleValue();
  }

  /**
   * Sum the selected lifetime CAPEX for one project type.
   *
   * @param type project type
   * @param selected already selected projects
   * @return total CAPEX in MUSD
   */
  private double allocatedToType(ProjectType type, List<Project> selected) {
    double used = 0.0;
    for (Project p : selected) {
      if (p.getType() == type) {
        used += p.getCapexMusd();
      }
    }
    return used;
  }

  /**
   * Check if a project can be afforded within budget constraints.
   *
   * @param p the project to check
   * @param remainingBudget map of year to remaining budget for that year
   * @param remainingTotal the total remaining budget across all years
   * @return true if the project can be afforded, false otherwise
   */
  private boolean canAfford(Project p, Map<Integer, Double> remainingBudget, double remainingTotal) {
    if (p.getCapexMusd() > remainingTotal) {
      return false;
    }

    // Check annual constraints
    for (Map.Entry<Integer, Double> entry : annualBudgets.entrySet()) {
      int year = entry.getKey().intValue();
      double projectCapex = p.getCapexForYear(year);
      Double remaining = remainingBudget.get(entry.getKey());
      if (remaining != null && projectCapex > remaining.doubleValue()) {
        return false;
      }
    }

    return true;
  }

  /**
   * Deduct project CAPEX from remaining budgets.
   *
   * @param p the project whose CAPEX should be deducted
   * @param remainingBudget map of year to remaining budget to update
   */
  private void deductCapex(Project p, Map<Integer, Double> remainingBudget) {
    for (Map.Entry<Integer, Double> entry : annualBudgets.entrySet()) {
      int year = entry.getKey().intValue();
      double projectCapex = p.getCapexForYear(year);
      if (projectCapex > 0) {
        Double remaining = remainingBudget.get(entry.getKey());
        if (remaining != null) {
          remainingBudget.put(entry.getKey(), Double.valueOf(remaining.doubleValue() - projectCapex));
        }
      }
    }
  }

  /**
   * Check if all dependencies are satisfied.
   *
   * @param p the project to check dependencies for
   * @param selected the list of already selected projects
   * @return true if all dependencies are satisfied, false otherwise
   */
  private boolean dependenciesSatisfied(Project p, List<Project> selected) {
    for (String dep : p.getDependencies()) {
      boolean found = false;
      for (Project s : selected) {
        if (s.getName().equals(dep)) {
          found = true;
          break;
        }
      }
      if (!found) {
        return false;
      }
    }
    return true;
  }

  // ============================================================================
  // ANALYSIS METHODS
  // ============================================================================

  /**
   * Compare multiple optimization strategies.
   *
   * @return map of strategy to result
   */
  public Map<OptimizationStrategy, PortfolioResult> compareStrategies() {
    Map<OptimizationStrategy, PortfolioResult> results = new HashMap<OptimizationStrategy, PortfolioResult>();
    for (OptimizationStrategy strategy : OptimizationStrategy.values()) {
      results.put(strategy, optimize(strategy));
    }
    return results;
  }

  /**
   * Generate comparison report for all strategies.
   *
   * @return formatted comparison report
   */
  public String generateComparisonReport() {
    Map<OptimizationStrategy, PortfolioResult> results = compareStrategies();

    StringBuilder sb = new StringBuilder();
    sb.append("=== PORTFOLIO STRATEGY COMPARISON ===\n\n");
    sb.append(String.format("%-25s %10s %10s %10s %8s%n", "Strategy", "Projects", "CAPEX", "NPV", "Efficiency"));
    sb.append("------------------------------------------------------------------------\n");

    for (Map.Entry<OptimizationStrategy, PortfolioResult> entry : results.entrySet()) {
      PortfolioResult r = entry.getValue();
      sb.append(String.format("%-25s %10d %10.1f %10.1f %8.2f%n", entry.getKey(), r.getProjectCount(),
          r.getTotalCapex(), r.getTotalNpv(), r.getCapitalEfficiency()));
    }

    return sb.toString();
  }
}

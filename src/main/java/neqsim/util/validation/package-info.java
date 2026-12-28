/**
 * Structured validation results for NeqSim.
 *
 * <p>
 * The core module keeps only {@link neqsim.util.validation.ValidationResult}, the container that every
 * {@code validateSetup()} implementation in thermodynamics and process equipment returns. It carries issues with a
 * severity level, a message and a remediation hint that both humans and AI agents can act upon.
 * </p>
 *
 * <h2>Quick Start:</h2>
 *
 * <pre>
 * {@code
 * ValidationResult result = separator.validateSetup();
 * if (!result.isValid()) {
 *   System.out.println(result.getReport());
 *   // Each issue includes: severity, message, remediation hint
 * }
 * }
 * </pre>
 *
 * <h2>Severity Levels:</h2>
 * <ul>
 * <li>{@code CRITICAL} - Blocks execution, must be fixed</li>
 * <li>{@code MAJOR} - Likely to cause incorrect results</li>
 * <li>{@code MINOR} - Unexpected but not fatal</li>
 * <li>{@code INFO} - Informational note</li>
 * </ul>
 *
 * <p>
 * The static validation facade {@code SimulationValidator}, the {@code AIIntegrationHelper} entry point and the module
 * contracts in {@code neqsim.util.validation.contracts} live in the {@code neqsim-mcp-server} module, which depends on
 * this core module. They share this package name but are not needed to run simulations.
 * </p>
 *
 * @see neqsim.util.annotation AI discovery annotations
 * @since 1.0
 */
package neqsim.util.validation;

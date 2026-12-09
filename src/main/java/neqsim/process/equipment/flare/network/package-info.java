/**
 * Unit operation and models for the hydraulics of a gas relief and flare header network.
 *
 * <p>
 * {@link neqsim.process.equipment.flare.network.FlareHeaderNetwork} is a unit operation that solves a network of relief
 * sources (pressure safety valves, blowdown valves and control valves), tail pipes, sub-headers, headers, a knock-out
 * drum and a flare tip from the tip pressure backward to every source. It reports static and total pressure,
 * temperature, velocity, Mach number and &rho;v<sup>2</sup> at both ends of each pipe and the back pressure of each
 * source. Parallel headers (flow splits) are solved for the split that balances the pressure at each dividing node.
 * </p>
 *
 * <p>
 * The network is added to a {@code ProcessSystem} like other equipment: its sources read process streams or valves, its
 * outlet stream feeds {@link neqsim.process.equipment.flare.Flare} or
 * {@link neqsim.process.equipment.flare.FlareStack}, its limits appear as capacity constraints, and it follows the
 * source flows in transient calculations.
 * </p>
 *
 * <p>
 * The other classes of the package are the parts of that model:
 * </p>
 * <ul>
 * <li>{@link neqsim.process.equipment.flare.network.FlareNetworkSource},
 * {@link neqsim.process.equipment.flare.network.FlareNetworkPipe} and
 * {@link neqsim.process.equipment.flare.network.FlareNetworkNode} hold the input and the results of one element.</li>
 * <li>{@link neqsim.process.equipment.flare.network.FlareFittingLosses} holds the loss correlations for pipes, size
 * changes and tees.</li>
 * <li>{@link neqsim.process.equipment.flare.network.FlareCompressibleFlow} holds the pressure change of compressible
 * gas flow through a pipe and a sudden size change.</li>
 * <li>{@link neqsim.process.equipment.flare.network.FlareGasStream} holds the gas properties of one stream along its
 * isenthalp, calculated with the NeqSim fluid of the source.</li>
 * </ul>
 *
 * <p>
 * Relief loads are established in {@code neqsim.process.safety.overpressure} and
 * {@code neqsim.process.safety.depressurization}. Acoustic-induced vibration of the solved network is checked with
 * {@code neqsim.process.safety.vibration.Tr1951AivNetwork.fromFlareNetwork}.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
package neqsim.process.equipment.flare.network;

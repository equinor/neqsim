import java.io.*;
import java.nio.file.*;
import neqsim.thermo.system.*;
import neqsim.thermo.phase.*;
import neqsim.util.serialization.*;

// Run with jshell --class-path neqsim-3.30.0.jar from the repository root.
// Maven Central JAR SHA-256: f7de4b1c3e80ca29b586875729e342c6e7cb6db144478425c9c97e950ba4ebdd.
Path dir = Paths.get("src", "test", "resources", "neqsim", "util", "serialization");
SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(298.15, 50.0);
fluid.addComponent("water", 55.5);
fluid.addComponent("Na+", 0.5);
fluid.addComponent("Cl-", 0.5);
fluid.setMixingRule(10);
fluid.init(0);
fluid.init(1);
try (ObjectOutputStream out = new ObjectOutputStream(new FileOutputStream(dir.resolve("legacy-3.30.0-cpamm.ser").toFile()))) { out.writeObject(fluid); }
NeqSimXtream.saveNeqsim(fluid, dir.resolve("legacy-3.30.0-cpamm.neqsim").toString());
((PhaseElectrolyteCPAMM) fluid.getPhase(0)).setShortRangeOn(false);
try (ObjectOutputStream out = new ObjectOutputStream(new FileOutputStream(dir.resolve("legacy-3.30.0-cpamm-short-range-off.ser").toFile()))) { out.writeObject(fluid); }
/exit

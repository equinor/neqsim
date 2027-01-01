#!/usr/bin/env bash
# Run from the repository root after sourcing OpenFOAM Foundation 13.
set -eo pipefail
: "${FOAM_TUTORIALS:?Source OpenFOAM Foundation 13 first}"
test "$WM_PROJECT_VERSION" = 13
out="$PWD/target/openfoam13"
mkdir -p target
mkdir "$out"
cp -RL "$FOAM_TUTORIALS/fluid/cavity" "$out/cavity"
cp -RL "$FOAM_TUTORIALS/multiphaseEuler/bubbleColumnLaminar" "$out/column"
rm "$out/cavity/constant/physicalProperties" "$out/column/constant/physicalProperties."{air,water}
./mvnw -B -ntp -pl :neqsim-process compile dependency:build-classpath -Dmdep.outputFile="$out/classpath"
java -cp "neqsim-process/target/classes:$(cat "$out/classpath")" examples/openfoam/GenerateTables.java "$out"
for caseName in cavity column; do
  (
    cd "$out/$caseName"
    # Leave the tutorial geometry and interphase models in place.
    # Use the enthalpy equation and a water temperature inside the sampled window.
    if [[ "$caseName" == column ]]; then
      sed -i 's/"e\.\*"/"h.*"/' system/fvSolution
      grep -F '"h.*"' system/fvSolution
      # Both materials occupy each cell initially. This exercises two energy
      # equations without solving temperature for an absent phase at startup.
      sed -i '/alpha\./{s/ 1;/ 0.95;/;s/ 0;/ 0.05;/;}' system/setFieldsDict
      grep -Eq 'alpha.air +0.05;' system/setFieldsDict
      grep -Eq 'alpha.water +0.95;' system/setFieldsDict
      foamDictionary 0/T.water -entry internalField -set 'uniform 310'
    else
      # A warm lid gives the first enthalpy solve a finite thermal driving force.
      sed -i '/movingWall/,/}/s/zeroGradient;/fixedValue; value uniform 305;/' 0/T
      grep -F 'value uniform 305;' 0/T
    fi
    control() { foamDictionary system/controlDict -entry "$1" -set "$2"; }
    control writeFormat ascii
    control writePrecision 12
    control deltaT 0.0001
    control endTime 0.001
    control writeControl timeStep
    control writeInterval 10
    blockMesh 2>&1 | tee log.blockMesh
    checkMesh 2>&1 | tee log.checkMesh
    grep -F 'Mesh OK' log.checkMesh
    if [[ "$caseName" == column ]]; then
      setFields 2>&1 | tee log.setFields
    fi
    foamRun 2>&1 | tee log.foamRun
    grep -E '^End[[:space:]]*$' log.foamRun
  )
  python3 examples/openfoam/check_fields.py "$out/$caseName"
done

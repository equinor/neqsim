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
cp -R "$out/column" "$out/three"
./mvnw -B -ntp -pl :neqsim-process compile dependency:build-classpath -Dmdep.outputFile="$out/classpath"
java -cp "neqsim-process/target/classes:$(cat "$out/classpath")" examples/openfoam/GenerateTables.java "$out"
cp "$out/column/constant/physicalProperties."{air,water} "$out/three/constant/"
cp -R "$out/cavity" "$out/fine"
cp -R "$out/cavity" "$out/half"
scripts="$PWD/examples/openfoam"
python3 "$scripts/test_lid.py"
python3 "$scripts/test_column.py"
cases=(cavity column fine half three)
# Clone before meshing or modifying any fields. Reuse the same Java
# dictionaries and final time for isolated and combined refinements.
for base in column three; do
  for variant in fine half outer single outer-fine outer-half outer-fine-half tight-fine-half \
      tight-12-fine-half tight-15-fine-half tight-15-fine-quarter tight-15-fine-eighth \
      tight-15-digits-fine-half tight-15-digits-fine-quarter tight-15-digits-fine-eighth tight-15-digits-pressure-fine-eighth; do
    cp -R "$out/$base" "$out/$base-$variant"
    cases+=("$base-$variant")
  done
done
# Separate laminar matrix: keep the original RAS controls unchanged.
for variant in lid lid-fine lid-half lid-fine-half lid-outer-fine-half lid-tight-fine-half \
    lid-tight-wide-fine-half lid-tight-fine-quarter lid-tight-wide-fine-quarter \
    lid-tight-{9,12,15}-fine-half lid-tight-{9,12,15}-wide-fine-quarter; do
  cp -R "$out/cavity" "$out/$variant"
  cases+=("$variant")
done
for caseName in "${cases[@]}"; do
  base=${caseName%%-*}
  (
    cd "$out/$caseName"
    # Leave the tutorial geometry and interphase models in place.
    # Use the enthalpy equation and a water temperature inside the sampled window.
    if [[ "$base" == column || "$base" == three ]]; then
      sed -i 's/"e\.\*"/"h.*"/' system/fvSolution
      grep -F '"h.*"' system/fvSolution
      # Both materials occupy each cell initially. This exercises two energy
      # equations without solving temperature for an absent phase at startup.
      sed -i '/alpha\./{s/ 1;/ 0.95;/;s/ 0;/ 0.05;/;}' system/setFieldsDict
      grep -Eq 'alpha.air +0.05;' system/setFieldsDict
      grep -Eq 'alpha.water +0.95;' system/setFieldsDict
      foamDictionary 0/T.water -entry internalField -set 'uniform 310'
      if [[ "$base" == three ]]; then
        python3 "$scripts/three_fluids.py" .
      fi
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
    case "$caseName" in
      column*|three*)
        control writeInterval 1
        # Cross both meshes with both timesteps at six outer corrections.
        # At fixed fine mesh, vary coupling first, then halve the step again.
        if [[ "$caseName" == *-half ]]; then
          control deltaT 0.00005
        fi
        if [[ "$caseName" == *-quarter ]]; then control deltaT 0.000025; fi
        if [[ "$caseName" == *-eighth ]]; then control deltaT 0.0000125; fi
        if [[ "$caseName" == *-fine* ]]; then
          sed -i 's/(25 75 1)/(50 150 1)/' system/blockMeshDict
          # The original box fills 53/75 rows. Preserve that volume
          # (106/150 rows) instead of re-rounding the 0.701 m cutoff.
          sed -i 's/0.701 /0.706666666667 /' system/setFieldsDict
        fi
        case "$caseName" in
          *-outer*)
            sed -Ei 's/(nOuterCorrectors +)3;/\16;/' system/fvSolution
            grep -Eq 'nOuterCorrectors +6;' system/fvSolution
            ;;
          *-tight*)
            outer=9
            case "$caseName" in
              *-tight-12-*) outer=12 ;;
              *-tight-15-*) outer=15 ;;
            esac
            foamDictionary system/fvSolution -entry PIMPLE/nOuterCorrectors -set "$outer"
            ;;
          *-single)
            sed -Ei 's/(nSubCycles +)2;/\11;/' system/fvSolution
            grep -Eq 'nSubCycles +1;' system/fvSolution
            ;;
        esac
        ;;
      lid*)
        # Grade towards +y. Last/first cell height = 0.01. Fourier is the
        # default laminar closure without the tutorial RAS transport file.
        foamDictionary constant/momentumTransport -entry simulationType -set laminar
        rm constant/thermophysicalTransport
        # Foundation 13 writes both model fields on every saved time.
        test ! -e system/functions
        cat > system/functions <<'EOF'
FoamFile
{
    format ascii;
    class dictionary;
    object functions;
}
#includeFunc wallHeatFlux
#includeFunc wallShearStress
EOF
        # At fixed resolution isolate correction count, then linear tolerances.
        outer=3
        if [[ "$caseName" == lid-outer-* || "$caseName" == lid-tight-* ]]; then outer=6; fi
        if [[ "$caseName" == lid-tight-* ]]; then
          # Match two existing six-correction baselines. Change only the
          # number of outer iterations, leaving relative tolerances intact.
          case "$caseName" in
            lid-tight-9-*) outer=9 ;;
            lid-tight-12-*) outer=12 ;;
            lid-tight-15-*) outer=15 ;;
          esac
          # Tighten the absolute tolerance on all three tutorial solver groups.
          sed -Ei '/tolerance +1e-0[56];/s/1e-0[56];/1e-09;/' system/fvSolution
          test "$(grep -Ec 'tolerance +1e-09;' system/fvSolution)" = 3
        fi
        foamDictionary system/fvSolution -entry PIMPLE/nOuterCorrectors -set "$outer"
        columns=20
        if [[ "$caseName" == *-wide-* ]]; then columns=40; fi
        rows=80
        if [[ "$caseName" == *-fine* ]]; then rows=160; fi
        sed -i "s/(20 20 1) simpleGrading (1 1 1)/($columns $rows 1) simpleGrading (1 0.01 1)/" system/blockMeshDict
        control writeInterval 1
        if [[ "$caseName" == *-half ]]; then control deltaT 0.00005; fi
        if [[ "$caseName" == *-quarter ]]; then control deltaT 0.000025; fi
        ;;
      fine) sed -i 's/(20 20 1)/(40 40 1)/' system/blockMeshDict ;;
      half)
        control deltaT 0.00005
        control writeInterval 20
        ;;
    esac
    blockMesh 2>&1 | tee log.blockMesh
    checkMesh 2>&1 | tee log.checkMesh
    grep -F 'Mesh OK' log.checkMesh
    if [[ "$base" == column || "$base" == three ]]; then
      setFields 2>&1 | tee log.setFields
      # Keep the mesh and initial fields at the baseline precision. Change
      # only solver output first, then pressure tolerance at fixed precision.
      if [[ "$caseName" == *-digits-* ]]; then
        control writePrecision 17
      fi
      if [[ "$caseName" == *-pressure-* ]]; then
        # p_rghFinal inherits p_rgh. Keep the h and U settings identical.
        grep -F '$p_rgh' system/fvSolution
        foamDictionary system/fvSolution -entry solvers/p_rgh/tolerance -set 1e-11
      fi
    fi
    /usr/bin/time -f "wall_s=%e max_rss_KiB=%M" -o resources.txt foamRun 2>&1 | tee log.foamRun | tail -n 20
    cat resources.txt
    grep -E '^End[[:space:]]*$' log.foamRun
  )
  python3 examples/openfoam/balances.py "$out/$caseName" 2>&1 | tee "$out/$caseName/log.balance"
done

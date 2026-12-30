import re
import unittest
from pathlib import Path
from urllib.parse import unquote

DOCS_DIR = Path(__file__).resolve().parent
REPOSITORY_ROOT = DOCS_DIR.parent
MIXING_RULE_GUIDE = DOCS_DIR / "thermo" / "mixing_rules_guide.md"
THERMODYNAMIC_MODELS = DOCS_DIR / "thermo" / "thermodynamic_models.md"
MIXING_RULE_HANDLER = (
    REPOSITORY_ROOT
    / "neqsim-thermo/src/main/java/neqsim/thermo/mixingrule/EosMixingRuleHandler.java"
)
MIXING_RULE_TYPES = (
    REPOSITORY_ROOT
    / "neqsim-thermo/src/main/java/neqsim/thermo/mixingrule/EosMixingRuleType.java"
)
MODIFIED_HV_COMPONENT = (
    REPOSITORY_ROOT
    / "neqsim-thermo/src/main/java/neqsim/thermo/component/ComponentGENRTLmodifiedHV.java"
)
EOS_MIXING_RULE_INTERFACE = (
    REPOSITORY_ROOT
    / "neqsim-thermo/src/main/java/neqsim/thermo/mixingrule/EosMixingRulesInterface.java"
)
CLASSIC_TX_DIRECTIONAL_TEST = (
    REPOSITORY_ROOT
    / "neqsim-process/src/test/java/neqsim/thermo/mixingrule/ClassicTxDirectionalTemperatureTest.java"
)

CLASSIC_T_EQUATION = (
    r"k_{ij}(T) = k_{ij,0} + k_{ij,T} " r"\left(\frac{T}{273.15\ \mathrm{K}} - 1\right)"
)
CLASSIC_T2_EQUATION = r"k_{ij}(T) = k_{ij,0} + \frac{k_{ij,T}}{T}"


def heading_slugs(content):
    content_without_fences = re.sub(
        r"```.*?```",
        "",
        content,
        flags=re.DOTALL,
    )
    return {
        re.sub(r"[^a-z0-9 -]", "", heading.lower()).strip().replace(" ", "-")
        for heading in re.findall(
            r"^#{1,6}\s+(.+)$",
            content_without_fences,
            flags=re.MULTILINE,
        )
    }


def resolve_internal_target(source_path, destination):
    target, _, fragment = unquote(destination).partition("#")
    if not target:
        return source_path, fragment

    target_path = (source_path.parent / target).resolve()
    if not target_path.is_file():
        raise AssertionError(f"Unresolved link from {source_path}: {destination}")
    return target_path, fragment


class MixingRulesDocumentationContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.documents = {
            MIXING_RULE_GUIDE: MIXING_RULE_GUIDE.read_text(encoding="utf-8"),
            THERMODYNAMIC_MODELS: THERMODYNAMIC_MODELS.read_text(encoding="utf-8"),
        }
        cls.mixing_rule_handler = MIXING_RULE_HANDLER.read_text(encoding="utf-8")
        cls.mixing_rule_types = MIXING_RULE_TYPES.read_text(encoding="utf-8")
        cls.modified_hv_component = MODIFIED_HV_COMPONENT.read_text(encoding="utf-8")
        cls.eos_mixing_rule_interface = EOS_MIXING_RULE_INTERFACE.read_text(
            encoding="utf-8"
        )
        cls.classic_tx_directional_test = CLASSIC_TX_DIRECTIONAL_TEST.read_text(
            encoding="utf-8"
        )

    def test_structure_and_internal_links_are_source_safe(self):
        markdown_links = re.compile(r"(?<!!)\[[^\]]+\]\(([^)]+)\)")

        for source_path, content in self.documents.items():
            content_without_fences = re.sub(
                r"```.*?```",
                "",
                content,
                flags=re.DOTALL,
            )
            with self.subTest(source=source_path.name):
                self.assertTrue(content.startswith("---\n"))
                self.assertEqual(content.count("```") % 2, 0)
                self.assertNotRegex(
                    content_without_fences,
                    re.compile(r"^# ", re.MULTILINE),
                )

            for destination in markdown_links.findall(content):
                if destination.startswith(("http://", "https://", "mailto:")):
                    continue

                target, _, fragment = destination.partition("#")
                if target:
                    with self.subTest(
                        source=source_path.name,
                        destination=destination,
                    ):
                        self.assertTrue(
                            target.endswith(".md"),
                            "Documentation source links must include .md",
                        )

                target_path, resolved_fragment = resolve_internal_target(
                    source_path,
                    destination,
                )
                if fragment:
                    with self.subTest(
                        source=source_path.name,
                        destination=destination,
                    ):
                        self.assertEqual(fragment, resolved_fragment)
                        self.assertIn(
                            resolved_fragment,
                            heading_slugs(target_path.read_text(encoding="utf-8")),
                        )

    def test_temperature_dependent_equations_match_current_source(self):
        source_contracts = (
            "return new ClassicSRKT();",
            "return new ClassicSRKT(1);",
            (
                "return intparam[i][j] + intparamT[i][j] "
                "* (temperature / 273.15 - 1.0);"
            ),
            ("return intparam[i][j] + intparamT[i][j] " "/ temperature;"),
        )
        for source_contract in source_contracts:
            with self.subTest(source_contract=source_contract):
                self.assertIn(source_contract, self.mixing_rule_handler)

        self.assertRegex(
            self.mixing_rule_handler,
            re.compile(
                r"else if \(i == 8\).*?return new ClassicSRKT\(\);",
                flags=re.DOTALL,
            ),
        )
        self.assertRegex(
            self.mixing_rule_handler,
            re.compile(
                r"else if \(i == 12\).*?return new ClassicSRKT\(1\);",
                flags=re.DOTALL,
            ),
        )

        for source_path, content in self.documents.items():
            with self.subTest(source=source_path.name):
                self.assertIn(CLASSIC_T_EQUATION, content)
                self.assertIn(CLASSIC_T2_EQUATION, content)
                self.assertNotIn(
                    r"k_{ij,0} + k_{ij,T} \cdot T",
                    content,
                )

    def test_parameter_units_and_custom_example_are_unambiguous(self):
        guide = self.documents[MIXING_RULE_GUIDE]
        models = self.documents[THERMODYNAMIC_MODELS]

        for content in (guide, models):
            with self.subTest(document="guide" if content is guide else "models"):
                self.assertIn("273.15 K", content)
                self.assertIn("dimensionless", content)
                self.assertIn("units of kelvin", content)

        for documented_call in (
            "temperatureDependentFluid.setMixingRule(EosMixingRuleType.CLASSIC_T);",
            "temperatureDependentRule.setBinaryInteractionParameter(",
            "temperatureDependentRule.setBinaryInteractionParameterT1(",
        ):
            with self.subTest(documented_call=documented_call):
                self.assertIn(documented_call, guide)

        self.assertIn(
            "fluid.setMixingRule(EosMixingRuleType.CLASSIC_T);",
            models,
        )

    def test_classic_tx_directional_temperature_example_matches_current_source(self):
        guide = self.documents[MIXING_RULE_GUIDE]

        reset = "phase.resetMixingRule(EosMixingRuleType.CLASSIC_TX_CPA);"
        examples = [
            block
            for block in re.findall(
                r"^```java\s*\n(.*?)^```", guide, re.MULTILINE | re.DOTALL
            )
            if reset in block
        ]
        self.assertEqual(
            len(examples), 1, "Expected one Java example that reselects rule 10"
        )
        statements = [
            line.partition("//")[0].strip() for line in examples[0].splitlines()
        ]
        load = "fluid.setMixingRule(10);"
        self.assertEqual(
            statements.count(load), 1, "Reloading rule 10 discards overrides"
        )
        self.assertEqual(statements.count(reset), 1)
        overrides = statements[statements.index(load) + 1 : statements.index(reset)]
        for column, setter in (
            ("cpakijx_SRK", "setBinaryInteractionParameterij"),
            ("cpakjix_SRK", "setBinaryInteractionParameterji"),
            ("cpakijxT_SRK", "setBinaryInteractionParameterijT1"),
            ("cpakjixT_SRK", "setBinaryInteractionParameterjiT1"),
        ):
            with self.subTest(column=column, setter=setter):
                self.assertRegex(
                    guide, rf"`{column}`[ \t]*\|[ \t]*`{setter}\(i, j, value\)`"
                )
                self.assertTrue(
                    any(
                        line.startswith(f"rule.{setter}(water, methane,")
                        for line in overrides
                    ),
                    f"Expected {setter} in the example between loading and reselecting rule 10",
                )

        for documented_contract in (
            "The values in this example are synthetic.",
            "ClassicTxDirectionalTemperatureTest",
        ):
            with self.subTest(documented_contract=documented_contract):
                self.assertIn(documented_contract, guide)

        for interface_contract in (
            "setBinaryInteractionParameterij(int i, int j, double value);",
            "setBinaryInteractionParameterji(int i, int j, double value);",
            "default void setBinaryInteractionParameterijT1(",
            "default void setBinaryInteractionParameterjiT1(",
            "default double getBinaryInteractionParameterijT1(",
            "default double getBinaryInteractionParameterjiT1(",
        ):
            with self.subTest(interface_contract=interface_contract):
                self.assertIn(interface_contract, self.eos_mixing_rule_interface)

        for regression_contract in (
            "interactionParameterWeighsTwoTemperatureDependentLimits",
            "temperatureDerivativesMatchFiniteDifferences",
            "compositionDerivativesMatchFiniteDifferences",
            "equalCoefficientsReproduceTheSharedCoefficientExactly",
            "missingOrBlankColumnsUseTheSharedCoefficient",
            "populatedColumnsKeepTheirDirection",
            "fourParameterPairSelectsCompositionDependentRuleAndStaysConsistent",
        ):
            with self.subTest(regression_contract=regression_contract):
                self.assertIn(regression_contract, self.classic_tx_directional_test)

    def test_huron_vidal_nrtl_example_matches_current_source(self):
        guide = self.documents[MIXING_RULE_GUIDE]
        marked_example = re.search(
            r"<!-- hv-nrtl-example:start -->\s*"
            r"```java\r?\n([\s\S]*?)"
            r"```\s*<!-- hv-nrtl-example:end -->",
            guide,
        )
        self.assertIsNotNone(marked_example)
        example = marked_example.group(1)

        for documented_call in (
            'fluid.setMixingRule("HV", "NRTL");',
            "HVMixingRulesInterface hvRule =",
            "hvRule.getHVDijParameter(0, 1)",
            "hvRule.getHVDijTParameter(0, 1)",
            "hvRule.getHValphaParameter(0, 1)",
            "double tau = dijK / temperatureK + dijT;",
            "new ThermodynamicOperations(fluid).TPflash();",
            "public final class HuronVidalNrtlExample",
        ):
            with self.subTest(documented_call=documented_call):
                self.assertIn(documented_call, example)

        self.assertNotRegex(example, r"System\.(?:out|err)")
        self.assertEqual(example.count("public static void main("), 1)
        self.assertIn("CLASSIC_HV(3)", self.mixing_rule_types)
        self.assertIn("HV(4)", self.mixing_rule_types)
        self.assertIn(
            "return new SRKHuronVidal2(phase, HValpha, HVDij, " "classicOrHV);",
            self.mixing_rule_handler,
        )
        self.assertIn(
            "return new SRKHuronVidal2(phase, HValpha, HVDij, " "HVDijT, classicOrHV);",
            self.mixing_rule_handler,
        )

        for selector in (
            'mixingRuleGEModel.equals("NRTL")',
            'mixingRuleGEModel.equals("NRTL_HV")',
            'mixingRuleGEModel.equals("UNIFAC")',
            'mixingRuleGEModel.equals("UNIFAC_PSRK")',
            'mixingRuleGEModel.equals("UNIFAC_UMRPRU")',
            'mixingRuleGEModel.equalsIgnoreCase("UNIQUAC")',
        ):
            with self.subTest(selector=selector):
                self.assertIn(selector, self.mixing_rule_handler)

        for source_formula in (
            "tau = Dji / (temperature) + DjiT;",
            "tau2 = Dij / (temperature) + DijT;",
        ):
            with self.subTest(source_formula=source_formula):
                self.assertIn(source_formula, self.modified_hv_component)

        for documentation_contract in (
            (
                r"$$a_{mix} = b_{mix} \left( \sum_i x_i \frac{a_i}{b_i} "
                r"- \frac{g_\infty^E}{\Lambda} \right)$$"
            ),
            r"Here $g_\infty^E$ is **molar** excess Gibbs energy",
            r"$\Lambda=\ln 2$ for SRK",
            r"\approx0.62322524$ for PR.",
            r"$$\tau_{ij}(T) = \frac{D_{ij}}{T} + D_{ij,T}.$$",
            "`Dij` has units of kelvin",
            "`DijT` is dimensionless",
            '`"UNIQUAC"` is explicitly rejected',
        ):
            with self.subTest(documentation_contract=documentation_contract):
                self.assertIn(documentation_contract, guide)


if __name__ == "__main__":
    unittest.main()

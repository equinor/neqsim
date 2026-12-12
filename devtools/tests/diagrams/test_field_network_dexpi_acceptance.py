import importlib.util
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[2] / "field_network_dexpi_acceptance.py"
SPEC = importlib.util.spec_from_file_location("field_network_dexpi_acceptance", SCRIPT)
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


def delivery(models=None, complete=True, hydraulic_state=False):
    return {
        "deliveryComplete": complete,
        "delivery": {
            "sourceEvidence": {
                "fieldEdgeProperties": {
                    edge_id: {"hydraulicModel": hydraulic_model}
                    for edge_id, hydraulic_model in (
                        models or MODULE.EXPECTED_HYDRAULIC_MODELS
                    ).items()
                },
                "hydraulicStateIncluded": hydraulic_state,
            }
        },
    }


def conformance(verdict="PASS", version="2.0.1", profile="Process"):
    return {
        "verdict": verdict,
        "identity": {"specificationVersion": version, "profile": profile},
    }


def test_accepts_exact_mixed_fidelity_identity_and_independent_consumer_pass():
    verdict, reasons = MODULE.assess_acceptance(delivery(), conformance())
    assert verdict == "PASS"
    assert reasons == []


def test_missing_independent_consumer_never_becomes_a_full_acceptance():
    verdict, reasons = MODULE.assess_acceptance(
        delivery(), conformance("PASS_NEQSIM_ONLY")
    )
    assert verdict == "FAIL"
    assert "PASS_NEQSIM_ONLY" in reasons[0]


def test_rejects_changed_edge_model_or_runtime_state_claim():
    models = dict(MODULE.EXPECTED_HYDRAULIC_MODELS)
    models["production-riser"] = "BEGGS_BRILL"
    verdict, reasons = MODULE.assess_acceptance(
        delivery(models=models, hydraulic_state=True), conformance()
    )
    assert verdict == "FAIL"
    assert any("hydraulic identity changed" in reason for reason in reasons)
    assert any("runtime state" in reason for reason in reasons)


def test_rejects_wrong_dexpi_version_or_profile():
    verdict, reasons = MODULE.assess_acceptance(
        delivery(), conformance(version="2.0.0", profile="Plant")
    )
    assert verdict == "FAIL"
    assert any("unexpected DEXPI identity" in reason for reason in reasons)

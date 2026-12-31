import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import check_optimization_notebooks  # noqa: E402

THERMO_CLASS = Path(
    "neqsim-thermo/target/classes/neqsim/thermo/system/SystemSrkEos.class"
)
PROCESS_CLASS = Path(
    "neqsim-process/target/classes/neqsim/process/processmodel/ProcessSystem.class"
)


def _create_workspace_classes(project_root):
    for relative_path in (THERMO_CLASS, PROCESS_CLASS):
        output = project_root / relative_path
        output.parent.mkdir(parents=True, exist_ok=True)
        output.touch()


def test_preflight_accepts_thermo_and_process_module_outputs(monkeypatch, tmp_path):
    _create_workspace_classes(tmp_path)
    called = []
    monkeypatch.setattr(check_optimization_notebooks, "PROJECT_ROOT", tmp_path)
    monkeypatch.setattr(
        check_optimization_notebooks,
        "run_one",
        lambda name, *args: called.append(name) or 0,
    )
    monkeypatch.setattr(
        sys,
        "argv",
        [
            "check_optimization_notebooks.py",
            "ProductionOptimizer_Tutorial",
            "--worker",
            "--output-dir",
            str(tmp_path / "output"),
        ],
    )

    assert check_optimization_notebooks.main() == 0
    assert called == ["ProductionOptimizer_Tutorial"]


@pytest.mark.parametrize("missing_class", [THERMO_CLASS, PROCESS_CLASS])
def test_preflight_requires_each_module_output(monkeypatch, tmp_path, missing_class):
    _create_workspace_classes(tmp_path)
    (tmp_path / missing_class).unlink()
    monkeypatch.setattr(check_optimization_notebooks, "PROJECT_ROOT", tmp_path)
    monkeypatch.setattr(
        sys,
        "argv",
        [
            "check_optimization_notebooks.py",
            "ProductionOptimizer_Tutorial",
            "--worker",
            "--output-dir",
            str(tmp_path / "output"),
        ],
    )

    with pytest.raises(SystemExit) as error:
        check_optimization_notebooks.main()

    assert error.value.code == 2

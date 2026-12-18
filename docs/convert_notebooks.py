"""
NeqSim Jupyter Notebook to Markdown Converter

This script converts Jupyter notebooks (.ipynb) in the docs/examples folder
to Markdown files for proper rendering on GitHub Pages.

Usage:
    python convert_notebooks.py

Requirements:
    pip install nbconvert nbformat
"""

import base64
import binascii
import json
import re
import sys
from pathlib import Path
from urllib.parse import quote

# These companion guides contain independently tested examples and are edited as Markdown.
HAND_MAINTAINED_GUIDES = {"AdvancedRiskFramework_Tutorial.md"}

NOTEBOOK_DOCUMENTATION_OVERRIDES = {
    "ESP_Pump_Tutorial": {
        "title": "ESP Pump Tutorial",
    },
    "MercuryRemoval_LNG_Pretreatment": {
        "title": "Mercury Removal in LNG Pre-Treatment",
        "description": (
            "Executable NeqSim mercury-removal screening with transient "
            "loading, preliminary design and cost boundaries, and internal "
            "verification"
        ),
        "show_generated_title": False,
        "strip_notebook_title": True,
        "colab_link_text": "open it in Google Colab",
    },
    "process equipmentutl": {
        "title": ("Reservoir-to-Market Optimisation with NeqSim Process Equipment"),
        "description": (
            "Partially executed reservoir-to-market process-equipment "
            "workflow; rerun all cells against current master before relying "
            "on the retained results."
        ),
        "show_generated_title": False,
    },
}


def get_notebook_documentation_metadata(notebook, notebook_name):
    """Return bounded legacy defaults updated by notebook-owned metadata."""

    documentation_metadata = dict(
        NOTEBOOK_DOCUMENTATION_OVERRIDES.get(notebook_name, {})
    )
    notebook_metadata = notebook.get("metadata", {}).get("neqsim_docs", {})
    if isinstance(notebook_metadata, dict):
        documentation_metadata.update(notebook_metadata)
    return documentation_metadata


def get_first_markdown_h1(notebook):
    """Return the first notebook-owned level-one heading, if present."""

    for cell in notebook.get("cells", []):
        if cell.get("cell_type") != "markdown":
            continue
        source = "".join(cell.get("source", []))
        match = re.search(r"(?m)^#\s+(.+?)\s*$", source)
        if match:
            return match.group(1).strip()
    return None


def resolve_notebook_documentation(notebook, notebook_name):
    """Resolve shared page and catalog metadata for one notebook."""

    documentation_metadata = get_notebook_documentation_metadata(
        notebook,
        notebook_name,
    )
    default_title = get_first_markdown_h1(notebook) or notebook_name.replace(
        "_", " "
    ).replace("-", " ")
    title = documentation_metadata.get("title", default_title)
    description = documentation_metadata.get(
        "description",
        (
            f"Notebook for {title}, including NeqSim Python examples "
            "and workflow context."
        ),
    )
    return documentation_metadata, title, description


# Ensure Unicode output works on Windows consoles (cp1252 by default).
for _stream in (sys.stdout, sys.stderr):
    try:
        _stream.reconfigure(encoding="utf-8")
    except (AttributeError, ValueError):
        pass


def escape_liquid_tags(content):
    """
    Escape Liquid template tags that would cause Jekyll errors.

    Only escape {{ }} when they look like Liquid variable interpolation,
    NOT when they're part of LaTeX equations (which typically use single braces).
    """
    # Only escape {{ ... }} patterns that look like Liquid variables
    # These typically have spaces around them and contain variable names
    # LaTeX uses single braces like \frac{a}{b}, not double braces

    # Pattern: {{ followed by word characters (possibly with dots/brackets), then }}
    # This matches {{ variable }} but not nested braces in LaTeX
    def escape_liquid_var(match):
        inner = match.group(1)
        # If it looks like a Liquid variable (word chars, dots, brackets, pipes)
        if re.match(r'^[\s\w\.\[\]\|\'":\-]+$', inner):
            return "{% raw %}{{" + inner + "}}{% endraw %}"
        return match.group(0)

    content = re.sub(r"\{\{([^{}]*)\}\}", escape_liquid_var, content)
    return content


def markdown_heading_anchor(heading):
    """Return the GitHub/Jekyll fragment generated for one Markdown heading."""

    heading = re.sub(r"<[^>]+>", "", heading)
    heading = re.sub(r"[\x60*_~]", "", heading)
    heading = re.sub(r"[^\w\- ]", "", heading.lower())
    return re.sub(r"\s+", "-", heading.strip())


def anchor_comparison_key(anchor):
    """Return punctuation-insensitive text for matching a legacy fragment."""

    return "".join(character for character in anchor.lower() if character.isalnum())


def repair_local_heading_links(content):
    """Repair unambiguous local heading links without touching code fences."""

    lines = content.splitlines(keepends=True)
    headings = []
    occurrences = {}
    fence_marker = None

    for line in lines:
        fence = re.match(r"^\s*(?P<fence>[\x60~]{3,})", line)
        if fence:
            marker = fence.group("fence")[0]
            if fence_marker is None:
                fence_marker = marker
            elif marker == fence_marker:
                fence_marker = None
            continue
        if fence_marker is not None:
            continue

        heading = re.match(r"^#{1,6}\s+(.+?)\s*$", line)
        if not heading:
            continue
        anchor = markdown_heading_anchor(heading.group(1))
        duplicate = occurrences.get(anchor, 0)
        occurrences[anchor] = duplicate + 1
        headings.append(anchor if duplicate == 0 else f"{anchor}-{duplicate}")

    heading_set = set(headings)
    local_link = re.compile(
        r"(?P<prefix>\[[^\]\n]+\]\(#)(?P<target>[^)\s]+)(?P<suffix>\))"
    )
    repaired = []
    fence_marker = None

    def replace_link(match):
        target = match.group("target")
        if target.lower() in heading_set:
            return match.group(0)

        target_key = anchor_comparison_key(target)
        candidates = [
            heading
            for heading in headings
            if anchor_comparison_key(heading).startswith(target_key)
        ]
        if not target_key or len(candidates) != 1:
            return match.group(0)
        return match.group("prefix") + candidates[0] + match.group("suffix")

    for line in lines:
        fence = re.match(r"^\s*(?P<fence>[\x60~]{3,})", line)
        if fence:
            marker = fence.group("fence")[0]
            if fence_marker is None:
                fence_marker = marker
            elif marker == fence_marker:
                fence_marker = None
            repaired.append(line)
            continue
        if fence_marker is not None:
            repaired.append(line)
        else:
            repaired.append(local_link.sub(replace_link, line))

    return "".join(repaired)


def stored_execution_counts(notebook):
    """Return the number of code cells with saved execution counts and the total."""
    counts = [
        cell.get("execution_count")
        for cell in notebook.get("cells", [])
        if cell.get("cell_type") == "code"
    ]
    return sum(count is not None for count in counts), len(counts)


def notebook_to_markdown(notebook_path):
    """
    Convert a notebook to Jekyll Markdown and extract stored PNG outputs.

    PNG results are written beside the notebook in ``figures/`` with stable,
    notebook-specific names. Repeated conversion replaces the same image files.

    Args:
        notebook_path: Path to the .ipynb file

    Returns:
        Markdown string with Jekyll front matter
    """
    with open(notebook_path, "r", encoding="utf-8") as f:
        nb = json.load(f)

    notebook_name = Path(notebook_path).stem
    documentation_metadata, title, description = resolve_notebook_documentation(
        nb,
        notebook_name,
    )
    generated_title = (
        f"# {title}\n\n"
        if documentation_metadata.get("show_generated_title", False)
        else ""
    )
    colab_link_text = documentation_metadata.get(
        "colab_link_text",
        "open in Google Colab",
    )
    strip_first_h1 = documentation_metadata.get(
        "strip_first_h1",
        documentation_metadata.get("strip_notebook_title", True),
    )
    title_yaml = json.dumps(str(title), ensure_ascii=False)
    description_yaml = json.dumps(str(description), ensure_ascii=False)
    encoded_notebook_filename = quote(
        f"{notebook_name}.ipynb",
        safe="",
    )

    executed, total = stored_execution_counts(nb)
    execution_note = ""
    if 0 < executed < total:
        execution_note = (
            f"\n>\n> **Execution status:** Partial — {executed} of {total} code cells "
            "retain execution counts. Rerun all cells against current `master` "
            "before relying on the results."
        )

    # Jekyll front matter
    front_matter = f"""---
layout: default
title: {title_yaml}
description: {description_yaml}
parent: Examples
nav_order: 1
---

{generated_title}> **Note:** This is an auto-generated Markdown version of the Jupyter notebook
> [`{notebook_name}.ipynb`](https://github.com/equinor/neqsim/blob/master/docs/examples/{encoded_notebook_filename}).
> You can also [view it on nbviewer](https://nbviewer.org/github/equinor/neqsim/blob/master/docs/examples/{encoded_notebook_filename})
> or [{colab_link_text}](https://colab.research.google.com/github/equinor/neqsim/blob/master/docs/examples/{encoded_notebook_filename}).{execution_note}

---

"""

    markdown_content = []
    first_h1_stripped = False

    for cell_index, cell in enumerate(nb.get("cells", [])):
        cell_type = cell.get("cell_type", "")
        source = "".join(cell.get("source", []))

        if cell_type == "markdown":
            if strip_first_h1 and not first_h1_stripped:
                # The Jekyll page title is supplied by front matter. Keep the
                # notebook's H1 for Colab while avoiding a duplicate page H1.
                source, replacements = re.subn(
                    r"(?m)^# [^\r\n]*(?:\r?\n){0,2}",
                    "",
                    source,
                    count=1,
                )
                first_h1_stripped = replacements == 1
            # Add markdown content directly
            markdown_content.append(source)
            markdown_content.append("\n\n")

        elif cell_type == "code":
            # Determine language from notebook metadata
            language = (
                nb.get("metadata", {}).get("language_info", {}).get("name", "python")
            )

            # Add code block
            markdown_content.append(f"```{language}\n")
            markdown_content.append(source)
            if not source.endswith("\n"):
                markdown_content.append("\n")
            markdown_content.append("```\n\n")

            # Add outputs if present
            outputs = cell.get("outputs", [])
            if outputs:
                has_output = False
                output_text = []
                image_links = []

                for output_index, output in enumerate(outputs):
                    output_type = output.get("output_type", "")

                    if output_type in ("display_data", "execute_result"):
                        image_data = output.get("data", {}).get("image/png")
                        if image_data is not None:
                            encoded = (
                                "".join(image_data)
                                if isinstance(image_data, list)
                                else image_data
                            )
                            try:
                                image_bytes = base64.b64decode(
                                    "".join(encoded.split()), validate=True
                                )
                            except (binascii.Error, ValueError, TypeError) as error:
                                raise ValueError(
                                    f"Invalid PNG output in {notebook_name}, cell {cell_index + 1}"
                                ) from error
                            if not image_bytes.startswith(b"\x89PNG\r\n\x1a\n"):
                                raise ValueError(
                                    f"Output is not PNG in {notebook_name}, cell {cell_index + 1}"
                                )
                            image_name = f"{notebook_name}_cell_{cell_index + 1}_output_{output_index + 1}.png"
                            image_path = (
                                Path(notebook_path).parent / "figures" / image_name
                            )
                            image_path.parent.mkdir(parents=True, exist_ok=True)
                            image_path.write_bytes(image_bytes)
                            image_links.append(
                                f"![Result figure from cell {cell_index + 1}]"
                                f"(figures/{quote(image_name, safe='-_.')})\n\n"
                            )
                            # The PNG is the useful representation, not Matplotlib's
                            # accompanying '<Figure size ...>' text/plain fallback.
                            continue

                    if output_type == "stream":
                        text = "".join(output.get("text", []))
                        if text.strip():
                            output_text.append(text)
                            has_output = True

                    elif output_type == "execute_result":
                        data = output.get("data", {})
                        if "text/plain" in data:
                            text = "".join(data["text/plain"])
                            if text.strip():
                                output_text.append(text)
                                has_output = True

                    elif output_type == "error":
                        # Include error traceback
                        traceback = output.get("traceback", [])
                        if traceback:
                            # Strip ANSI codes
                            error_text = "\n".join(traceback)
                            error_text = re.sub(r"\x1b\[[0-9;]*m", "", error_text)
                            output_text.append(f"Error: {error_text}")
                            has_output = True

                if has_output:
                    markdown_content.append("<details>\n<summary>Output</summary>\n\n")
                    markdown_content.append("```\n")
                    markdown_content.append("\n".join(output_text))
                    if not output_text[-1].endswith("\n"):
                        markdown_content.append("\n")
                    markdown_content.append("```\n\n")
                    markdown_content.append("</details>\n\n")

                markdown_content.extend(image_links)

    full_content = front_matter + "".join(markdown_content)
    full_content = repair_local_heading_links(full_content)

    # Escape Liquid tags
    full_content = escape_liquid_tags(full_content)

    return full_content.rstrip() + "\n"


def convert_all_notebooks(examples_dir):
    """
    Convert all notebooks in the examples directory to Markdown.

    Args:
        examples_dir: Path to the docs/examples directory
    """
    examples_path = Path(examples_dir)

    if not examples_path.exists():
        print(f"Error: Directory not found: {examples_dir}")
        return

    notebooks = list(examples_path.glob("*.ipynb"))

    if not notebooks:
        print("No notebooks found in examples directory")
        return

    print(f"Found {len(notebooks)} notebooks to convert:")

    for nb_path in notebooks:
        md_filename = nb_path.stem + ".md"
        if md_filename in HAND_MAINTAINED_GUIDES:
            continue
        md_path = examples_path / md_filename

        print(f"  Converting: {nb_path.name} -> {md_filename}")

        try:
            markdown = notebook_to_markdown(nb_path)
            with open(md_path, "w", encoding="utf-8") as f:
                f.write(markdown)
            print(f"    ✓ Successfully created {md_filename}")
        except (OSError, ValueError, TypeError, KeyError, AttributeError) as e:
            print(f"    ✗ Error converting {nb_path.name}: {e}")

    print("\nDone!")


CURATED_NOTEBOOKS = (
    {
        "title": "Complete Offshore Process Engineering Study",
        "description": (
            "Full three-stage oil/gas process benchmark, closed design loop, "
            "discipline results, closed-loop SIF/reliability/HAZOP-LOPA-SRS/"
            "facility-response lifecycle, revisioned model packages, change "
            "revalidation, method benchmarks, and inline PyDEXPI P&ID rendering"
        ),
        "path": (
            "examples/notebooks/" "complete_offshore_process_engineering_study.ipynb"
        ),
        "guide": "../integration/complete-offshore-process-engineering-study.md",
    },
    {
        "title": "Full DEXPI Engineering ProcessSystem",
        "description": (
            "Executed line-list, relief, SIL/PFD/voting, shutdown, PSV, "
            "blowdown/flare, materials, readiness, and governed DEXPI workflow"
        ),
        "path": ("examples/notebooks/" "dexpi_engineering_full_processsystem.ipynb"),
        "guide": "../integration/process-to-engineering-workflow.md",
    },
    {
        "title": "DEXPI Engineering ProcessModel",
        "description": (
            "Executed multi-area packages with area-specific engineering "
            "inputs and readiness comparison"
        ),
        "path": ("examples/notebooks/" "dexpi_engineering_processmodel.ipynb"),
        "guide": "../integration/process-to-engineering-workflow.md",
    },
    {
        "title": "DEXPI P&ID Visualization",
        "description": (
            "Executed, dependency-light native DEXPI/Proteus parser and "
            "deterministic structural P&ID PNG/SVG renderer with a committed "
            "figure"
        ),
        "path": "examples/notebooks/dexpi_pid_visualization.ipynb",
        "guide": "../integration/process-to-engineering-workflow.md",
    },
    {
        "title": "Energy Network Dispatch and Reporting",
        "description": (
            "Executed multi-source and multi-load electrical dispatch with "
            "priorities, shortage and curtailment allocation, cost, emissions, "
            "and auditable network reports"
        ),
        "path": (
            "examples/notebooks/energy_networks/"
            "01_energy_dispatch_and_reporting.ipynb"
        ),
        "guide": "../process/energy_dispatch.md",
    },
    {
        "title": "Rotating Equipment and Converter Maps",
        "description": (
            "Executed motor and VFD part-load performance, shaft coupling, "
            "and load-dependent generator and prime-mover efficiency maps"
        ),
        "path": (
            "examples/notebooks/energy_networks/"
            "02_rotating_equipment_and_converter_maps.ipynb"
        ),
        "guide": "../process/equipment/energy_conversion.md",
    },
    {
        "title": "Thermal Utilities and Hydraulics",
        "description": (
            "Executed utility mass-flow, temperature-quality, exergy, cooling-"
            "water pressure-drop, and pump-power screening workflow"
        ),
        "path": (
            "examples/notebooks/energy_networks/"
            "03_thermal_utilities_and_hydraulics.ipynb"
        ),
        "guide": "../process/thermal_utility_quality.md",
    },
    {
        "title": "Chronological Offshore Energy Benchmark",
        "description": (
            "Executed time-series energy balance, generator commitment, "
            "operating-cost and CO2 accounting, and offshore wind-gas benchmark"
        ),
        "path": (
            "examples/notebooks/energy_networks/"
            "04_time_series_commitment_offshore_benchmark.ipynb"
        ),
        "guide": "../process/offshore_energy_reference_case.md",
    },
)

JAVA_EXAMPLE_DESCRIPTIONS = {
    "EclipseE300ExportImportExample": "Eclipse E300 fluid export and import workflow",
    "FlowRegimeDebug": "Flow-regime diagnostic calculations",
    "FlowRegimeDetectionExample": "Flow-regime detection across operating cases",
    "MultiScenarioVFPExample": "Multi-scenario vertical-flow-performance comparison",
    "MultiphaseModelPressureDropComparison": (
        "Multiphase pressure-drop model comparison"
    ),
    "OffshoreEmissionReportingExample": "Offshore emissions accounting workflow",
    "RealTimeIntegrationExample": "Real-time process-data integration pattern",
    "SlugTrackingComparisonExample": "Slug-tracking model comparison",
    "TransientPipelineLiquidAccumulationExample": (
        "Transient pipeline liquid-accumulation study"
    ),
    "TwoFluidPipeExample": "Two-fluid pipe setup and reporting",
    "TwoFluidPipeSlugTrackingExample": "Two-fluid slug-tracking workflow",
    "TwoFluidPipelineLiquidAccumulationExample": (
        "Two-fluid pipeline accumulation study"
    ),
    "TwoFluidVsDriftFluxComparisonExample": ("Two-fluid and drift-flux comparison"),
    "WellToOilStabilizationExample": "Well-to-oil-stabilization process workflow",
}


def markdown_table_cell(value):
    """Return one normalized, escaped Markdown table cell."""

    return " ".join(str(value).split()).replace("|", r"\|")


def notebook_view_links(repository_path, markdown_path=None, guide=None):
    """Build URL-safe Markdown, nbviewer, and Colab links for one notebook."""

    encoded_repository_path = quote(repository_path, safe="/")
    links = []
    if guide:
        links.append(f"[Guide]({guide})")
    if markdown_path:
        links.append(f"[Markdown]({quote(markdown_path, safe='/')})")
    github_path = f"equinor/neqsim/blob/master/{encoded_repository_path}"
    links.append(f"[nbviewer](https://nbviewer.org/github/{github_path})")
    links.append(f"[Colab](https://colab.research.google.com/github/{github_path})")
    return r" \| ".join(links)


def notebook_stored_status(notebook):
    """Describe the execution evidence stored in one notebook."""

    code_cells = [
        cell for cell in notebook.get("cells", []) if cell.get("cell_type") == "code"
    ]
    outputs = [output for cell in code_cells for output in cell.get("outputs", [])]

    has_error = any(output.get("output_type") == "error" for output in outputs)
    has_stderr = any(output.get("name") == "stderr" for output in outputs)
    if has_error or has_stderr:
        raise ValueError("Notebook retains an exception or stderr output")

    executed_count, total = stored_execution_counts(notebook)
    if executed_count == total:
        return "Executed"
    if executed_count:
        return "Partial"
    return "Source only"


def create_examples_index(examples_dir):
    """
    Create an index.md file listing all notebooks.

    Args:
        examples_dir: Path to the docs/examples directory
    """
    examples_path = Path(examples_dir)
    notebooks = sorted(examples_path.glob("*.ipynb"))
    java_files = sorted(examples_path.glob("*.java"))
    md_files = sorted(
        [
            f
            for f in examples_path.glob("*.md")
            if f.name not in ["index.md", "README.md"]
            and not any(nb.stem == f.stem for nb in notebooks)
        ]
    )

    content = """---
layout: default
title: "Examples"
description: "NeqSim code examples and tutorials"
nav_order: 5
has_children: true
---

This section contains tutorials, code examples, and Jupyter notebooks demonstrating NeqSim capabilities.

## Maintained workflow notebooks

These repository workflows live under `examples/notebooks/` and are maintained
with their engineering guides. Their rows describe the validation evidence stored
with each notebook; follow the linked guide for exact scope and limitations.

| Notebook | Description | View Options |
|----------|-------------|--------------|
"""

    for entry in CURATED_NOTEBOOKS:
        content += (
            f"| **{markdown_table_cell(entry['title'])}** | "
            f"{markdown_table_cell(entry['description'])} | "
            f"{notebook_view_links(entry['path'], guide=entry.get('guide'))} |\n"
        )

    content += """
## Local notebook catalog

Stored status describes the committed notebook only; it is not a rerun against the
current `master` branch:

- **Executed** — every code cell has a stored execution count and there is no stored
  exception or standard-error stream.
- **Partial** — some, but not all, code cells have stored execution counts.
- **Source only** — no code cell has a stored execution count.

For engineering use, rerun from a clean environment, inspect all outputs, and validate
the model, units, assumptions, and operating range. A rendered Markdown page is a
reading aid, not execution evidence.

| Stored status | Notebook | Description | View options |
|---------------|----------|-------------|--------------|
"""

    for nb in notebooks:
        name = nb.stem
        with open(nb, "r", encoding="utf-8") as notebook_file:
            notebook = json.load(notebook_file)
        _, title, description = resolve_notebook_documentation(
            notebook,
            name,
        )
        links = notebook_view_links(
            f"docs/examples/{name}.ipynb",
            f"{name}.md",
        )
        stored_status = notebook_stored_status(notebook)
        content += (
            f"| **{stored_status}** | "
            f"**{markdown_table_cell(title)}** | "
            f"{markdown_table_cell(description)} | {links} |\n"
        )

    if java_files:
        content += """
## Standalone Java source examples

These files are outside Maven's compiled source tree. The
`StandaloneJavaDocumentationCompilationTest` compiles the exact catalog against the
current NeqSim API. This is build verification only, not runtime or engineering-result
validation. The files retain legacy console output; inspect assumptions and execute the
required workflow before engineering reuse. For a supported starting point, use the
[Java getting-started guide](../java-getting-started.md).

| Example | Build status | Capability |
|---------|---------------|------------|
"""
        for java_file in java_files:
            name = java_file.stem
            title = name.replace("_", " ")
            encoded_name = quote(java_file.name, safe="")
            description = JAVA_EXAMPLE_DESCRIPTIONS.get(name, "Java example")
            content += (
                f"| [{title}]({encoded_name}) | **Build-verified source** | "
                f"{description} |\n"
            )

    if md_files:
        content += """
## Other Tutorials

Additional documentation and guides:

"""
        for md_file in md_files:
            name = md_file.stem
            title = name.replace("_", " ").replace("-", " ").title()
            content += f"- [{title}]({quote(md_file.name, safe='')})\n"

    content += """
---

## Running the Notebooks

### Prerequisites

1. Install neqsim-python:
   ```bash
   pip install neqsim
   ```

2. Or open a Google Colab link above. Run and inspect the notebook's setup cell first; dependency installation and stored execution status vary by notebook.

### Local Jupyter Setup

```bash
# Create a virtual environment
python -m venv neqsim-env
source neqsim-env/bin/activate  # On Windows: neqsim-env\\Scripts\\activate

# Install dependencies
pip install neqsim jupyter matplotlib pandas numpy

# Start Jupyter
jupyter notebook
```

Then open any of the `.ipynb` files from this directory.
"""

    index_path = examples_path / "index.md"
    with open(index_path, "w", encoding="utf-8") as f:
        f.write(content)

    print(f"Created examples index: {index_path}")


if __name__ == "__main__":
    # Get the docs/examples directory
    script_dir = Path(__file__).parent
    examples_dir = script_dir / "examples"

    print("NeqSim Notebook Converter")
    print("=" * 50)

    # Convert all notebooks
    convert_all_notebooks(examples_dir)

    print()

    # Create index
    create_examples_index(examples_dir)

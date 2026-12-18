---
description: "Preserve the devtools source and installed package layout."
applyTo: "devtools/**"
---

# Devtools packaging layout

Keep installable devtools modules flat: `devtools/*.py` in the checkout
corresponds to `site-packages/*.py` after installation. Keep packaged resources
at the same relative paths in both layouts so module-directory-relative lookups
work in either environment. For example, `new_task.py` must be able to find
the adjacent `task_template/` directory.

Do not move these modules into a package or change their installed layout.
When adding or changing an installable module or its resources, update
`devtools/pyproject.toml` as needed and verify the relevant lookup both in the
checkout and in a non-editable installation without relying on the checkout.

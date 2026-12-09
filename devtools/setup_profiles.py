"""Discover optional, installed providers of NeqSim setup defaults."""

import os
from collections.abc import Mapping
from importlib.metadata import entry_points
from pathlib import Path

PROFILE_GROUP = "neqsim.setup_profiles"
PROFILE_KEYS = frozenset({"base_folder", "task_root", "document_root"})


def profile_defaults():
    """Return installed provider defaults, rejecting invalid or ambiguous values.

    Providers are zero-argument callables returning a mapping of supported
    setting names to absolute paths. An empty mapping means not applicable.
    ``base_folder`` supplies the shared parent for tasks and documents unless a
    more-specific profile root is provided.
    """
    defaults = {}
    owners = {}
    seen = set()
    for entry in entry_points(group=PROFILE_GROUP):
        identity = (entry.name, entry.value)
        if identity in seen:
            continue
        seen.add(identity)
        values = entry.load()()
        if not isinstance(values, Mapping):
            raise ValueError(f"Setup profile {entry.name!r} must return a mapping")
        for key, value in values.items():
            if key not in PROFILE_KEYS:
                raise ValueError(
                    f"Setup profile {entry.name!r} has unknown key {key!r}"
                )
            if not isinstance(value, str):
                raise ValueError(
                    f"Setup profile {entry.name!r} must give an absolute path for {key}"
                )
            path = Path(value)
            if not path.is_absolute() or (os.name == "nt" and not path.drive):
                raise ValueError(
                    f"Setup profile {entry.name!r} must give an absolute path for {key}"
                )
            if key in defaults:
                raise ValueError(
                    f"Setup profiles {owners[key]!r} and {entry.name!r} both provide {key}"
                )
            defaults[key] = value
            owners[key] = entry.name
    return defaults

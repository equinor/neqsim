"""
NeqSim Development Setup — JVM bootstrap + class imports for Jupyter notebooks.

Usage in any notebook::

    from neqsim_dev_setup import neqsim_init, neqsim_classes
    ns = neqsim_init(recompile=True)   # cell 1: start JVM
    ns = neqsim_classes(ns)            # cell 2: import classes

    # Use compiled module classes with dependencies from the Maven runtime classpath
    fluid = ns.SystemSrkEos(273.15 + 25.0, 60.0)

Re-running the init cell after editing Java code will compile, restart
the kernel, and load fresh classes automatically.
"""

import hashlib
import os
import subprocess
import sys
import types
import zipfile
from pathlib import Path

import jpype

try:
    import quiet_subprocess

    quiet_subprocess.install()
except ImportError:
    pass


# ── Project root detection ──
# Priority order:
# 1. Explicit project_root parameter (in neqsim_init)
# 2. NEQSIM_PROJECT_ROOT environment variable
# 3. Walk upward from this file's location (works when devtools/ is in the repo)
# 4. Walk upward from CWD (works when notebook is inside the repo)
# 5. Well-known default paths


def _find_project_root():
    """Auto-detect the neqsim project root by searching for pom.xml + mvnw."""
    # From env var
    env_root = os.environ.get("NEQSIM_PROJECT_ROOT")
    if env_root:
        p = Path(env_root)
        if (p / "pom.xml").exists():
            return p

    # Walk up from this file (works when installed in <repo>/devtools/)
    candidates = [Path(__file__).resolve().parent.parent]

    # Walk up from CWD (works when notebook is run from inside the repo)
    cwd = Path.cwd().resolve()
    candidates.append(cwd)
    for parent in cwd.parents:
        candidates.append(parent)
        if len(parent.parts) <= 2:
            break  # stop at drive root

    # Well-known default paths
    candidates.append(Path.home() / "Documents" / "GitHub" / "neqsim2")
    candidates.append(Path.home() / "Documents" / "GitHub" / "neqsim")

    for c in candidates:
        if (c / "pom.xml").exists() and (
            (c / "mvnw.cmd").exists() or (c / "mvnw").exists()
        ):
            return c

    return None


_PROJECT_ROOT = _find_project_root() or Path(__file__).resolve().parent.parent


def _find_packaged_jars():
    """Return NeqSim JARs available without a source checkout, or [].

    Order: ``NEQSIM_JAR`` (file or directory), then the ``lib/`` folder of the
    installed ``neqsim`` pip package. Used when no Maven project or module class
    output is reachable - the situation of a user who installed the agent plugin
    but not the repository.
    """
    env_jar = os.environ.get("NEQSIM_JAR")
    if env_jar:
        p = Path(env_jar)
        if p.is_file():
            return [p]
        if p.is_dir():
            return sorted(p.glob("*.jar"))
    try:
        import importlib.util

        spec = importlib.util.find_spec("neqsim")
    except (ImportError, ValueError):
        spec = None
    if spec and spec.submodule_search_locations:
        for loc in spec.submodule_search_locations:
            jars = sorted(Path(loc).glob("lib/*.jar"))
            if jars:
                return jars
    return []


def _is_source_checkout(root):
    # A cone-mode checkout of devtools also contains the top-level POM but
    # lacks the Java tree. Select the packaged path before attempting Maven.
    return (
        root is not None
        and (Path(root) / "pom.xml").is_file()
        and (Path(root) / "neqsim-process/src/main/java").is_dir()
    )


# Representative process class used to find where the running JVM loaded NeqSim from.
PROBE_CLASS = "neqsim.process.processmodel.ProcessSystem"
THERMO_PROBE_CLASS = "neqsim.thermo.system.SystemSrkEos"
_PROBE_ENTRY = PROBE_CLASS.replace(".", "/") + ".class"
# JPype supports one JVM per Python process. Only its starter can witness the JAR at startup.
_startup_jar = None


class NeqSimSourceMismatchError(RuntimeError):
    """The running JVM cannot be verified against the requested NeqSim source."""


def _same_path(first, second):
    try:
        return Path(first).samefile(second)
    except FileNotFoundError:
        return False


def loaded_neqsim_source(probe_class=PROBE_CLASS):
    """Return the code source (JAR file or class directory) the running JVM loaded NeqSim from.

    Classes added through JPype's dynamic class loader (as the pip ``neqsim``
    wheel does) have no code-source location; the ``.class`` resource URL is
    then used instead.

    :param probe_class: fully qualified NeqSim class to inspect.
    :returns: resolved :class:`pathlib.Path` of the code source, or None when it
        cannot be determined.
    """
    try:
        java_class = jpype.JClass(probe_class).class_
    except TypeError as exc:
        raise NeqSimSourceMismatchError(
            f"The running JVM cannot load {probe_class}. Check the NeqSim classpath, "
            "then restart Python and call neqsim_init() before starting another JVM."
        ) from exc
    paths = jpype.JClass("java.nio.file.Paths")
    domain = java_class.getProtectionDomain()
    source = domain.getCodeSource() if domain is not None else None
    location = source.getLocation() if source is not None else None
    if location is not None and location.getProtocol() == "file":
        return Path(str(paths.get(location.toURI()))).resolve()

    entry = probe_class.replace(".", "/") + ".class"
    resource = java_class.getResource("/" + entry)
    if resource is None:
        return None
    if resource.getProtocol() == "jar":
        jar = resource.openConnection().getJarFileURL()
        if jar.getProtocol() == "file":
            return Path(str(paths.get(jar.toURI()))).resolve()
    if resource.getProtocol() == "file":
        url = str(resource.toString())
        if url.endswith("/" + entry):
            root = jpype.JClass("java.net.URI")(url[: -len(entry)])
            return Path(str(paths.get(root))).resolve()
    return None


def source_sha256(path):
    """Return the SHA-256 of a JAR code source, or None for a class directory."""
    path = Path(path)
    if not path.is_file():
        return None
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def _requested_neqsim_jar(entries):
    """Return the single classpath JAR that provides NeqSim classes.

    Several NeqSim JARs on one classpath make the executed version depend on
    classpath order, so that is rejected instead of silently picking one.
    """
    providers = []
    for entry in entries:
        path = Path(entry)
        if path.suffix.lower() != ".jar" or not path.is_file():
            continue
        if any(_same_path(path, provider) for provider in providers):
            continue
        try:
            with zipfile.ZipFile(path) as archive:
                archive.getinfo(_PROBE_ENTRY)
        except (KeyError, zipfile.BadZipFile):
            continue
        providers.append(path.resolve())
    if len(providers) > 1:
        raise NeqSimSourceMismatchError(
            "more than one NeqSim JAR on the classpath; the executed version would depend "
            "on classpath order. Keep exactly one:\n  "
            + "\n  ".join(str(p) for p in providers)
        )
    if not providers:
        raise NeqSimSourceMismatchError(
            "none of the requested JARs contains NeqSim classes (%s):\n  %s"
            % (PROBE_CLASS, "\n  ".join(str(e) for e in entries))
        )
    return providers[0]


def verify_loaded_source(requested, probe_class=PROBE_CLASS):
    """Fail fast when the running JVM loaded NeqSim from another location than requested.

    :param requested: JAR file or class directory the caller asked to run.
    :param probe_class: fully qualified NeqSim class to inspect.
    :returns: the loaded code source (equal to ``requested``).
    :raises NeqSimSourceMismatchError: when the two locations differ.
    """
    loaded = loaded_neqsim_source(probe_class)
    if loaded is None:
        raise NeqSimSourceMismatchError(
            f"Cannot determine the source of {probe_class} (requested: {requested}). "
            "The class loader must expose a local code source or a file or JAR resource URL."
        )
    if not _same_path(loaded, requested):
        raise NeqSimSourceMismatchError(
            f"the running JVM loaded {probe_class} from a different location than requested; "
            "results could not be attributed to the requested version.\n"
            f"  requested: {Path(requested).resolve()}\n"
            f"  loaded:    {loaded}\n"
            "A JVM cannot unload classes: restart Python (or the notebook kernel) and "
            "start NeqSim through neqsim_init() before any `import neqsim`."
        )
    return loaded


def _attach_source(ns, requested, reused=False):
    """Verify the loaded NeqSim code source and record it on ``ns`` for run provenance.

    When an already running JVM is reused, also fail if the loaded code source
    was rebuilt after the JVM started, because the JVM still executes the old classes.
    A JAR this module started is checked by its startup digest; class directories and
    JARs started by another library are checked by modification time.
    """
    loaded = verify_loaded_source(requested)
    ns.REQUESTED_SOURCE = Path(requested).resolve()
    ns.LOADED_SOURCE = loaded
    ns.LOADED_SHA256 = None
    if _startup_jar is not None:
        jar, digest = _startup_jar
        if not _same_path(jar, loaded) or source_sha256(loaded) != digest:
            raise NeqSimSourceMismatchError(
                f"The NeqSim JAR at {loaded} changed since JVM startup. "
                "Restart Python to use the current JAR."
            )
        ns.LOADED_SHA256 = digest
    elif reused:
        verify_classes_unchanged(loaded)
    return ns


class NeqSimStaleClassesError(RuntimeError):
    """The loaded NeqSim code source changed on disk after the running JVM started."""


def _long_path(path):
    # Generated NeqSim class names exceed MAX_PATH on Windows without the extended prefix.
    text = str(Path(path).resolve())
    if os.name == "nt" and not text.startswith("\\\\?\\"):
        text = (
            "\\\\?\\UNC\\" + text[2:] if text.startswith("\\\\") else "\\\\?\\" + text
        )
    return text


def _short_path(text):
    if text.startswith("\\\\?\\UNC\\"):
        return "\\\\" + text[8:]
    if text.startswith("\\\\?\\"):
        return text[4:]
    return text


def _class_entries(top):
    with os.scandir(top) as entries:
        for entry in entries:
            if entry.is_dir(follow_symlinks=False):
                yield from _class_entries(entry.path)
            elif entry.name.endswith(".class"):
                yield entry


def changed_since_jvm_start(source):
    """Return the first artifact of ``source`` modified after the running JVM started, or None.

    :param source: loaded JAR file or class directory.
    :returns: :class:`pathlib.Path` of a changed artifact, or None when nothing changed.
    """
    started = (
        jpype.JClass("java.lang.management.ManagementFactory")
        .getRuntimeMXBean()
        .getStartTime()
        / 1000.0
    )
    location = _long_path(source)
    if os.path.isdir(location):
        for entry in _class_entries(location):
            if entry.stat().st_mtime > started + 0.001:
                return Path(_short_path(entry.path))
        return None
    if os.path.isfile(location) and os.stat(location).st_mtime > started + 0.001:
        return Path(source)
    return None


def verify_classes_unchanged(source):
    """Fail fast when the loaded NeqSim code source was rebuilt under the running JVM.

    :param source: loaded JAR file or class directory.
    :raises NeqSimStaleClassesError: when an artifact is newer than the JVM.
    """
    changed = changed_since_jvm_start(source)
    if changed is not None:
        raise NeqSimStaleClassesError(
            "NeqSim was rebuilt after this JVM started; the JVM still runs the old "
            "classes, so results would not match the code on disk.\n"
            f"  loaded source: {Path(source)}\n"
            f"  changed:       {changed}\n"
            "Restart Python (or the notebook kernel), or call "
            "neqsim_init(recompile=True) in a notebook."
        )


def find_task_dir(start=None):
    """Return the ``task_solve/<date>_<slug>`` folder that owns the caller.

    Robust replacement for the fragile ``NOTEBOOK_DIR.parent`` heuristic. The
    NeqSim Runner executes notebooks from a subprocess whose cwd is the notebook
    folder (e.g. ``step2_analysis/``) and does NOT set ``__vsc_ipynb_file__``, so
    ``Path.cwd()`` / ``NOTEBOOK_DIR.parent`` frequently overshoots or lands in a
    ``runner_output/job-*/`` scratch folder. This walker instead searches upward
    for the real task root, identified by any of its canonical markers.

    Search order:
      1. ``NEQSIM_TASK_DIR`` environment variable (set it to pin the folder).
      2. Walk upward from ``start`` (default: the ``__vsc_ipynb_file__`` notebook
         path if set, else the current working directory) looking for a folder
         that is under ``task_solve/`` and contains a task marker
         (``task_spec.md``, ``README.md``, ``study_config.yaml``,
         ``step1_scope_and_research/`` or ``results.json``).
      3. Fall back to the first ancestor literally named like a task slug under a
         ``task_solve`` parent, else the start directory itself.

    :param start: optional path to start the walk from (file or directory).
    :returns: :class:`pathlib.Path` to the resolved task directory.
    """
    env_dir = os.environ.get("NEQSIM_TASK_DIR")
    if env_dir:
        p = Path(env_dir).resolve()
        if p.exists():
            return p

    if start is None:
        # Prefer the VS Code notebook path when available; else cwd.
        start = os.environ.get("NEQSIM_NOTEBOOK_FILE") or Path.cwd()
    start_path = Path(start).resolve()
    if start_path.is_file():
        start_path = start_path.parent

    markers = (
        "task_spec.md",
        "study_config.yaml",
        "results.json",
        "step1_scope_and_research",
        "step2_analysis",
    )

    candidates = [start_path] + list(start_path.parents)
    # First pass: a folder under a ``task_solve`` parent that carries a marker.
    for c in candidates:
        if c.parent.name == "task_solve" and any((c / m).exists() for m in markers):
            return c
    # Second pass: any folder carrying a strong task marker (task_spec/config).
    for c in candidates:
        if (c / "task_spec.md").exists() or (c / "study_config.yaml").exists():
            return c
    # Third pass: any folder that is a direct child of ``task_solve``.
    for c in candidates:
        if c.parent.name == "task_solve":
            return c
    # Give up gracefully — return the starting directory.
    return start_path


def _has_legacy_embedded_mcp_outputs(root):
    """Detect MCP classes left in core by a pre-module build."""
    core = root / "target" / "classes" / "neqsim" / "mcp"
    return (core / "runners" / "FlashRunner.class").is_file() or (
        core / "engineering-coverage.json"
    ).is_file()


def _mcp_module_root(root):
    """Return the MCP server module directory in the checkout."""
    module_root = root / "neqsim-mcp-server"
    if (module_root / "pom.xml").is_file():
        return module_root
    raise FileNotFoundError(
        f"No MCP runner module found under {root}; expected neqsim-mcp-server."
    )


def _run_compile(root):
    """Compile core and the MCP server, cleaning stale embedded MCP outputs."""
    print("Compiling... ", end="", flush=True)
    mvnw = root / "mvnw.cmd" if os.name == "nt" else root / "mvnw"
    _mcp_module_root(root)
    goals = ["clean", "compile"] if _has_legacy_embedded_mcp_outputs(root) else ["compile"]
    command = [str(mvnw), "-Pserver", "-pl", ":neqsim-mcp-server", "-am", *goals, "-q"]
    result = subprocess.run(
        command,
        cwd=str(root),
        capture_output=True,
        text=True,
        timeout=120,
        env={**os.environ, "JAVA_HOME": os.environ.get("JAVA_HOME", "")},
    )
    if result.returncode == 0:
        # Re-resolve runtime dependencies after a successful compile or kernel restart.
        (root / "target" / "neqsim-dev-classpath.inputs").unlink(missing_ok=True)
        print("OK")
    else:
        print("FAILED")
        print(result.stdout)
        print(result.stderr)
        raise RuntimeError("Maven compile failed — see output above")


def _has_compiled_classes(classes_dir):
    """Return True when a module class output contains compiled Java classes."""
    return classes_dir.exists() and any(classes_dir.rglob("*.class"))


def _build_dependency_classpath(root):
    """Build and return Maven runtime dependency classpath entries."""
    root = root.resolve()
    target_dir = root / "target"
    target_dir.mkdir(exist_ok=True)
    classpath_file = target_dir / "neqsim-dev-classpath.txt"
    inputs_file = target_dir / "neqsim-dev-classpath.inputs"
    inputs = [
        root / "pom.xml",
        root / "neqsim-process" / "pom.xml",
        root / "neqsim-thermo" / "pom.xml",
        root / "neqsim-mcp-server" / "pom.xml",
        root / ".mvn" / "wrapper" / "maven-wrapper.properties",
        root / "mvnw",
        root / "mvnw.cmd",
        root / ".mvn" / "maven.config",
        root / ".mvn" / "jvm.config",
    ]
    digest = hashlib.sha256()
    for path in inputs:
        digest.update(str(path.relative_to(root)).encode("utf-8"))
        if path.is_file():
            digest.update(hashlib.sha256(path.read_bytes()).digest())
    # Profiles and dependency resolution can depend on the selected JDK and
    # Maven command-line options, even when the checkout has not changed.
    for name in ("JAVA_HOME", "MAVEN_ARGS", "MAVEN_OPTS"):
        digest.update(name.encode("utf-8"))
        value = os.environ.get(name)
        digest.update(b"\x00" if value is None else b"\x01")
        if value is not None:
            digest.update(hashlib.sha256(value.encode("utf-8")).digest())
    fingerprint = digest.hexdigest()

    def read_entries():
        if not classpath_file.is_file():
            return []
        text = classpath_file.read_text(encoding="utf-8").strip()
        return [entry for entry in text.split(os.pathsep) if entry]

    entries = read_entries()
    if (
        not entries
        or not all(Path(entry).is_file() for entry in entries)
        or not inputs_file.is_file()
        or inputs_file.read_text(encoding="utf-8").strip() != fingerprint
    ):
        inputs_file.unlink(missing_ok=True)
        classpath_file.unlink(missing_ok=True)
        print("Building Maven dependency classpath... ", end="", flush=True)
        mvnw = root / "mvnw.cmd" if os.name == "nt" else root / "mvnw"
        # dependency:build-classpath does not package reactor projects before resolving them.
        install_result = subprocess.run(
            [
                str(mvnw),
                "-q",
                "-pl",
                ":neqsim-thermo",
                "-am",
                "install",
                "-DskipTests",
                "-Dmaven.javadoc.skip=true",
                "-Djacoco.skip=true",
            ],
            cwd=str(root),
            capture_output=True,
            text=True,
            timeout=120,
        )
        if install_result.returncode != 0:
            print("FAILED")
            print(install_result.stdout)
            print(install_result.stderr)
            raise RuntimeError("Maven thermodynamics module installation failed")
        result = subprocess.run(
            [
                str(mvnw),
                "-q",
                "-pl",
                ":neqsim-process",
                "-am",
                "dependency:build-classpath",
                f"-Dmdep.outputFile={classpath_file}",
                f"-Dmdep.pathSeparator={os.pathsep}",
                "-DincludeScope=runtime",
            ],
            cwd=str(root),
            capture_output=True,
            text=True,
            timeout=120,
        )
        if result.returncode != 0:
            print("FAILED")
            print(result.stdout)
            print(result.stderr)
            raise RuntimeError("Maven dependency classpath generation failed")
        entries = read_entries()
        if not entries or not all(Path(entry).is_file() for entry in entries):
            raise RuntimeError(
                "Maven generated an empty or incomplete dependency classpath"
            )
        inputs_file.write_text(fingerprint + "\n", encoding="utf-8")
        print("OK")
    return entries


def neqsim_init(
    project_root=None,
    extra_classpath=None,
    recompile=False,
    verbose=True,
    convert_strings=True,
):
    """
    Start the JVM with the NeqSim project classpath.

    If the JVM is already running (from a previous call), it automatically
    recompiles (if requested) and restarts the kernel so fresh classes are
    loaded. On a fresh kernel it just compiles and starts the JVM directly.

    Because this starts the JVM itself, a later ``from neqsim import jneqsim``
    (the pip wheel) attaches to THIS JVM and therefore resolves classes from
    the compiled process and thermodynamics module directories — no packaged/copied JAR needed.
    Pass
    ``convert_strings=False`` for notebooks written against the wheel, whose
    default JVM uses ``convertStrings=False``.

    Parameters
    ----------
    project_root : str or Path, optional
        Path to the neqsim project root. Defaults to the built-in path.
    extra_classpath : list of str, optional
        Additional classpath entries to append.
    recompile : bool
        If True, run ``mvnw compile`` before starting the JVM so the
        latest Java changes are picked up.
    verbose : bool
        Print classpath and JVM info.
    convert_strings : bool
        JPype ``convertStrings`` setting. True (default) returns Java strings as
        Python ``str``; False matches the pip ``neqsim`` wheel.

    Returns
    -------
    ns : namespace object
        PROJECT_ROOT, JClass, REQUESTED_SOURCE and LOADED_SOURCE, plus LOADED_SHA256
        for a JAR verified against this module's startup digest (otherwise None).
        Pass to ``neqsim_classes(ns)`` to add class imports.

    Raises
    ------
    NeqSimSourceMismatchError
        If the requested source is ambiguous, unavailable to the JVM, differs from
        the loaded source, or its JAR no longer matches the startup digest.
    """
    # Absolute: Maven is launched with cwd=root, so a relative root would be resolved twice.
    root = Path(project_root).resolve() if project_root else _PROJECT_ROOT

    # The pip wheel checks this before auto-starting its own JVM on import.
    os.environ["NEQSIM_JVM_AUTOSTART"] = "0"

    # No source checkout: fall back to a packaged JAR (plugin-only installs).
    if not _is_source_checkout(root):
        jars = _find_packaged_jars()
        if not jars:
            raise FileNotFoundError(
                f"NeqSim project root not found at {root} and no packaged NeqSim JAR "
                "available. Either clone equinor/neqsim and set NEQSIM_PROJECT_ROOT, or "
                "`pip install neqsim` (or set NEQSIM_JAR) to run against the released JAR."
            )
        if recompile:
            raise RuntimeError(
                "recompile=True needs a source checkout (pom.xml); running from "
                "a packaged JAR instead."
            )
        return _init_from_jars(jars, extra_classpath, verbose, convert_strings)

    if verbose:
        print(f"NeqSim project root: {root}")

    module_root = _mcp_module_root(root)
    mcp_classes_dir = module_root / "target" / "classes"

    # If JVM is already running, handle based on recompile flag
    if jpype.isJVMStarted():
        from java_locator import parse_java_major

        running_major = parse_java_major(
            str(jpype.JClass("java.lang.System").getProperty("java.specification.version"))
        )
        if running_major is None or running_major < 21:
            raise RuntimeError("The checkout MCP classes require Java 21 or newer; restart the JVM.")
        if recompile:
            # Must restart to reload freshly compiled classes
            _ensure_checkout_jdk()
            print(
                "JVM already running — compiling before kernel restart... ",
                end="",
                flush=True,
            )
            _run_compile(root)
            import IPython

            IPython.Application.instance().kernel.do_shutdown(restart=True)
            return None  # won't reach here (kernel restarts)
        else:
            # Reuse current JVM — no restart needed, but only if it runs this checkout.
            if verbose:
                print("JVM already running — reusing existing JVM")
            ns = types.SimpleNamespace()
            ns.PROJECT_ROOT = root
            ns.JClass = jpype.JClass
            _attach_source(
                ns, root / "neqsim-process" / "target" / "classes", reused=True
            )
            thermo_classes_dir = root / "neqsim-thermo" / "target" / "classes"
            verify_loaded_source(thermo_classes_dir, THERMO_PROBE_CLASS)
            verify_classes_unchanged(thermo_classes_dir)
            _verify_mcp_runner_source(mcp_classes_dir, reused=True)
            return ns

    jvm_library = _ensure_checkout_jdk()
    classes_dir = root / "neqsim-process" / "target" / "classes"
    thermo_classes_dir = root / "neqsim-thermo" / "target" / "classes"
    resources_dir = root / "neqsim-process" / "src" / "main" / "resources"
    thermo_resources_dir = root / "neqsim-thermo" / "src" / "main" / "resources"

    if (
        recompile
        or _has_legacy_embedded_mcp_outputs(root)
        or not _has_compiled_classes(classes_dir)
        or not _has_compiled_classes(thermo_classes_dir)
        or not (mcp_classes_dir / "neqsim" / "mcp" / "runners" / "FlashRunner.class").is_file()
    ):
        _run_compile(root)

    # Prefer the owning module; the migration compile above removes stale
    # pre-reactor core output and packaged artifacts before JVM startup.
    classpath = [
        str(mcp_classes_dir),
        str(module_root / "src" / "main" / "resources"),
        str(thermo_classes_dir),
        str(thermo_resources_dir),
        str(classes_dir),
        str(resources_dir),
    ]
    # MCP runner classes use the core runtime dependencies; the server starts separately.
    # Never put a stale packaged NeqSim artifact on a source-checkout classpath.
    classpath.extend(_build_dependency_classpath(root))
    if extra_classpath:
        classpath.extend(extra_classpath)

    if verbose:
        print("Classpath:")
        for i, cp in enumerate(classpath, 1):
            print(f"  {i}. {cp}")

    # Suppress Java 22+ restricted method warnings from JPype native access
    jvm_args = _jvm_args()
    jpype.startJVM(jvm_library, *jvm_args, classpath=classpath, convertStrings=convert_strings)
    if verbose:
        print(f"\nJVM started: {jpype.getDefaultJVMPath()}")

    ns = types.SimpleNamespace()
    ns.PROJECT_ROOT = root
    ns.JClass = jpype.JClass
    _attach_source(ns, classes_dir)
    verify_loaded_source(thermo_classes_dir, THERMO_PROBE_CLASS)

    if verbose:
        print("Ready — call neqsim_classes(ns) to import classes")

    return ns


def _jvm_args():
    """JVM flags that depend on the installed Java version."""
    args = []
    import re

    try:
        ver = subprocess.check_output(
            ["java", "-version"], stderr=subprocess.STDOUT, text=True
        )
        m = re.search(r'"(\d+)', ver)
        # Java 22+ warns on JPype's native access unless enabled explicitly.
        if m and int(m.group(1)) >= 22:
            args.append("--enable-native-access=ALL-UNNAMED")
    except (subprocess.SubprocessError, OSError, ValueError):
        # Version probing is optional; keep the default JVM arguments when it fails.
        pass
    return args


def _ensure_checkout_jdk():
    """Select a working JDK 21+ for the checkout's MCP classes and Maven build."""
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    from java_locator import find_jdk_installs, inspect_jdk

    current = os.environ.get("JAVA_HOME", "").strip()
    install = inspect_jdk(current, min_major=21) if current else None
    if install is None:
        candidates = find_jdk_installs(min_major=21)
        if not candidates:
            raise RuntimeError(
                "The checkout MCP classes require a working JDK 21 or newer. "
                "Run devtools/java_locator.py to find an installed JDK."
            )
        install = candidates[0]
    os.environ["JAVA_HOME"] = install.home
    return install.jvm_library


def _verify_mcp_runner_source(classes_dir, reused=False):
    """Require the running MCP runner to come from the requested checkout output."""
    runner = Path(classes_dir).resolve() / "neqsim" / "mcp" / "runners" / "FlashRunner.class"
    if not runner.is_file():
        raise NeqSimSourceMismatchError(
            f"MCP runner classes are missing from the requested build: {runner}"
        )
    try:
        loaded = loaded_neqsim_source("neqsim.mcp.runners.FlashRunner")
    except (AttributeError, TypeError) as error:
        raise NeqSimSourceMismatchError(
            "Cannot determine the source of neqsim.mcp.runners.FlashRunner; "
            f"expected {Path(classes_dir).resolve()}."
        ) from error
    if loaded is None:
        raise NeqSimSourceMismatchError(
            "Cannot determine the source of neqsim.mcp.runners.FlashRunner; "
            f"expected {Path(classes_dir).resolve()}."
        )
    requested = Path(classes_dir).resolve()
    if loaded != requested:
        raise NeqSimSourceMismatchError(
            "The running JVM loaded neqsim.mcp.runners.FlashRunner from a different "
            "build than requested.\n"
            f"  requested: {requested}\n"
            f"  loaded:    {loaded}\n"
            "Restart Python (or the notebook kernel) to load the requested MCP classes."
        )
    if reused:
        changed = changed_since_jvm_start(requested)
        if changed is not None:
            raise NeqSimStaleClassesError(
                "The MCP runner classes were rebuilt after this JVM started; the JVM "
                "still runs the old classes.\n"
                f"  loaded source: {requested}\n"
                f"  changed:       {changed}\n"
                "Restart Python (or the notebook kernel), or call "
                "neqsim_init(recompile=True) in a notebook."
            )


def _ensure_jvm_available(verbose=True):
    """Make an installed JVM discoverable before JPype starts it.

    Corporate machines frequently have Java installed but neither on PATH nor
    exported as ``JAVA_HOME``; JPype then raises ``JVMNotFoundException``. This
    searches the usual install locations and sets ``JAVA_HOME`` for the current
    process only.

    @param verbose whether to print the Java home that was resolved
    @return the Java home now in effect, or None when none was found
    """
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    try:
        from java_locator import ensure_java_home
    except ImportError:
        return os.environ.get("JAVA_HOME") or None
    java_home = ensure_java_home(verbose=False)
    if java_home is None:
        raise RuntimeError(
            "No Java runtime found. NeqSim needs a JDK (21+ recommended).\n"
            "  - If Java is installed, run: python devtools/java_locator.py\n"
            "  - Otherwise unpack a Temurin JDK into your user profile (no admin "
            "required) and set JAVA_HOME to it."
        )
    if verbose and not os.environ.get("_NEQSIM_JAVA_HOME_REPORTED"):
        print(f"Java home: {java_home}")
        os.environ["_NEQSIM_JAVA_HOME_REPORTED"] = "1"
    return java_home


def _init_from_jars(jars, extra_classpath, verbose, convert_strings):
    """Start the JVM on packaged NeqSim JAR(s); same ``ns`` contract as a checkout."""
    global _startup_jar
    classpath = [str(j) for j in jars] + list(extra_classpath or [])
    requested = _requested_neqsim_jar(classpath)
    if verbose:
        print(
            "NeqSim source checkout not found - running from packaged JAR (plugin mode)."
        )
        print("Classpath:")
        for i, cp in enumerate(classpath, 1):
            print(f"  {i}. {cp}")
    reused = jpype.isJVMStarted()
    if reused:
        if verbose:
            print("JVM already running — reusing existing JVM")
    else:
        _ensure_jvm_available(verbose)
        digest = source_sha256(requested)
        if digest is None:
            raise NeqSimSourceMismatchError(
                f"Requested NeqSim JAR disappeared: {requested}"
            )
        jpype.startJVM(
            *_jvm_args(), classpath=classpath, convertStrings=convert_strings
        )
        _startup_jar = (requested, digest)
        if verbose:
            print(f"\nJVM started: {jpype.getDefaultJVMPath()}")
    ns = types.SimpleNamespace()
    ns.PROJECT_ROOT = None
    ns.JAR_MODE = True
    ns.JClass = jpype.JClass
    _attach_source(ns, requested, reused=reused)
    if verbose:
        print("Ready — call neqsim_classes(ns) to import classes")
    return ns


def neqsim_classes(ns):
    """
    Populate the namespace with commonly used NeqSim Java classes.

    Call this in a separate cell after ``neqsim_init()`` so you can
    customise which classes are loaded per notebook.

    Parameters
    ----------
    ns : namespace object
        The namespace returned by ``neqsim_init()``.

    Returns
    -------
    ns : namespace object
        Same object, now with class attributes like ns.SystemSrkEos, etc.
    """
    _missing = []

    def JClass(name):
        # A packaged JAR may predate classes on master; keep the rest importable.
        try:
            return jpype.JClass(name)
        except TypeError:
            _missing.append(name)
            return None

    # Thermo systems
    ns.SystemSrkEos = JClass("neqsim.thermo.system.SystemSrkEos")
    ns.SystemPrEos = JClass("neqsim.thermo.system.SystemPrEos")
    ns.SystemSrkCPAstatoil = JClass("neqsim.thermo.system.SystemSrkCPAstatoil")
    ns.ThermodynamicOperations = JClass(
        "neqsim.thermodynamicoperations.ThermodynamicOperations"
    )

    # Process model
    ns.ProcessSystem = JClass("neqsim.process.processmodel.ProcessSystem")
    ns.ProcessModel = JClass("neqsim.process.processmodel.ProcessModel")
    ns.ProcessModule = JClass("neqsim.process.processmodel.ProcessModule")
    ns.Stream = JClass("neqsim.process.equipment.stream.Stream")
    ns.Separator = JClass("neqsim.process.equipment.separator.Separator")
    ns.ThreePhaseSeparator = JClass(
        "neqsim.process.equipment.separator.ThreePhaseSeparator"
    )
    ns.Compressor = JClass("neqsim.process.equipment.compressor.Compressor")
    ns.Cooler = JClass("neqsim.process.equipment.heatexchanger.Cooler")
    ns.Heater = JClass("neqsim.process.equipment.heatexchanger.Heater")
    ns.HeatExchanger = JClass("neqsim.process.equipment.heatexchanger.HeatExchanger")
    ns.Mixer = JClass("neqsim.process.equipment.mixer.Mixer")
    ns.Splitter = JClass("neqsim.process.equipment.splitter.Splitter")
    ns.ThrottlingValve = JClass("neqsim.process.equipment.valve.ThrottlingValve")
    ns.AdiabaticPipe = JClass("neqsim.process.equipment.pipeline.AdiabaticPipe")
    ns.PipeBeggsAndBrills = JClass(
        "neqsim.process.equipment.pipeline.PipeBeggsAndBrills"
    )
    ns.TwoFluidPipe = JClass("neqsim.process.equipment.pipeline.TwoFluidPipe")
    ns.TwoFluidComponentConservationReport = JClass(
        "neqsim.process.equipment.pipeline.TwoFluidComponentConservationReport"
    )
    ns.TwoFluidComponentConservationHistory = JClass(
        "neqsim.process.equipment.pipeline.TwoFluidComponentConservationHistory"
    )
    ns.TwoFluidComponentPhase = JClass(
        "neqsim.process.equipment.pipeline.TwoFluidComponentConservationReport$Phase"
    )
    ns.TwoFluidThermalEnergyBalanceReport = JClass(
        "neqsim.process.equipment.pipeline.TwoFluidThermalEnergyBalanceReport"
    )
    ns.TransientCompositionalPipeNetwork = JClass(
        "neqsim.process.equipment.network.TransientCompositionalPipeNetwork"
    )
    ns.TransientGasNetwork = JClass(
        "neqsim.process.equipment.network.TransientGasNetwork"
    )
    ns.Pump = JClass("neqsim.process.equipment.pump.Pump")
    ns.Manifold = JClass("neqsim.process.equipment.manifold.Manifold")
    ns.StreamSaturatorUtil = JClass("neqsim.process.equipment.util.StreamSaturatorUtil")
    ns.Recycle = JClass("neqsim.process.equipment.util.Recycle")
    ns.Adjuster = JClass("neqsim.process.equipment.util.Adjuster")
    ns.SetPoint = JClass("neqsim.process.equipment.util.SetPoint")
    ns.SpreadsheetBlock = JClass("neqsim.process.equipment.util.SpreadsheetBlock")
    ns.Expander = JClass("neqsim.process.equipment.expander.Expander")
    ns.DistillationColumn = JClass(
        "neqsim.process.equipment.distillation.DistillationColumn"
    )
    ns.SimpleAbsorber = JClass("neqsim.process.equipment.absorber.SimpleAbsorber")
    ns.ComponentSplitter = JClass("neqsim.process.equipment.splitter.ComponentSplitter")
    ns.GibbsReactor = JClass("neqsim.process.equipment.reactor.GibbsReactor")
    ns.PlugFlowReactor = JClass("neqsim.process.equipment.reactor.PlugFlowReactor")
    ns.StirredTankReactor = JClass(
        "neqsim.process.equipment.reactor.StirredTankReactor"
    )

    # Bioprocessing / bioenergy
    ns.AnaerobicDigester = JClass("neqsim.process.equipment.reactor.AnaerobicDigester")
    ns.FermentationReactor = JClass(
        "neqsim.process.equipment.reactor.FermentationReactor"
    )
    ns.BiomassCharacterization = JClass(
        "neqsim.thermo.characterization.BiomassCharacterization"
    )
    ns.BiogasUpgrader = JClass("neqsim.process.equipment.splitter.BiogasUpgrader")
    ns.SustainabilityMetrics = JClass(
        "neqsim.process.util.fielddevelopment.SustainabilityMetrics"
    )
    ns.BiogasToGridModule = JClass(
        "neqsim.process.processmodel.biorefinery.BiogasToGridModule"
    )
    ns.WasteToEnergyCHPModule = JClass(
        "neqsim.process.processmodel.biorefinery.WasteToEnergyCHPModule"
    )
    ns.GasificationSynthesisModule = JClass(
        "neqsim.process.processmodel.biorefinery.GasificationSynthesisModule"
    )

    ns.MISSING_CLASSES = _missing
    if _missing:
        print(
            f"NeqSim classes imported; {len(_missing)} not in this NeqSim build "
            f"(e.g. {_missing[0].rsplit('.', 1)[-1]}) - use a newer JAR or a source checkout "
            "if you need them; see ns.MISSING_CLASSES"
        )
    else:
        print("All NeqSim classes imported OK")
    return ns


def neqsim_compile(project_root=None, restart_kernel=True):
    """
    Compile the NeqSim project and optionally restart the Jupyter kernel.

    Parameters
    ----------
    project_root : str or Path, optional
        Path to the neqsim project root.
    restart_kernel : bool
        If True, restart the kernel after successful compile.
    """
    root = Path(project_root) if project_root else _PROJECT_ROOT
    _run_compile(root)
    if restart_kernel:
        print("Restarting kernel to pick up changes...")
        import IPython

        IPython.Application.instance().kernel.do_shutdown(restart=True)

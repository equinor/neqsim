"""
java_locator.py - Find an installed JDK/JRE when it is not on PATH.

On locked-down corporate machines Java is often installed but invisible to the
shell: no ``java`` on PATH and no ``JAVA_HOME``. JPype then fails with
``JVMNotFoundException`` even though a perfectly usable JVM sits in Program
Files or the user profile. This module searches supported standalone install
locations and returns a home JPype can use; IDE-bundled runtimes are excluded.

Typical use::

    from java_locator import ensure_java_home
    ensure_java_home()          # sets JAVA_HOME for this process if needed
    import jpype; jpype.startJVM(...)

Discovery is read-only and never installs anything. Nothing here needs admin
rights. ``ensure_java_home`` only changes this process; the explicit
``configure_user_java_home`` command persists a user-level setting after
validation and consent.
"""

import argparse
import collections
import glob
import os
import re
import shlex
import subprocess
import sys
import time

try:
    import quiet_subprocess

    quiet_subprocess.install()
except ImportError:
    pass


JavaInstall = collections.namedtuple(
    "JavaInstall", "home major is_jdk jvm_library source"
)

CORE_MIN_JAVA = 17
MCP_MIN_JAVA = 21
_IS_WINDOWS = sys.platform.startswith("win")
_IS_MAC = sys.platform == "darwin"


def _exe(name):
    """Return the platform executable file name for a tool.

    @param name the tool name without extension, e.g. "java"
    @return the file name including the Windows .exe suffix when applicable
    """
    return name + ".exe" if _IS_WINDOWS else name


def _jvm_library(home):
    """Locate the JVM shared library inside a Java home.

    JPype loads this library directly, so a home without it is unusable even
    when ``bin/java`` runs fine.

    @param home the candidate Java home directory
    @return the absolute path to the JVM shared library, or None
    """
    if _IS_WINDOWS:
        relatives = [
            ("bin", "server", "jvm.dll"),
            ("bin", "client", "jvm.dll"),
            ("jre", "bin", "server", "jvm.dll"),
        ]
    elif _IS_MAC:
        relatives = [
            ("lib", "server", "libjvm.dylib"),
            ("jre", "lib", "server", "libjvm.dylib"),
        ]
    else:
        relatives = [
            ("lib", "server", "libjvm.so"),
            ("lib", "amd64", "server", "libjvm.so"),
            ("lib", "aarch64", "server", "libjvm.so"),
            ("jre", "lib", "amd64", "server", "libjvm.so"),
        ]
    for parts in relatives:
        candidate = os.path.join(home, *parts)
        if os.path.isfile(candidate):
            return candidate
    return None


def parse_java_major(version_text):
    """Parse a Java major version from a version string or banner.

    Handles legacy ("1.8.0_392") and modern ("21.0.2") numbering.

    @param version_text a raw version string or `java -version` output
    @return the integer major version, or None when it cannot be determined
    """
    if not version_text:
        return None
    quoted = re.search(r'version "([^"]+)"', version_text)
    raw = quoted.group(1) if quoted else version_text.strip().strip('"')
    match = re.search(r"[0-9]+(?:\.[0-9]+)*", raw)
    if not match:
        return None
    parts = match.group(0).split(".")
    try:
        if parts[0] == "1" and len(parts) > 1:
            return int(parts[1])
        return int(re.split(r"[^0-9]", parts[0])[0])
    except (ValueError, IndexError):
        return None


def _major_from_release_file(home):
    """Read the major version from the JDK ``release`` file without running Java.

    @param home the Java home directory
    @return the integer major version, or None when the file is absent/unreadable
    """
    release = os.path.join(home, "release")
    try:
        with open(release, "r", errors="ignore") as handle:
            for line in handle:
                if line.startswith("JAVA_VERSION"):
                    return parse_java_major(line.split("=", 1)[-1])
    except (OSError, IndexError):
        return None
    return None


def _major_from_java_binary(home, timeout=15):
    """Read the major version by running ``java -version`` in a Java home.

    @param home the Java home directory
    @param timeout maximum probe duration in seconds
    @return the integer major version, or None when the probe fails
    """
    java = os.path.join(home, "bin", _exe("java"))
    try:
        result = subprocess.run(
            [java, "-version"], capture_output=True, text=True, timeout=timeout
        )
    except (OSError, subprocess.SubprocessError):
        return None
    if result.returncode != 0:
        return None
    return parse_java_major(result.stderr or result.stdout or "")


def _major_from_javac_binary(home, timeout=15):
    """Read the compiler major version by running ``javac -version``.

    @param home the Java home directory
    @param timeout maximum probe duration in seconds
    @return the integer major version, or None when the probe fails
    """
    javac = os.path.join(home, "bin", _exe("javac"))
    try:
        result = subprocess.run(
            [javac, "-version"], capture_output=True, text=True, timeout=timeout
        )
    except (OSError, subprocess.SubprocessError):
        return None
    if result.returncode != 0:
        return None
    output = (result.stdout or "") + "\n" + (result.stderr or "")
    match = re.search(r"(?m)^\s*javac\s+(\S+)", output)
    return parse_java_major(match.group(1)) if match else None


def _inspect(home, source, allow_binary_probe=True):
    """Turn a candidate directory into a JavaInstall when it is usable.

    @param home the candidate Java home directory
    @param source a short label describing where the candidate came from
    @param allow_binary_probe whether running `java -version` is permitted when
        the JDK release file is missing
    @return a JavaInstall, or None when the directory is not a usable Java home
    """
    if not home:
        return None
    home = os.path.abspath(home)
    if not os.path.isfile(os.path.join(home, "bin", _exe("java"))):
        return None
    library = _jvm_library(home)
    if not library:
        return None
    major = _major_from_release_file(home)
    if major is None and allow_binary_probe:
        major = _major_from_java_binary(home)
    is_jdk = os.path.isfile(os.path.join(home, "bin", _exe("javac")))
    return JavaInstall(home, major, is_jdk, library, source)


def _ide_owned(home):
    """Reject known IDE-managed runtimes, including paths reached via symlinks."""
    for path in (os.path.abspath(home), os.path.realpath(home)):
        parts = path.replace("\\", "/").lower().split("/")
        if any(
            part.startswith(("redhat.java-", "vscjava.vscode-java-pack-"))
            or part in ("jetbrains", "jbr", ".vscode-server", ".vscode-oss")
            or part.endswith(".app")
            for part in parts
        ):
            return True
    return False


def inspect_jdk(home, source="explicit", min_major=MCP_MIN_JAVA, deadline=None):
    """Validate a standalone JDK, including working Java and compiler binaries.

    @param home the candidate JDK home directory
    @param source a short label describing where the candidate came from
    @param min_major the lowest acceptable Java major version
    @param deadline optional monotonic deadline for all binary probes
    @return a JavaInstall, or None when the candidate is not a suitable JDK
    """
    if not home or _ide_owned(home):
        return None
    install = _inspect(home, source, allow_binary_probe=False)
    if install is None or not install.is_jdk:
        return None

    def timeout():
        if deadline is None:
            return 15
        return min(2.0, max(0.0, deadline - time.monotonic()))

    remaining = timeout()
    if remaining <= 0:
        return None
    java_major = _major_from_java_binary(install.home, timeout=remaining)
    remaining = timeout()
    if java_major is None or remaining <= 0:
        return None
    javac_major = _major_from_javac_binary(install.home, timeout=remaining)
    if (
        java_major is None
        or javac_major is None
        or java_major != javac_major
        or java_major < min_major
        or (install.major is not None and install.major != java_major)
    ):
        return None
    return install._replace(major=java_major)


def _java_home_from_path(timeout=15):
    """Resolve the Java home of the ``java`` executable on PATH.

    Asks the JVM for its own ``java.home`` so a launcher shim (for example the
    Windows ``javapath`` directory) does not yield a bogus home.

    @param timeout maximum probe duration in seconds
    @return the Java home directory, or None when java is not on PATH
    """
    try:
        result = subprocess.run(
            ["java", "-XshowSettings:properties", "-version"],
            capture_output=True,
            text=True,
            timeout=timeout,
        )
    except (OSError, subprocess.SubprocessError):
        return None
    match = re.search(r"java\.home\s*=\s*(.+)", result.stderr or result.stdout or "")
    if result.returncode != 0:
        return None
    return match.group(1).strip() if match else None


def _registry_java_homes():
    """Read JDK homes registered by common Windows vendor installers.

    @return a list of Java home directories, empty on non-Windows or on error
    """
    if not _IS_WINDOWS:
        return []
    try:
        import winreg
    except ImportError:
        return []
    homes = []
    roots = [
        ("SOFTWARE\\JavaSoft\\JDK", False),
        ("SOFTWARE\\JavaSoft\\Java Development Kit", False),
        ("SOFTWARE\\Eclipse Adoptium\\JDK", True),
        ("SOFTWARE\\Eclipse Foundation\\JDK", True),
        ("SOFTWARE\\Microsoft\\JDK", True),
        ("SOFTWARE\\Azul Systems\\Zulu", True),
        ("SOFTWARE\\Amazon Corretto\\JDK", True),
        ("SOFTWARE\\BellSoft\\Liberica", True),
    ]

    def visit(hive, key_path, depth):
        try:
            key = winreg.OpenKey(hive, key_path, 0, winreg.KEY_READ)
        except OSError:
            return
        try:
            for value_name in ("JavaHome", "Path", "InstallationPath"):
                try:
                    home, _ = winreg.QueryValueEx(key, value_name)
                    if home:
                        homes.append(home)
                except OSError:
                    continue
            if depth <= 0:
                return
            index = 0
            while True:
                try:
                    child = winreg.EnumKey(key, index)
                except OSError:
                    break
                index += 1
                visit(hive, key_path + "\\" + child, depth - 1)
        finally:
            key.Close()

    for hive in (winreg.HKEY_CURRENT_USER, winreg.HKEY_LOCAL_MACHINE):
        for key_path, recursive in roots:
            visit(hive, key_path, 3 if recursive else 1)
    return homes


def _glob_roots():
    """Return glob patterns for directories that commonly contain Java homes.

    Covers vendor installers and no-admin unpacked JDKs in the user profile.
    IDE-bundled runtimes are intentionally excluded: they are not a standalone
    JDK and may disappear when the IDE extension is updated or removed.

    @return a list of (glob pattern, source label) tuples for this platform
    """
    home = os.path.expanduser("~")
    patterns = []
    if _IS_WINDOWS:
        local = os.environ.get("LOCALAPPDATA", os.path.join(home, "AppData", "Local"))
        bases = [
            os.environ.get("ProgramFiles"),
            os.environ.get("ProgramFiles(x86)"),
            os.environ.get("ProgramW6432"),
            os.path.join(local, "Programs"),
            local,
        ]
        vendors = [
            "Java",
            "Eclipse Adoptium",
            "Eclipse Foundation",
            "AdoptOpenJDK",
            "Microsoft",
            "OpenJDK",
            "Amazon Corretto",
            "Zulu",
            "BellSoft",
            "Semeru",
            "RedHat",
            "SapMachine",
            "GraalVM",
        ]
        for base in filter(None, bases):
            for vendor in vendors:
                patterns.append((os.path.join(base, vendor, "*"), "vendor install"))
        patterns.extend(
            [
                (os.path.join(home, ".jdks", "*"), "user profile"),
                (os.path.join(home, "*jdk*"), "user profile"),
                (os.path.join(home, "*", "*jdk*"), "user profile"),
                (os.path.join(home, "graalvm", "*"), "user profile"),
                (os.path.join(home, "scoop", "apps", "*", "current"), "scoop"),
                ("C:\\appl\\*jdk*", "site install"),
                ("C:\\appl\\*", "site install"),
            ]
        )
    elif _IS_MAC:
        patterns.extend(
            [
                ("/Library/Java/JavaVirtualMachines/*/Contents/Home", "vendor install"),
                (
                    os.path.join(
                        home,
                        "Library",
                        "Java",
                        "JavaVirtualMachines",
                        "*",
                        "Contents",
                        "Home",
                    ),
                    "user profile",
                ),
                (os.path.join(home, ".jdks", "*"), "user profile"),
                (os.path.join(home, ".sdkman", "candidates", "java", "*"), "sdkman"),
                (
                    "/opt/homebrew/opt/openjdk*/libexec/openjdk.jdk/Contents/Home",
                    "homebrew",
                ),
            ]
        )
    else:
        patterns.extend(
            [
                ("/usr/lib/jvm/*", "vendor install"),
                ("/opt/java/*", "vendor install"),
                ("/opt/*jdk*", "vendor install"),
                (os.path.join(home, ".jdks", "*"), "user profile"),
                (os.path.join(home, ".sdkman", "candidates", "java", "*"), "sdkman"),
                (os.path.join(home, "*jdk*"), "user profile"),
            ]
        )
    return patterns


def find_java_installs(min_major=CORE_MIN_JAVA, probe_limit=8):
    """Find usable Java installations, best first.

    Ranking prefers a full JDK over a JRE and then the newest version, so a
    build-capable Java is chosen ahead of a bundled runtime when both exist.

    @param min_major the lowest acceptable Java major version
    @param probe_limit the maximum number of candidates whose version may be
        read by launching `java -version` when the release file is missing
    @return a list of JavaInstall records, best candidate first
    """
    candidates = []
    env_home = os.environ.get("JAVA_HOME", "").strip()
    if env_home:
        candidates.append((env_home, "JAVA_HOME"))
    path_home = _java_home_from_path()
    if path_home:
        candidates.append((path_home, "PATH"))
    for registry_home in _registry_java_homes():
        candidates.append((registry_home, "Windows registry"))
    for pattern, source in _glob_roots():
        for match in sorted(glob.glob(pattern)):
            if os.path.isdir(match):
                candidates.append((match, source))

    found = {}
    seen = set()
    probes = 0
    for home, source in candidates:
        key = os.path.normcase(os.path.abspath(home))
        if key in seen:
            continue
        seen.add(key)
        install = _inspect(home, source, allow_binary_probe=probes < probe_limit)
        if install is None:
            continue
        if install.major is None:
            probes += 1
        elif install.major >= min_major:
            found[key] = install
    return sorted(found.values(), key=lambda i: (i.is_jdk, i.major or 0), reverse=True)


def find_jdk_installs(min_major=MCP_MIN_JAVA, deadline=None):
    """Find standalone, working JDKs that meet a minimum Java version.

    @param min_major the lowest acceptable Java major version
    @param deadline optional monotonic deadline for discovery and binary probes
    @return validated JavaInstall records, newest first
    """
    candidates = []
    explicit = os.environ.get("NEQSIM_MCP_JAVA", "").strip()
    if explicit:
        explicit_path = os.path.realpath(explicit)
        candidates.append(
            (
                explicit_path
                if os.path.isdir(explicit_path)
                else os.path.dirname(os.path.dirname(explicit_path)),
                "NEQSIM_MCP_JAVA",
            )
        )
    env_home = os.environ.get("JAVA_HOME", "").strip()
    if env_home:
        candidates.append((env_home, "JAVA_HOME"))
    remaining = (
        15 if deadline is None else min(2.0, max(0.0, deadline - time.monotonic()))
    )
    path_home = _java_home_from_path(timeout=remaining) if remaining > 0 else None
    if path_home:
        candidates.append((path_home, "PATH"))
    candidates.extend((home, "Windows registry") for home in _registry_java_homes())
    patterns = _glob_roots()
    if _IS_MAC:
        patterns.extend(
            [
                (
                    "/usr/local/opt/openjdk*/libexec/openjdk.jdk/Contents/Home",
                    "homebrew",
                ),
                (os.path.join(os.path.expanduser("~"), "*jdk*"), "user profile"),
            ]
        )
    elif not _IS_WINDOWS:
        patterns.append(("/usr/java/*", "vendor install"))
    for pattern, source in patterns:
        candidates.extend(
            (match, source)
            for match in sorted(glob.glob(pattern))
            if os.path.isdir(match)
        )

    found = {}
    seen = set()
    for home, source in candidates:
        if deadline is not None and time.monotonic() >= deadline:
            break
        key = os.path.normcase(os.path.realpath(home))
        if key in seen:
            continue
        seen.add(key)
        install = inspect_jdk(
            home, source=source, min_major=min_major, deadline=deadline
        )
        if install is not None:
            found[key] = install
    return sorted(found.values(), key=lambda install: install.major, reverse=True)


def find_java_home(min_major=CORE_MIN_JAVA):
    """Return the best usable Java home on this machine.

    @param min_major the lowest acceptable Java major version
    @return the Java home directory, or None when no usable Java was found
    """
    installs = find_java_installs(min_major=min_major)
    return installs[0].home if installs else None


def ensure_java_home(min_major=CORE_MIN_JAVA, verbose=False):
    """Make a JVM discoverable to this process when Java is installed but hidden.

    Leaves an existing ``JAVA_HOME`` untouched. If it is invalid, returns None
    rather than silently replacing it. Otherwise it searches for installed Java
    and sets ``JAVA_HOME`` for the current process only; no persistent setting or
    PATH entry is modified.

    @param min_major the lowest acceptable Java major version
    @param verbose whether to print the resolved Java home
    @return the Java home now in effect, or None when no usable Java was found
    """
    current = os.environ.get("JAVA_HOME", "").strip()
    if current:
        install = _inspect(current, "JAVA_HOME")
        if install is None or install.major is None or install.major < min_major:
            return None
        return current
    installs = find_java_installs(min_major=min_major)
    if not installs:
        return None
    best = installs[0]
    os.environ["JAVA_HOME"] = best.home
    if verbose:
        print(
            "JAVA_HOME set for this process: {h} (Java {v}, {kind}, found via {s})".format(
                h=best.home,
                v=best.major or "?",
                kind="JDK" if best.is_jdk else "JRE",
                s=best.source,
            )
        )
    return best.home


def configure_user_java_home(home):
    """Persist JAVA_HOME for the current user after validating a standalone JDK.

    Refuses to replace an existing process or user-level JAVA_HOME. On Windows,
    writes only HKCU\\Environment; on POSIX, appends an exported value to the
    active user's login profile. It never changes PATH or machine-level settings.

    @param home the JDK home directory to persist
    @return a message describing the saved setting and restart requirement
    @raises ValueError if the candidate is not a suitable JDK or JAVA_HOME exists
    @raises OSError if the user-level setting cannot be written
    """
    current = os.environ.get("JAVA_HOME", "").strip()
    if current:
        raise ValueError(
            "JAVA_HOME is already set in this process; refusing to replace it."
        )
    install = inspect_jdk(home, min_major=MCP_MIN_JAVA)
    if install is None:
        raise ValueError(
            "The selected path is not a working standalone JDK 21+; JAVA_HOME was not changed."
        )

    if _IS_WINDOWS:
        import winreg

        machine_environment = (
            "SYSTEM\\CurrentControlSet\\Control\\Session Manager\\Environment"
        )
        try:
            with winreg.OpenKey(
                winreg.HKEY_LOCAL_MACHINE,
                machine_environment,
                0,
                winreg.KEY_QUERY_VALUE,
            ) as machine_key:
                machine_home, _ = winreg.QueryValueEx(machine_key, "JAVA_HOME")
        except FileNotFoundError:
            machine_home = ""
        if machine_home:
            raise ValueError(
                "A machine-level JAVA_HOME already exists; refusing to replace or override it."
            )

        key_path = "Environment"
        with winreg.CreateKeyEx(
            winreg.HKEY_CURRENT_USER,
            key_path,
            0,
            winreg.KEY_SET_VALUE | winreg.KEY_QUERY_VALUE,
        ) as key:
            try:
                existing, _ = winreg.QueryValueEx(key, "JAVA_HOME")
            except FileNotFoundError:
                existing = ""
            if existing:
                raise ValueError(
                    "A user-level JAVA_HOME already exists; refusing to replace it."
                )
            winreg.SetValueEx(key, "JAVA_HOME", 0, winreg.REG_SZ, install.home)
        try:
            import ctypes

            result = ctypes.c_size_t()
            notified = ctypes.windll.user32.SendMessageTimeoutW(
                0xFFFF,
                0x001A,
                0,
                "Environment",
                0x0002,
                5000,
                ctypes.byref(result),
            )
        except (AttributeError, OSError):
            notified = 0
        refresh_note = (
            " Windows could not notify existing apps; sign out or restart Windows "
            "before opening VS Code."
            if not notified
            else ""
        )
        return (
            "Saved user-level JAVA_HOME to {}. Restart VS Code/Copilot completely "
            "for new processes to inherit it; the current process is unchanged.{}"
        ).format(install.home, refresh_note)

    shell = os.path.basename(os.environ.get("SHELL", ""))
    if shell == "zsh":
        profile = os.path.expanduser("~/.zprofile")
    elif shell == "bash" and os.path.isfile(os.path.expanduser("~/.bash_profile")):
        profile = os.path.expanduser("~/.bash_profile")
    elif shell == "bash" and os.path.isfile(os.path.expanduser("~/.bash_login")):
        profile = os.path.expanduser("~/.bash_login")
    else:
        profile = os.path.expanduser("~/.profile")
    known_profiles = (
        "~/.profile",
        "~/.bash_profile",
        "~/.bash_login",
        "~/.bashrc",
        "~/.zprofile",
        "~/.zshrc",
    )
    for candidate in known_profiles:
        candidate = os.path.expanduser(candidate)
        if candidate == profile or not os.path.isfile(candidate):
            continue
        with open(candidate, "r", encoding="utf-8") as handle:
            if re.search(r"(?m)^\s*(?:export\s+)?JAVA_HOME\s*=", handle.read()):
                raise ValueError(
                    "A user shell profile already sets JAVA_HOME; refusing to replace it."
                )
    try:
        with open(profile, "r", encoding="utf-8") as handle:
            content = handle.read()
    except FileNotFoundError:
        content = ""
    if re.search(r"(?m)^\s*(?:export\s+)?JAVA_HOME\s*=", content):
        raise ValueError(
            "The login profile already sets JAVA_HOME; refusing to replace it."
        )
    with open(profile, "a", encoding="utf-8") as handle:
        if content and not content.endswith("\n"):
            handle.write("\n")
        handle.write("\nexport JAVA_HOME={}\n".format(shlex.quote(install.home)))
    return (
        "Saved JAVA_HOME in {}. Restart VS Code/Copilot completely and launch it "
        "from a shell that reads this profile; the current process is unchanged."
    ).format(profile)


def main(argv=None):
    """List standalone JDKs or persist a selected JDK after explicit consent.

    @param argv optional command-line arguments
    @return process exit code: 0 on success, 1 when no JDK is found or setup fails
    """
    parser = argparse.ArgumentParser(
        description="Discover and configure a standalone JDK."
    )
    parser.add_argument(
        "--set-user-home",
        metavar="PATH",
        help="persist JAVA_HOME for the current user (requires prior user consent)",
    )
    parser.add_argument(
        "--min-major",
        type=int,
        default=MCP_MIN_JAVA,
        help="minimum JDK major version for listing (default: 21)",
    )
    args = parser.parse_args(argv)
    if args.set_user_home:
        try:
            print(configure_user_java_home(args.set_user_home))
        except (OSError, ValueError) as exc:
            print("Could not configure JAVA_HOME: {}".format(exc), file=sys.stderr)
            return 1
        return 0

    installs = find_jdk_installs(min_major=args.min_major)
    if not installs:
        print(
            "No standalone JDK {}+ found. Install one or supply its home path; "
            "IDE-bundled runtimes are not used.".format(args.min_major)
        )
        return 1
    print("Standalone JDK installations (newest first):")
    for install in installs:
        print(
            "  Java {v:<4} {home}   [{source}]".format(
                v=install.major,
                home=install.home,
                source=install.source,
            )
        )
    return 0


if __name__ == "__main__":
    sys.exit(main())

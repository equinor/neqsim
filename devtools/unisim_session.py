"""Own one UniSim Design process for a script: start it, guard it, end it.

The UniSim COM server attaches to a running UniSim, so a plain
``Dispatch('UnisimDesign.Application')`` can drive a user's open session and a
later ``Quit()`` closes it with any unsaved work. A modal dialog blocks every COM
call, so an unattended run can hang for hours. ``UniSimSession`` is the shared
frame that ``unisim_reader`` and ``unisim_writer`` use and that add-on skills
can import instead of writing their own:

1. **Own process only.** Nothing is dispatched while any UniSim runs; after
   the dispatch exactly one UniSim must exist. On close, quit and end only the
   own PID.
2. **Pop-up watchdog.** A thread records and dismisses modal dialogs of the own
   process (OK / Close / Cancel / No, never Yes).
3. **Wall-clock limit.** ``limit(seconds)`` ends the own process at the limit,
   so the caller gets ``UniSimTimeout``, not a hang. The session is finished
   after a timeout: close it and start a new one.
4. **Work on a copy.** ``open_copy`` opens a writable temporary copy, closes it
   with ``Close(False)`` and checks the SHA-256 of the source before and after.
5. **Solve status.** ``solve_status`` reports ``IsSolving`` and the variables
   UniSim flags ``IsInconsistent``.

Usage::

    from unisim_session import UniSimSession

    with UniSimSession(visible=False) as session:
        with session.limit(1800, "study"):
            case = session.open_copy(r"C:\\models\\plant.usc")
            session.solve(case)
            status = session.solve_status(case)
            session.close_case(case)
    session.report   # pid, sources and hashes, popups, timeouts

Windows only at run time (pywin32); importing the module needs nothing extra.
"""

from __future__ import annotations

import contextlib
import hashlib
import logging
import math
import os
import shutil
import stat
import subprocess
import tempfile
import threading
import time
from collections.abc import Callable, Iterable
from pathlib import Path
from typing import Any

logger = logging.getLogger(__name__)

PROG_ID = "UnisimDesign.Application"
IMAGE = "UniSimDesign.exe"
#: HRESULT of E_ACCESSDENIED as pywin32 prints it.
ACCESS_DENIED = -2147024891
#: Dialog buttons the watchdog may press, in order of preference.
SAFE_BUTTONS = ("ok", "close", "cancel", "no")
#: Stream variables scanned for IsInconsistent.
STREAM_FLAGS = ("MassFlow", "Pressure", "Temperature")


class UniSimSessionError(RuntimeError):
    """The session cannot be used safely (no own process, source changed)."""


class UniSimLicenceError(UniSimSessionError):
    """The owned UniSim process reported failure to obtain its application licence."""


class UniSimTimeout(UniSimSessionError):
    """A wall-clock limit was reached and the own UniSim process was ended."""


def sha256(path) -> str:
    """Upper-case SHA-256 of a file."""
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest().upper()


def is_access_denied(error: BaseException) -> bool:
    """True when a COM error carries E_ACCESSDENIED."""
    return str(ACCESS_DENIED) in str(error)


def pids_of(image: str = IMAGE) -> set[int]:
    """PIDs of running processes with this image name."""
    out = subprocess.run(
        ["tasklist", "/FI", f"IMAGENAME eq {image}", "/FO", "CSV", "/NH"],
        capture_output=True,
        text=True,
        check=False,
    ).stdout
    return {
        int(line.split('","')[1])
        for line in out.splitlines()
        if line.startswith('"') and '","' in line
    }


def kill_pid(pid: int) -> None:
    """End one process by PID (never by image name)."""
    subprocess.run(
        ["taskkill", "/F", "/PID", str(pid)], capture_output=True, check=False
    )


def _dispatch_ex():
    """New UniSim server, late bound (``DispatchEx`` would pick up a gencache wrapper)."""
    import pythoncom
    import win32com.client.dynamic

    unknown = pythoncom.CoCreateInstanceEx(
        PROG_ID, None, pythoncom.CLSCTX_SERVER, None, (pythoncom.IID_IDispatch,)
    )[0]
    return win32com.client.dynamic.Dispatch(unknown, PROG_ID)


def start_owned_unisim(
    dispatch: Callable[[], Any],
    pids: Callable[[], Iterable[int]],
    wait_closing_s: float = 60.0,
    poll_closing_s: float = 2.0,
    sleep: Callable[[float], None] = time.sleep,
) -> tuple[Any, int, dict[str, Any] | None]:
    """Start a UniSim process that this script owns.

    COM attaches to a running UniSim, so nothing is dispatched while any
    UniSim runs: wait up to ``wait_closing_s`` for it to close, otherwise raise.
    After the dispatch exactly one UniSim must exist; if another one started
    at the same moment, ownership is unclear and ``UniSimSessionError`` is
    raised without driving or quitting either.

    Returns ``(app, pid, waited)``; ``waited`` records a wait for a closing UniSim.
    """
    running = set(pids())
    polls = int(wait_closing_s / poll_closing_s) if poll_closing_s > 0 else 0
    first = sorted(running)
    for i in range(polls):
        if not running:
            break
        sleep(poll_closing_s)
        running = set(pids())
    if running:
        raise UniSimSessionError(
            f"UniSim is already running (PIDs {sorted(running)}); waited {wait_closing_s:.0f} s "
            "for it to close. Close it or end the orphan process: a running UniSim is never "
            "driven or quit."
        )
    waited = {"pids": first, "seconds": round(i * poll_closing_s, 1)} if first else None
    app = dispatch()
    running = set(pids())
    if len(running) != 1:
        del app
        raise UniSimSessionError(
            f"expected one UniSim process after start, found {sorted(running)} (another "
            "UniSim started at the same time); none of them is driven or quit."
        )
    return app, next(iter(running)), waited


# ---------------------------------------------------------------------------
# Pop-up watchdog (win32gui only, no COM)
# ---------------------------------------------------------------------------


def _dialogs(pids: set[int]) -> list[int]:
    import win32gui
    import win32process

    found: list[int] = []

    def visit(hwnd, acc):
        if win32gui.IsWindowVisible(hwnd) and win32gui.GetClassName(hwnd) == "#32770":
            if win32process.GetWindowThreadProcessId(hwnd)[1] in pids:
                acc.append(hwnd)
        return True

    win32gui.EnumWindows(visit, found)
    return found


def dismiss(hwnd: int, record: Callable | None = None) -> dict[str, Any]:
    """Record the text of one dialog and press a safe button (never Yes)."""
    import win32con
    import win32gui

    children: list[int] = []
    win32gui.EnumChildWindows(hwnd, lambda h, acc: acc.append(h) or True, children)
    texts, buttons = [], []
    for child in children:
        cls, txt = win32gui.GetClassName(child), win32gui.GetWindowText(child).strip()
        if cls == "Button":
            buttons.append((txt.replace("&", "").lower(), child))
        elif txt:
            texts.append(txt)
    event = {
        "time": time.strftime("%Y-%m-%d %H:%M:%S"),
        "title": win32gui.GetWindowText(hwnd),
        "text": " | ".join(texts),
        "buttons": [b for b, _ in buttons],
        "action": None,
    }
    for name in SAFE_BUTTONS:
        hit = next((c for b, c in buttons if b == name), None)
        if hit:
            event["action"] = f"pressed {name}"
            if record is not None:
                record(event)
            win32gui.PostMessage(hit, win32con.BM_CLICK, 0, 0)
            return event
    event["action"] = "WM_CLOSE"
    if record is not None:
        record(event)
    win32gui.PostMessage(hwnd, win32con.WM_CLOSE, 0, 0)
    return event


class PopupWatchdog:
    """Background thread that records and dismisses dialogs of the given PIDs."""

    def __init__(
        self,
        pids: Iterable[int],
        interval: float = 0.5,
        on_event: Callable[[dict[str, Any]], None] | None = None,
    ):
        self.pids, self.interval, self.on_event = set(pids), interval, on_event
        self.events: list[dict[str, Any]] = []
        self._stop, self._seen = threading.Event(), {}
        self._thread = threading.Thread(target=self._run, daemon=True)

    def _run(self):
        while not self._stop.is_set():
            try:
                for hwnd in _dialogs(self.pids):
                    if time.monotonic() - self._seen.get(hwnd, -1e9) > 2.0:
                        self._seen[hwnd] = time.monotonic()
                        # Publish the evidence before the click unblocks a COM call.
                        event = dismiss(hwnd, self.events.append)
                        logger.warning("UniSim pop-up dismissed: %s", event)
                        if self.on_event:
                            self.on_event(event)
            except Exception as exc:  # noqa: BLE001 - a window can vanish mid-scan
                self.events.append(
                    {"time": time.strftime("%H:%M:%S"), "error": repr(exc)[:200]}
                )
            self._stop.wait(self.interval)

    def start(self) -> PopupWatchdog:
        self._thread.start()
        return self

    def stop(self) -> None:
        self._stop.set()
        self._thread.join(timeout=5)

    def mark(self) -> int:
        return len(self.events)

    def since(self, mark: int = 0) -> list[dict[str, Any]]:
        """Dialog events (not scan errors) recorded after ``mark``."""
        return [e for e in self.events[mark:] if "text" in e]


# ---------------------------------------------------------------------------
# Solve-status helpers (plain COM reads, usable on any case object)
# ---------------------------------------------------------------------------


def _safe(read: Callable[[], Any]) -> Any:
    try:
        return read()
    except Exception:  # noqa: BLE001 - COM raises many types
        return None


def _flagged(value: Any) -> bool:
    """IsInconsistent of an array variable is a tuple with one flag per element."""
    if isinstance(value, (tuple, list)):
        return any(_flagged(v) for v in value)
    return bool(value)


def _items(collection) -> list[Any]:
    count = _safe(lambda: int(collection.Count)) or 0
    return [
        item
        for item in (_safe(lambda i=i: collection.Item(i)) for i in range(count))
        if item is not None
    ]


def _name(obj) -> str:
    return str(_safe(lambda: obj.name) or "").strip()


def is_solving(case) -> bool:
    """``case.Solver.IsSolving``; False when the property is missing."""
    return bool(_safe(lambda: case.Solver.IsSolving))


def inconsistent_scan(flowsheet, path: str = "Main") -> list[dict[str, str]]:
    """Stream variables and tee splits that UniSim flags as inconsistent."""
    out: list[dict[str, str]] = []
    for stream in _items(_safe(lambda: flowsheet.MaterialStreams)):
        for attr in STREAM_FLAGS:
            if _safe(lambda: _flagged(getattr(stream, attr).IsInconsistent)):
                out.append({"object": f"{path}/{_name(stream)}", "variable": attr})
    for op in _items(_safe(lambda: flowsheet.Operations)):
        if str(_safe(lambda: op.TypeName)) == "teeop" and _safe(
            lambda: _flagged(op.Splits.IsInconsistent)
        ):
            out.append({"object": f"{path}/{_name(op)}", "variable": "Splits"})
    for sub in _items(_safe(lambda: flowsheet.Flowsheets)):
        out += inconsistent_scan(sub, f"{path}/{_name(sub)}")
    return out


# ---------------------------------------------------------------------------
# The session
# ---------------------------------------------------------------------------


class UniSimSession:
    """One UniSim process owned by this script.

    Keyword arguments starting with ``_`` replace COM and process calls in tests.
    """

    def __init__(
        self,
        visible: bool = False,
        work_dir: str | None = None,
        watch_popups: bool = True,
        wait_closing_s: float = 60.0,
        poll_closing_s: float = 2.0,
        shutdown_limit_s: float = 120.0,
        _dispatch: Callable[[], Any] | None = None,
        _pids: Callable[[], Iterable[int]] | None = None,
        _watchdog: Callable[[set[int]], Any] | None = None,
        _kill: Callable[[int], None] | None = None,
        _sleep: Callable[[float], None] | None = None,
    ):
        self.visible, self.watch_popups = visible, watch_popups
        self.wait_closing_s, self.poll_closing_s = wait_closing_s, poll_closing_s
        #: Close(False) and Quit() get this long before the own PID is ended.
        self.shutdown_limit_s = shutdown_limit_s
        self._dispatch = _dispatch or _dispatch_ex
        self._pids = _pids or pids_of
        self._watchdog = _watchdog or (lambda pids: PopupWatchdog(pids).start())
        self._kill = _kill or kill_pid
        self._sleep = _sleep or time.sleep
        self._given_work_dir = Path(work_dir) if work_dir else None
        self._work_dir: Path | None = None
        self._open: list[dict[str, Any]] = []  # {"case", "source", "sha256"}
        self._lock = threading.Lock()
        self.app = None
        self.pid: int | None = None
        self.watchdog = None
        #: Label of a limit that fired and has not been raised yet.
        self.timed_out: str | None = None
        self.report: dict[str, Any] = {
            "pids": [],
            "sources": [],
            "popups": [],
            "timeouts": [],
        }

    # -- lifetime -------------------------------------------------------------

    def __enter__(self) -> UniSimSession:
        return self.start()

    def __exit__(self, exc_type, exc, tb) -> bool:
        self.close(error=exc_type is not None)
        return False

    def start(self) -> UniSimSession:
        """Start the own UniSim process (no-op when already running)."""
        if self.app is not None:
            return self
        self.app, self.pid, waited = start_owned_unisim(
            self._dispatch,
            self._pids,
            self.wait_closing_s,
            self.poll_closing_s,
            self._sleep,
        )
        self.report["pids"].append(self.pid)
        if waited:
            self.report["waited_for_closing_unisim"] = waited
        try:
            if self.watch_popups:
                self.watchdog = self._watchdog({self.pid})
            self.app.Visible = bool(self.visible)
        except Exception:
            self._end_process()
            raise
        logger.info("Started own UniSim process %s", self.pid)
        return self

    def close(self, error: bool = False) -> None:
        """Close every open case, quit and end the own process, check sources.

        Unless ``error`` says an exception is already on its way, raises
        ``UniSimTimeout`` if a limit ended the process and the timeout was not
        raised yet, and ``UniSimSessionError`` if a source file changed.
        """
        self._end_process()
        if self._work_dir is not None and self._given_work_dir is None:
            shutil.rmtree(self._work_dir, ignore_errors=True)
            self._work_dir = None
        for entry in self.report["sources"]:
            if "unchanged" not in entry:  # the copy never opened
                entry["unchanged"] = (
                    _safe(lambda e=entry: sha256(e["source"])) == entry["sha256"]
                )
        changed = [
            s["source"] for s in self.report["sources"] if s["unchanged"] is False
        ]
        self.report["sources_unchanged"] = not changed
        pending, self.timed_out = self.timed_out, None
        if pending and not error:
            raise UniSimTimeout(f"{pending}: UniSim process ended")
        unreported = [
            s["source"]
            for s in self.report["sources"]
            if s["unchanged"] is False and not s.get("reported")
        ]
        if unreported and not error:
            raise UniSimSessionError(
                f"source model changed while its copy was open: {unreported}"
            )

    def _end_process(self) -> None:
        # Close(False) or Quit() can block on a dialog; end the own PID at a deadline.
        deadline = None
        if self.pid is not None and self.shutdown_limit_s:
            deadline = threading.Timer(
                self.shutdown_limit_s, self._kill, args=(self.pid,)
            )
            deadline.daemon = True
            deadline.start()
        try:
            for record in list(self._open):
                self._close_record(record)
            if self.app is not None:
                _safe(lambda: self.app.Quit())  # a dead proxy fails on the lookup too
        finally:
            if deadline is not None:
                deadline.cancel()
        self.app = None
        if self.watchdog is not None:
            _safe(self.watchdog.stop)
            self.report["popups"] = self.report["popups"] + list(
                _safe(lambda: self.watchdog.since(0)) or []
            )
            self.watchdog = None
        if self.pid is not None:
            if self.pid in set(_safe(self._pids) or ()):
                self._kill(
                    self.pid
                )  # no orphan when Quit did not end it; only ever the own PID
            self.pid = None

    # -- limits ---------------------------------------------------------------

    def _expire(self, what: str) -> None:
        with self._lock:
            if self.pid is None:
                return
            self.timed_out = what
            self.report["timeouts"].append({"what": what, "pid": self.pid})
            logger.error("%s: ending own UniSim process %s", what, self.pid)
            self._kill(self.pid)

    def _take_timeout(self, label: str) -> UniSimTimeout | None:
        """The timeout for ``label`` if it fired (cleared, so it is raised once)."""
        with self._lock:
            if self.timed_out != label:
                return None
            self.timed_out = None
            return UniSimTimeout(f"{label}: UniSim process ended")

    @contextlib.contextmanager
    def limit(self, seconds: float | None, what: str = "UniSim work"):
        """End the own process when the block takes longer than ``seconds``.

        ``None`` or 0 disables the limit. Raises ``UniSimTimeout`` once when it
        fires; the session is then finished and must be closed.
        """
        if not seconds:
            yield
            return
        label = f"{what} exceeded {seconds:g} s"
        timer = threading.Timer(seconds, self._expire, args=(label,))
        timer.daemon = True
        timer.start()
        try:
            yield
        except Exception as exc:
            timeout = self._take_timeout(label)
            if timeout is not None:
                raise timeout from exc
            raise
        finally:
            timer.cancel()
        timeout = self._take_timeout(label)
        if timeout is not None:
            raise timeout

    # -- cases ----------------------------------------------------------------

    def _work(self) -> Path:
        if self._work_dir is None:
            self._work_dir = self._given_work_dir or Path(
                tempfile.mkdtemp(prefix="unisim_copy_")
            )
            self._work_dir.mkdir(parents=True, exist_ok=True)
        return self._work_dir

    def open_copy(self, path) -> Any:
        """Open a writable copy of ``path``; the source file is never opened."""
        if self.app is None:
            self.start()
        source = Path(path).resolve()
        if not source.is_file():
            raise FileNotFoundError(f"UniSim file not found: {source}")
        digest = sha256(source)
        copy = self._work() / f"{len(self.report['sources']) + 1:02d}_{source.name}"
        shutil.copy2(source, copy)
        os.chmod(copy, stat.S_IWRITE | stat.S_IREAD)  # copy2 keeps a read-only flag
        entry = {"source": str(source), "copy": str(copy), "sha256": digest}
        self.report["sources"].append(entry)
        return self._open_saved(copy, entry)

    def _raise_licence_error(self, mark: int) -> None:
        for event in self.popups[mark:]:
            message = " ".join((event.get("title", ""), event.get("text", "")))
            message = " ".join(message.lower().replace("licence", "license").split())
            if "could not get the unisim design application license" in message:
                raise UniSimLicenceError(event.get("text") or event["title"])

    def _open_saved(self, path: Path, entry=None) -> Any:
        mark = len(self.popups)
        try:
            case = self.app.SimulationCases.Open(str(path))
        except Exception:
            self._raise_licence_error(mark)
            raise
        self._open.append({"case": case, "entry": entry})
        self._raise_licence_error(mark)
        return case

    def open_work_file(self, path) -> Any:
        """Open a builder-owned saved case directly and track it for Close(False)."""
        path = Path(path).resolve(strict=True)
        if self.app is None:
            self.start()
        return self._open_saved(path)

    def check_licence(
        self, saved_case=None, seconds: float = 60.0, observation_s: float = 20.0
    ) -> None:
        """Prove that a saved case opens and responds in the owned UniSim process.

        With no input, save and reopen a temporary blank case. An unrelated
        COM error propagates unchanged. A vanished PID alone cannot establish
        that a licence was refused.
        """
        if self.app is None:
            self.start()
        mark = len(self.popups)
        if not math.isfinite(observation_s) or not 0 <= observation_s < seconds:
            raise ValueError(
                "observation_s must be nonnegative and shorter than the licence timeout"
            )
        with self.limit(self._seconds(seconds), "checking the UniSim licence"):
            try:
                if saved_case is None:
                    with tempfile.TemporaryDirectory(dir=self._work()) as work:
                        probe = Path(work) / "licence-probe.usc"
                        blank = self.new_case()
                        try:
                            blank.SaveAs(str(probe))
                        finally:
                            self.close_case(blank)
                        self._check_saved_case(
                            self.open_work_file(probe), mark, observation_s
                        )
                else:
                    self._check_saved_case(
                        self.open_copy(saved_case), mark, observation_s
                    )
            except Exception:
                self._raise_licence_error(mark)
                raise

    def _check_saved_case(self, case, mark: int, observation_s: float) -> None:
        end = time.monotonic() + observation_s
        try:
            while True:
                self._poll_idle(case, 0.25)
                self._raise_licence_error(mark)
                if self.pid not in self._pids():
                    raise UniSimSessionError(
                        "UniSim exited while opening the licence probe"
                    )
                remaining = end - time.monotonic()
                if remaining <= 0:
                    break
                self._sleep(min(0.5, remaining))
        finally:
            self.close_case(case)

    def new_case(self) -> Any:
        """Create a blank case in the own process."""
        if self.app is None:
            self.start()
        try:
            case = self.app.SimulationCases.Add()
        except Exception:  # noqa: BLE001 - some versions need an explicit name
            case = self.app.SimulationCases.Add("")
        self._open.append({"case": case, "entry": None})
        return case

    def close_case(self, case) -> None:
        """Close a case without saving and check that its source is unchanged."""
        record = next((r for r in self._open if r["case"] is case), None)
        if record is None:
            _safe(lambda: case.Close(False))
            return
        self._close_record(record)
        entry = record["entry"]
        if entry is not None and entry["unchanged"] is False:
            entry["reported"] = True
            raise UniSimSessionError(
                f"source model changed while its copy was open: {entry['source']}"
            )

    def _close_record(self, record: dict[str, Any]) -> None:
        case = record["case"]
        try:
            case.Close(False)
        except Exception:  # noqa: BLE001
            _safe(lambda: case.Close())
        self._open.remove(record)
        entry = record["entry"]
        if entry is not None:
            entry["unchanged"] = (
                _safe(lambda: sha256(entry["source"])) == entry["sha256"]
            )

    # -- solving --------------------------------------------------------------

    @staticmethod
    def _seconds(value: float) -> float:
        if not math.isfinite(value) or value <= 0:
            raise ValueError("expected a finite, positive time in seconds")
        return value

    def _poll_idle(self, case, poll_s: float) -> None:
        self._seconds(poll_s)
        # A dead COM proxy must not be reported as an idle solver.
        while case.Solver.IsSolving:
            if self.timed_out:
                raise UniSimTimeout(self.timed_out)
            self._sleep(poll_s)

    def wait_idle(self, case, seconds: float = 120.0, poll_s: float = 0.25) -> None:
        """Wait for the solver with a wall-clock bound, including blocked COM reads."""
        with self.limit(self._seconds(seconds), "waiting for the UniSim solver"):
            self._poll_idle(case, poll_s)

    @contextlib.contextmanager
    def hold(self, case, seconds: float = 120.0):
        """Pause for edits, restore the prior state and wait for a released solver."""
        seconds = self._seconds(seconds)
        enabled = False
        try:
            with self.limit(seconds, "holding the UniSim solver"):
                solver = case.Solver
                enabled = bool(solver.CanSolve)
                solver.CanSolve = False
                self._poll_idle(case, 0.25)
            yield
        except UniSimTimeout:
            enabled = False  # the owned process was ended at the limit
            raise
        finally:
            if enabled:
                with self.limit(seconds, "releasing the UniSim solver"):
                    solver.CanSolve = True
                    self._poll_idle(case, 0.25)

    def solve(self, case, poll_s: float = 0.5, seconds: float = 120.0) -> float:
        """Enable the solver and wait up to ``seconds`` for it to become idle."""
        start = time.monotonic()
        with self.limit(self._seconds(seconds), "solving the UniSim case"):
            case.Solver.CanSolve = True
            self._poll_idle(case, poll_s)
        return round(time.monotonic() - start, 1)

    def solve_status(self, case) -> dict[str, Any]:
        """Solver state and the variables UniSim flags as inconsistent."""
        return {
            "is_solving": is_solving(case),
            "inconsistent": inconsistent_scan(case.Flowsheet),
        }

    @property
    def popups(self) -> list[dict[str, Any]]:
        """Dialogs dismissed so far (closed sessions included)."""
        live = (
            list(_safe(lambda: self.watchdog.since(0)) or [])
            if self.watchdog is not None
            else []
        )
        return self.report["popups"] + live

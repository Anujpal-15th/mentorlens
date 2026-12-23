"""Starts harness.py in a fresh process for each run and always gets an answer back.

RUNNER_MODE decides where:
  docker (default)  a new container with no network, a read-only disk and small limits
  local             a plain process on this computer, for demos with your own code only
"""
import json
import os
import shutil
import subprocess
import sys
import tempfile
import threading
import uuid
from pathlib import Path

HARNESS = Path(__file__).with_name("harness.py")
IMAGE = "mentorlens-runner"
KILL_AFTER_S = 8        # harness.py stops itself after about 5 seconds
MAX_REPLY = 5_000_000   # bytes; harness.py stays below it
MAX_WAIT_S = 15         # the backend gives up after 30
_slots = threading.BoundedSemaphore(4)


class Unavailable(Exception):
    """No run is possible now. The message is for whoever runs the service."""


def mode():
    return os.environ.get("RUNNER_MODE", "docker").strip().lower()


def _reply(outcome, error=None):
    return {"outcome": outcome, "output": None, "stdout": "", "error": error, "steps": []}


def _command(name):
    if mode() == "local":
        # sys._base_executable: on Windows a venv's python.exe only starts another process, which a kill would miss
        return [getattr(sys, "_base_executable", None) or sys.executable, "-I", "-S", str(HARNESS)]
    if mode() != "docker":
        raise Unavailable("RUNNER_MODE must be docker or local")
    if not shutil.which("docker"):
        raise Unavailable("Docker is not installed. For a demo with your own code, set RUNNER_MODE=local")
    return ["docker", "run", "--rm", "-i", "--name", name, "--network", "none", "--read-only", "--tmpfs", "/tmp",
            "--user", "1000", "--memory", "256m", "--memory-swap", "256m", "--cpus", "1", "--pids-limit", "64",
            "--log-driver", "none", "--cap-drop", "ALL", "--security-opt", "no-new-privileges", IMAGE]


def _talk(command, request, folder, env):
    """(exit code, output) of one process. The code is None when it was stopped for its time or its output."""
    with subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                          cwd=folder, env=env) as p:
        stopped = threading.Event()

        def stop():
            stopped.set()
            p.kill()
        timer = threading.Timer(KILL_AFTER_S, stop)
        timer.start()
        try:
            try:
                p.stdin.write(request)
                p.stdin.close()
            except OSError:  # it ended without reading
                pass
            out = p.stdout.read(MAX_REPLY + 1)  # never more, whatever the code writes
            if len(out) > MAX_REPLY:
                stop()
            p.wait()
        finally:
            timer.cancel()
        return (None if stopped.is_set() else p.returncode), out


def run(code, input_text):
    """The `POST /run` reply for one submission."""
    name = f"mentorlens-{uuid.uuid4().hex}"
    command = _command(name)
    if not _slots.acquire(timeout=MAX_WAIT_S):
        raise Unavailable("All runners are busy")
    try:
        with tempfile.TemporaryDirectory(prefix="run_") as folder:
            # No inherited settings: they can hold keys and passwords.
            keep = ("SYSTEMROOT",) if mode() == "local" else ("SYSTEMROOT", "PATH", "HOME", "DOCKER_HOST", "USERPROFILE")
            code_, out = _talk(command, json.dumps({"code": code, "inputText": input_text}).encode(), folder,
                               {k: os.environ[k] for k in keep if k in os.environ})
        if code_ is None and mode() == "docker":  # stopping the docker command leaves the container running
            subprocess.run(["docker", "kill", name], capture_output=True, check=False, timeout=10)
    finally:
        _slots.release()
    if code_ is None:
        return _reply("EXCEPTION", "The output is too large.") if len(out) > MAX_REPLY else _reply("TIMED_OUT")
    if mode() == "docker" and code_ in (125, 126, 127):
        raise Unavailable("Docker could not start the runner image; build it with: docker build -t mentorlens-runner runner")
    try:
        reply = json.loads(out)
        return reply if isinstance(reply, dict) and "outcome" in reply else _reply("EXCEPTION", "The run stopped unexpectedly.")
    except ValueError:
        return _reply("EXCEPTION", "The run stopped unexpectedly. It may have used too much memory or recursed too deeply.")

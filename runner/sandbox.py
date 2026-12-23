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
            "--cap-drop", "ALL", "--security-opt", "no-new-privileges", IMAGE]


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
            done = subprocess.run(
                command, input=json.dumps({"code": code, "inputText": input_text}).encode(),
                capture_output=True, timeout=KILL_AFTER_S, cwd=folder, check=False,
                env={k: os.environ[k] for k in keep if k in os.environ})
    except subprocess.TimeoutExpired:
        if mode() == "docker":
            subprocess.run(["docker", "kill", name], capture_output=True, check=False, timeout=10)
        return _reply("TIMED_OUT")
    finally:
        _slots.release()
    if mode() == "docker" and done.returncode in (125, 126, 127):
        raise Unavailable("Docker could not start the runner image; build it with: docker build -t mentorlens-runner runner")
    try:
        reply = json.loads(done.stdout)
        return reply if isinstance(reply, dict) and "outcome" in reply else _reply("EXCEPTION", "The run stopped unexpectedly.")
    except ValueError:
        return _reply("EXCEPTION", "The run stopped unexpectedly. It may have used too much memory or recursed too deeply.")

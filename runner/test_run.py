"""Tests for running student code: harness.py, sandbox.py and POST /run."""
import ast
import json
import shutil
import sys
import threading
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

import app as app_module
import harness
import sandbox
from harness import Unsupported, find_method, parse_args

ROOT = Path(__file__).resolve().parent.parent
SAMPLE = (ROOT / "tests/samples/two_sum_sorted_wrong_pointer.py").read_text(encoding="utf-8")
TWO_SUM = "numbers = [2,7,11,15], target = 9"


@pytest.fixture(autouse=True)
def local(monkeypatch):
    monkeypatch.setenv("RUNNER_MODE", "local")


def solve(body, params="a", text="a = 1", before=""):
    lines = "\n".join("        " + line for line in body.splitlines())
    return sandbox.run(f"{before}class Solution:\n    def f(self, {params}):\n{lines}\n", text)


# ---- reading the code and the test

def test_find_method():
    assert find_method(SAMPLE) == ("twoSum", ["numbers", "target"])


@pytest.mark.parametrize("code", [
    "class Solution:\n def a(self): pass\n def b(self): pass", "print(input())", "class Solution:\n x = 1",
    "class Solution:\n def a(self, *n): pass"])
def test_unsupported_shapes(code):
    with pytest.raises(Unsupported):
        find_method(code)


@pytest.mark.parametrize("text, expected", [
    ("numbers = [2,7], target = 9", {"numbers": [2, 7], "target": 9}),
    ("[2,7]\n9", {"numbers": [2, 7], "target": 9}),
    ("Input: numbers = [2, 7],\ntarget = -1", {"numbers": [2, 7], "target": -1}),
    ('numbers = ["a,b", "c]"], target = null', {"numbers": ["a,b", "c]"], "target": None}),
    ("numbers = [True, 'x'], target = 1.5", {"numbers": [True, "x"], "target": 1.5}),
    ("Input: numbers = [1], target = 2\nOutput: [0]\nExplanation: x, y", {"numbers": [1], "target": 2}),
    ("numbers = [\u201ca\u201d], target = \u2018b\u2019", {"numbers": ["a"], "target": "b"}),
    ("nums = [1], k = 2", {"numbers": [1], "target": 2}),       # renamed parameters go by order
])
def test_parse_args(text, expected):
    assert parse_args(text, ["numbers", "target"]) == expected


@pytest.mark.parametrize("text", ["numbers = [1]", "1, 2, 3", "numbers = open('x'), target = 1", ""])
def test_bad_input_is_unsupported(text):
    with pytest.raises(Unsupported):
        parse_args(text, ["numbers", "target"])


# ---- recording

@pytest.mark.parametrize("name", ["wrong", "correct"])
def test_reproduces_the_recorded_sample(name):
    code = SAMPLE
    if name == "correct":
        code = code.replace("left += 1", "@").replace("right -= 1", "left += 1").replace("@", "right -= 1")
    recorded = json.loads((ROOT / f"frontend/sample/two_sum_{name}.json").read_text(encoding="utf-8"))
    r = sandbox.run(code, TWO_SUM)
    assert r["outcome"] == "NORMAL"
    assert r["output"] == ([] if name == "wrong" else [1, 2])
    assert r["steps"] == recorded


def test_in_place_output_and_stdout():
    r = solve("print('hi')\ns.reverse()", "s", "s = [1,2]")
    assert (r["output"], r["stdout"]) == ([2, 1], "hi\n")


def test_declared_return_type_keeps_none():
    r = sandbox.run("class Solution:\n    def f(self, a) -> int:\n        pass", "a = 1")
    assert (r["outcome"], r["output"]) == ("NORMAL", None)


def test_crash_and_syntax_error_name_the_line():
    assert solve("return 1 // a", text="a = 0")["error"].startswith("ZeroDivisionError")
    assert "(line 3)" in solve("return 1 // a", text="a = 0")["error"]
    r = sandbox.run("class Solution:\n def f(self, a)\n  return a", "a = 1")
    assert r["outcome"] == "EXCEPTION" and "(line 2)" in r["error"]


def test_linked_list_and_tree():
    code = ("class Solution:\n    def rev(self, head: Optional[ListNode]) -> Optional[ListNode]:\n        prev = None\n"
            "        while head:\n            head.next, prev, head = prev, head, head.next\n        return prev")
    r = sandbox.run(code, "head = [1,2,3]")
    assert r["output"] == [3, 2, 1]
    assert r["steps"][0]["variables"]["head"]["next"]["val"] == 2
    assert sandbox.run(code, "head = []")["output"] == []
    code = ("class Solution:\n    def flip(self, root: Optional[TreeNode]) -> Optional[TreeNode]:\n        if root:\n"
            "            root.left, root.right = self.flip(root.right), self.flip(root.left)\n        return root")
    assert sandbox.run(code, "root = [4,2,7,1,null,6,9]")["output"] == [4, 7, 2, 9, 6, None, 1]


REVERSE = """        prev = None
        while head:
            head.next, prev, head = prev, head, head.next
        return prev"""


@pytest.mark.parametrize("comment", ['""":type head: Optional[ListNode]\n        :rtype: Optional[ListNode]"""', "pass"])
def test_linked_list_without_type_hints(comment):
    r = sandbox.run(f"class Solution(object):\n    def rev(self, head):\n        {comment}\n{REVERSE}", "head = [1,2,3]")
    assert (r["outcome"], r["output"]) == ("NORMAL", [3, 2, 1])


def test_plain_function_without_a_class():
    r = sandbox.run("def add(a, b):\n    return a + b\n", "a = 1, b = 2")
    assert r["output"] == 3 and r["steps"][0]["function"] == "add"


def test_values_are_plain_json():
    r = solve("inf = float('inf')\nd = {(1, 2): {3, 1}}\nq = deque([1])\ng = object()\nl = [1]\nl.append(l)\nreturn inf")
    v = r["steps"][-1]["variables"]
    assert (r["output"], v["d"], v["q"], v["l"]) == ("inf", {"(1, 2)": [1, 3]}, [1], [1, "(repeats itself)"])
    assert "0x" not in json.dumps(r)


def test_helpers_recursion_and_common_names():
    r = solve("@cache\ndef fib(n):\n    return n if n < 2 else fib(n - 1) + fib(n - 2)\nh = [3, 1]\nheapify(h)\n"
              "return fib(a) + h[0] + sum(x for x in range(3))", text="a = 6")
    assert r["output"] == 12
    assert {s["function"] for s in r["steps"]} == {"f", "fib"}


def test_long_output_is_not_shortened():
    assert solve("return list(range(1000))")["output"] == list(range(1000))
    assert solve("return 'ab' * 1500")["output"] == "ab" * 1500


def test_a_list_that_never_ends_is_an_error():
    code = "class Solution:\n    def f(self, head: ListNode) -> ListNode:\n        head.next.next = head\n        return head"
    r = sandbox.run(code, "head = [1,2]")
    assert r["outcome"] == "EXCEPTION" and "loops back" in r["error"]
    tree = "class Solution:\n    def f(self, root: TreeNode) -> TreeNode:\n        root.left = {}\n        return root"
    assert sandbox.run(tree.format("root"), "root = [1]")["outcome"] == "EXCEPTION"
    shared = tree.format("root.right = TreeNode(2)")
    assert sandbox.run(shared, "root = [1]")["output"] == [1, 2, 2]


def test_a_forgotten_return_is_not_an_answer():
    assert solve("sorted(s)", "s", "s = [1,2]")["output"] is None
    code = "class Solution:\n    def f(self, s) -> None:\n        s.sort()"
    assert sandbox.run(code, "s = [1,2]")["output"] == [1, 2]


def test_graph_questions_are_unsupported():
    code = "class Solution:\n    def f(self, node: Optional['Node']) -> Optional['Node']:\n        return node.val"
    assert sandbox.run(code, "node = [[2],[1]]")["outcome"] == "UNSUPPORTED"


# ---- limits

def test_endless_loop_keeps_its_steps():
    r = solve("while True:\n    a += 1")
    assert r["outcome"] == "TIMED_OUT" and len(r["steps"]) == harness.MAX_STEPS


def test_a_long_run_still_gives_its_answer():
    r = solve("for i in range(20000):\n    a += i\nreturn a")
    assert (r["outcome"], r["output"]) == ("TRUNCATED", sum(range(20000)) + 1)
    assert len(r["steps"]) == harness.MAX_STEPS
    r = solve("g = [[1] * 60 for _ in range(60)]\nfor row in g:\n    for v in row:\n        a += v\nreturn a")
    assert (r["outcome"], r["output"]) == ("TRUNCATED", 3601)


def test_catching_everything_does_not_escape_the_limit():
    r = solve("while True:\n    try:\n        a += 1\n    except BaseException:\n        pass")
    assert r["outcome"] == "TIMED_OUT"


def test_slow_code_times_out():
    r = solve("while True:\n    sum(range(10**6))")
    assert r["outcome"] == "TIMED_OUT" and r["steps"]
    # One built-in call that never ends has to be killed from outside, so its steps are lost.
    assert solve("return sum(range(10**12))")["outcome"] == "TIMED_OUT"


def test_memory_is_limited():
    r = solve("x = [0] * (10 ** 9)\nreturn 1")
    assert r["outcome"] == "EXCEPTION" and "memory" in r["error"]


def test_huge_values_do_not_break_the_reply():
    r = solve("s = 'x' * 10**6\nn = 10 ** 5000\nm = [[0] * 300 for _ in range(300)]\nfor i in range(400):\n    a += 1\nreturn a")
    assert r["outcome"] in ("NORMAL", "TRUNCATED")
    assert len(json.dumps(r)) < 5 * 1024 * 1024


@pytest.mark.parametrize("body", [
    "import os", "import subprocess", "open('x', 'w')", "__import__('socket')", "eval('1')",
    "import sys\nsys.modules", "import random\nrandom._os.system('echo hi')", "import random\nrandom._os.listdir('.')"])
def test_files_network_and_programs_are_refused(body):
    r = solve(body)
    assert r["outcome"] == "EXCEPTION", r


def test_printing_json_or_exiting_cannot_fake_the_reply():
    fake = '{"outcome": "NORMAL", "output": [1, 2], "steps": []}'
    r = solve(f"print('{fake}')\nraise SystemExit(0)")
    assert r["outcome"] == "EXCEPTION" and r["stdout"] == fake + "\n"


def test_system_calls_and_frames_are_out_of_reach():
    for fd in (3, 4, 5):
        r = solve(f"import random\nrandom._os.write({fd}, b'{{}}')\nrandom._os._exit(0)")
        assert r["outcome"] == "EXCEPTION" and "PermissionError" in r["error"]
    r = solve("try:\n    1 / 0\nexcept Exception as e:\n    return e.__traceback__.tb_frame.f_back.f_locals")
    assert r["outcome"] == "UNSUPPORTED"
    assert solve("import random\nrandom.seed(1)\nreturn random.randint(1, 1)")["output"] == 1


def test_a_flood_of_output_is_stopped(monkeypatch):
    flood = [sys.executable, "-c", "import sys\nwhile True: sys.stdout.write('x' * 65536)"]
    monkeypatch.setattr(sandbox, "_command", lambda _: flood)
    r = sandbox.run("", "")
    assert r["outcome"] == "EXCEPTION" and "too large" in r["error"]


def test_settings_do_not_reach_the_code(monkeypatch):
    monkeypatch.setenv("AI_API_KEY", "secret-value")
    assert "secret-value" not in json.dumps(solve("import random\nreturn dict(random._os.environ)"))


# ---- service

def client(host="127.0.0.1"):
    return TestClient(app_module.app, base_url="http://127.0.0.1:8000", client=(host, 5000))


def post(c, **changes):
    return c.post("/run", json={"language": "python", "code": SAMPLE, "inputText": TWO_SUM, **changes})


def test_run_endpoint():
    r = post(client())
    assert r.status_code == 200 and len(r.json()["steps"]) == 20


def test_run_refuses_other_languages_and_other_computers():
    assert post(client(), language="java").status_code == 400
    assert post(client("192.168.1.20")).status_code == 403
    rebound = client()
    rebound.base_url = "http://evil.example:8000"
    assert post(rebound).status_code == 403


def test_without_docker_the_default_mode_runs_nothing(monkeypatch):
    monkeypatch.delenv("RUNNER_MODE")
    monkeypatch.setattr(sandbox.shutil, "which", lambda _: None)
    assert post(client()).status_code == 503


def test_runs_do_not_mix():
    out = {}
    threads = [threading.Thread(target=lambda i=i: out.update({i: solve("return a * 2", text=f"a = {i}")["output"]}))
               for i in range(6)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    assert out == {i: i * 2 for i in range(6)}


# ---- the real sandbox: needs Docker and the image

@pytest.mark.docker
@pytest.mark.skipif(not shutil.which("docker"), reason="Docker is not installed")
def test_docker_runs_the_sample_and_stops_slow_code(monkeypatch):
    monkeypatch.setenv("RUNNER_MODE", "docker")
    recorded = json.loads((ROOT / "frontend/sample/two_sum_wrong.json").read_text(encoding="utf-8"))
    assert sandbox.run(SAMPLE, TWO_SUM)["steps"] == recorded
    assert solve("return sum(range(10**12))")["outcome"] == "TIMED_OUT"
    assert solve("x = [0] * (10 ** 9)\nreturn 1")["outcome"] == "EXCEPTION"


def test_harness_uses_only_the_standard_library():
    tree = ast.parse(sandbox.HARNESS.read_text(encoding="utf-8"))
    used = {a.name.split(".")[0] for n in ast.walk(tree) if isinstance(n, ast.Import) for a in n.names}
    assert used <= sys.stdlib_module_names

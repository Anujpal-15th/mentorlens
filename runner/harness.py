"""Runs one student solution, records each step, and prints the result as JSON.

Started by sandbox.py in a new process for every run (`python -I -S harness.py`), with the
request on stdin. Standard library only, so the same file runs on a laptop and in Docker.
The reply format is `POST /run` in docs/api-contract.md.

The guards here (allowed imports, audit hook, memory limit) stop accidents and casual misuse.
They are not a security boundary: Python code can escape Python-level guards. Only the Docker
mode of sandbox.py may be used for code from strangers.
"""
import ast
import builtins
import io
import json
import math
import os
import re
import sys
import threading
import time
import types

MAX_STEPS = 5000
TIMEOUT_S = 5.0
MAX_REPLY_BYTES = 3_500_000    # the backend refuses more than 5 MB
MAX_STDOUT = 20_000
MAX_ITEMS = 200                # items kept from one list, dict or set
MAX_TEXT = 2_000               # characters kept from one string
MAX_NODES = 100                # nodes kept from one linked list or tree
MAX_DEPTH = 12
MEMORY_BYTES = 512 * 1024 * 1024
FILE = "<solution>"

ALLOWED = ("abc array bisect cmath collections collections.abc copy dataclasses datetime decimal enum "
           "fractions functools heapq itertools math numbers operator random re statistics string "
           "time typing").split()


class Unsupported(Exception):
    """The question type cannot be run yet. The message is shown to the student."""


# ---------------------------------------------------------------- reading the code and the test

def _callables(body, skip_self):
    found = []
    for f in body:
        if isinstance(f, ast.FunctionDef) and not f.name.startswith("_"):
            static = any(getattr(d, "id", "") == "staticmethod" for d in f.decorator_list)
            args = (f.args.posonlyargs + f.args.args)[1 if skip_self and not static else 0:]
            if f.args.vararg or f.args.kwarg or f.args.kwonlyargs:
                raise Unsupported("Methods with *args or keyword-only parameters are not supported yet.")
            names = [a.arg for a in args]
            found.append((f.name, names, names[:len(names) - len(f.args.defaults)], f))
    return found


def find_methods(tree):
    """[(name, [parameters], [required], node)] for each public method of class Solution, or, when
    there is no such class, for each plain function."""
    for node in tree.body:
        if isinstance(node, ast.ClassDef) and node.name == "Solution":
            found = _callables(node.body, skip_self=True)
            if not found:
                raise Unsupported("Class Solution has no method to run.")
            return found
    found = _callables(tree.body, skip_self=False)
    if not found:
        raise Unsupported("Paste your code as a class named Solution with one method, as LeetCode shows it.")
    return found


def type_hints(node):
    """({parameter: type}, return type) as text, from hints or from LeetCode's older `:type x: T` comments.

    Without either, a parameter used as `x.next` is a linked list and one used as `x.left` is a tree.
    """
    hints = {a.arg: ast.unparse(a.annotation) for a in node.args.posonlyargs + node.args.args if a.annotation}
    doc = ast.get_docstring(node) or ""
    for name, kind in re.findall(r":type\s+(\w+)\s*:\s*(.+)", doc):
        hints.setdefault(name, kind)
    returns = ast.unparse(node.returns) if node.returns else "".join(re.findall(r":rtype\s*:\s*(.+)", doc)[:1])
    params = {a.arg for a in node.args.posonlyargs + node.args.args} - {"self"}
    for n in ast.walk(node):
        if isinstance(n, ast.Attribute) and isinstance(n.value, ast.Name):
            kind = {"next": "ListNode", "left": "TreeNode", "right": "TreeNode"}.get(n.attr)
            if kind and n.value.id in params:
                hints.setdefault(n.value.id, kind)
    return hints, returns


def find_method(code):
    """(name, parameters) of the only public method."""
    found = find_methods(ast.parse(code))
    if len(found) != 1:
        raise Unsupported("Class Solution has several methods. Start the names of helper methods with _ .")
    return found[0][:2]


def parse_value(text):
    """JSON or a Python literal. Never eval."""
    text = text.strip()
    for read in (json.loads, ast.literal_eval):
        try:
            return read(text)
        except (ValueError, SyntaxError, TypeError, MemoryError, RecursionError):
            pass
    raise Unsupported(f"This part of the test input could not be read: {text[:80]}")


def _split(text):
    """Splits at commas and new lines that are outside brackets and quotes."""
    parts, start, depth, quote, i = [], 0, 0, None, 0
    while i < len(text):
        c = text[i]
        if quote:
            if c == "\\":
                i += 1
            elif c == quote:
                quote = None
        elif c in "\"'":
            quote = c
        elif c in "[{(":
            depth += 1
        elif c in "]})":
            depth -= 1
        elif c in ",\n" and depth == 0:
            parts.append(text[start:i])
            start = i + 1
        i += 1
    parts.append(text[start:])
    return [p.strip() for p in parts if p.strip()]


def tidy(text):
    """What comes along when a test is copied from a web page: curly quotes, `Input:`, and the `Output:` line."""
    text = text.translate(str.maketrans("\u201c\u201d\u2018\u2019\u00a0", "\"\"'' "))
    text = re.split(r"^\s*(?:output|expected|explanation)\s*:", text, maxsplit=1, flags=re.I | re.M)[0]
    return re.sub(r"^\s*input\s*:\s*", "", text, flags=re.I)


def parse_args(input_text, params, required=None):
    """{parameter: value}, from `a = 1, b = [2]` or from bare values in order."""
    required = params if required is None else required
    parts = _split(tidy(input_text))
    named = [re.match(r"([A-Za-z_]\w*)\s*=(?!=)\s*(.*)", p, re.S) for p in parts]
    if parts and all(named):
        given = {m[1]: parse_value(m[2]) for m in named}
        if set(given) <= set(params) and set(required) <= set(given):
            return given
        values = list(given.values())       # the student renamed a parameter: go by order
    else:
        values = [parse_value(p) for p in parts]
    if not len(required) <= len(values) <= len(params):
        raise Unsupported(f"The method takes {len(params)} value(s) ({', '.join(params)}), "
                          f"but the test input has {len(values)}.")
    return dict(zip(params, values))


# ---------------------------------------------------------------- linked lists and trees

class ListNode:
    def __init__(self, val=0, next=None):
        self.val = val
        self.next = next


class TreeNode:
    def __init__(self, val=0, left=None, right=None):
        self.val = val
        self.left = left
        self.right = right


def build_list(values, node=ListNode):
    head = None
    for v in reversed(values):
        n = node(v)
        n.next = head
        head = n
    return head


def build_tree(values, node=TreeNode):
    """From LeetCode's level order, where null marks a missing child."""
    if not values or values[0] is None:
        return None
    root = node(values[0])
    waiting, i = [root], 1
    for parent in waiting:
        for side in ("left", "right"):
            if i < len(values) and values[i] is not None:
                child = node(values[i])
                setattr(parent, side, child)
                waiting.append(child)
            i += 1
        if i >= len(values):
            break
    return root


def _convert(value, annotation, make_list, make_tree):
    if "ListNode" in annotation or "TreeNode" in annotation:
        build = make_list if "ListNode" in annotation else make_tree
        if re.search(r"\b[Ll]ist\[", annotation):
            return [build(v or []) for v in value]
        if value is None or isinstance(value, list):
            return build(value or [])
        raise Unsupported("A linked list or tree must be given as a list, for example [1,2,3]. "
                          "Questions that pass a single node, such as p = 5, are not supported yet.")
    if re.search(r"\bNode\b", annotation):
        raise Unsupported("Questions that use the class Node, such as graphs, are not supported yet.")
    return value


def is_list_node(v):
    return hasattr(v, "__dict__") and "val" in vars(v) and "next" in vars(v)


def is_tree_node(v):
    return hasattr(v, "__dict__") and "val" in vars(v) and "left" in vars(v) and "right" in vars(v)


# ---------------------------------------------------------------- values to JSON

def clean(text):
    """Memory addresses differ between runs and would look like differences."""
    return re.sub(r" at 0x[0-9A-Fa-f]+", "", text)


def _scalar(v, shorten=True):
    if v is None or isinstance(v, bool):
        return v
    if isinstance(v, int):
        return int(v) if v.bit_length() < 4096 else f"(a number of {v.bit_length()} bits)"
    if isinstance(v, float):
        return float(v) if math.isfinite(v) else str(float(v))
    if isinstance(v, str):
        return v if len(v) <= MAX_TEXT or not shorten else v[:MAX_TEXT] + f"… ({len(v)} characters)"
    raise TypeError


def _key(k):
    return k if isinstance(k, str) else clean(str(k))


def to_plain(v, output=False, depth=0, seen=()):
    """A JSON copy of v. Steps draw nodes as {val, next}; output turns them back into LeetCode's lists."""
    try:
        return _scalar(v, shorten=not output)
    except TypeError:
        pass
    if id(v) in seen:
        return "(repeats itself)"
    if depth >= MAX_DEPTH:
        return "…"
    seen = (*seen, id(v))
    # An output is compared with the expected answer, so it is never shortened here.
    limit = None if output else MAX_ITEMS

    def sub(x):
        return to_plain(x, output, depth + 1, seen)

    if isinstance(v, dict):
        pairs = list(v.items())[:limit]
        return {_key(k): sub(x) for k, x in pairs}
    if isinstance(v, (set, frozenset)):
        items = [sub(x) for x in v]
        return sorted(items, key=lambda x: (str(type(x)), x if isinstance(x, (int, float, str)) else str(x)))[:limit]
    if is_tree_node(v):
        return _tree_out(v) if output else _tree_step(v)
    if is_list_node(v):
        return _list_out(v) if output else _list_step(v)
    if isinstance(v, (list, tuple, range, bytes, bytearray)) or type(v).__name__ in ("deque", "array", "dict_keys", "dict_values", "dict_items"):
        items = list(v)
        out = [sub(x) for x in items[:limit]]
        if limit and len(items) > limit:
            out.append(f"… {len(items) - limit} more")
        return out
    fields = getattr(v, "__dict__", None)
    if isinstance(fields, dict) and type(v).__module__ == "solution":
        return {_key(k): sub(x) for k, x in list(fields.items())[:MAX_ITEMS]}
    return f"({type(v).__name__})"


def _list_out(node):
    out, seen = [], set()
    while node is not None:
        if id(node) in seen:
            raise ValueError("the returned linked list loops back to an earlier node, so it never ends")
        seen.add(id(node))
        out.append(to_plain(node.val, True))
        node = node.next
    return out


def _list_step(node):
    nodes, seen = [], set()
    while node is not None and id(node) not in seen and len(nodes) < MAX_NODES:
        seen.add(id(node))
        nodes.append(to_plain(node.val))
        node = node.next
    tail = None if node is None else {"val": "(back)" if id(node) in seen else "…", "next": None}
    for val in reversed(nodes):
        tail = {"val": val, "next": tail}
    return tail


def _tree_out(root):
    out, row = [], [root]
    for n in row:
        if len(out) > 100_000:  # one node may be shared by two branches, so only the size shows a loop
            raise ValueError("the returned tree is too large, or a node is its own descendant")
        if n is None:
            out.append(None)
        else:
            out.append(to_plain(n.val, True))
            row += [n.left, n.right]
    while out and out[-1] is None:
        out.pop()
    return out


def _tree_step(root):
    left_over = [MAX_NODES]

    def walk(n, depth):
        if n is None:
            return None
        left_over[0] -= 1
        if left_over[0] < 0 or depth > 60:
            return {"val": "…", "left": None, "right": None}
        return {"val": to_plain(n.val), "left": walk(n.left, depth + 1), "right": walk(n.right, depth + 1)}
    return walk(root, 0)


# ---------------------------------------------------------------- limits

def limit_memory():
    """Caps memory and forbids new processes, so a runaway solution cannot take the computer down."""
    if os.name != "nt":
        import resource
        resource.setrlimit(resource.RLIMIT_AS, (MEMORY_BYTES, MEMORY_BYTES))
        return
    import ctypes
    from ctypes import wintypes as w

    class Limits(ctypes.Structure):  # JOBOBJECT_EXTENDED_LIMIT_INFORMATION
        _fields_ = [("times", ctypes.c_int64 * 2), ("flags", w.DWORD), ("min_ws", ctypes.c_size_t),
                    ("max_ws", ctypes.c_size_t), ("processes", w.DWORD), ("affinity", ctypes.c_size_t),
                    ("priority", w.DWORD), ("scheduling", w.DWORD), ("io", ctypes.c_uint64 * 6),
                    ("process_memory", ctypes.c_size_t), ("job_memory", ctypes.c_size_t),
                    ("peak_process", ctypes.c_size_t), ("peak_job", ctypes.c_size_t)]

    k = ctypes.WinDLL("kernel32", use_last_error=True)
    k.CreateJobObjectW.restype = k.GetCurrentProcess.restype = w.HANDLE
    k.SetInformationJobObject.argtypes = [w.HANDLE, ctypes.c_int, ctypes.c_void_p, w.DWORD]
    k.AssignProcessToJobObject.argtypes = [w.HANDLE, w.HANDLE]
    limits = Limits(flags=0x100 | 0x8, processes=1, process_memory=MEMORY_BYTES)  # PROCESS_MEMORY, ACTIVE_PROCESS
    job = k.CreateJobObjectW(None, None)
    if not (job and k.SetInformationJobObject(job, 9, ctypes.byref(limits), ctypes.sizeof(limits))
            and k.AssignProcessToJobObject(job, k.GetCurrentProcess())):
        raise OSError("could not limit memory")


BLOCKED = ("open", "socket.", "subprocess.", "os.", "shutil.", "ctypes.", "winreg.", "_winapi.", "msvcrt.",
           "pty.", "signal.", "glob.", "tempfile.", "urllib.", "ftplib.", "http.", "smtplib.", "webbrowser.",
           "sqlite3.", "mmap.", "code.__new__", "sys._getframe", "gc.")


def guarded_builtins(stdout):
    """The builtins and imports a solution may use."""
    modules = {name: __import__(name, fromlist=["_"]) for name in ALLOWED}
    import _strptime  # noqa: F401  datetime loads it on first use, when files are already blocked
    fake_sys = types.ModuleType("sys")
    fake_sys.maxsize, fake_sys.float_info, fake_sys.getsizeof = sys.maxsize, sys.float_info, sys.getsizeof
    fake_sys.stdout, fake_sys.stdin, fake_sys.version_info = stdout, io.StringIO(""), sys.version_info
    fake_sys.getrecursionlimit = sys.getrecursionlimit
    fake_sys.setrecursionlimit = lambda n: sys.setrecursionlimit(min(n, 3000))
    modules["sys"] = fake_sys

    def import_(name, globals=None, locals=None, fromlist=(), level=0):
        if (globals or {}).get("__name__") != "solution":
            return builtins.__import__(name, globals, locals, fromlist, level)
        if level or name not in modules:
            raise ImportError(f"'{name}' is not available here. Solutions can use Python's standard "
                              "algorithm modules, such as collections, heapq and math.")
        return modules[name if fromlist else name.split(".")[0]]

    def refuse(what):
        def call(*_args, **_kwargs):
            raise PermissionError(f"{what}() is not available here.")
        return call

    allowed = dict(vars(builtins), __import__=import_)
    for name in ("open", "input", "breakpoint", "exit", "quit", "help", "exec", "eval", "compile"):
        allowed[name] = refuse(name)
    return allowed, modules


# ---------------------------------------------------------------- the run

# Names that lead from a solution to the code around it. Whoever builds them from pieces still gets through:
# see the note at the top of this file.
INTERNALS = {"f_back", "f_globals", "f_builtins", "f_locals", "tb_frame", "gi_frame", "cr_frame", "ag_frame",
             "__globals__", "__builtins__", "__closure__", "__code__", "__subclasses__", "__loader__", "__spec__"}


def refuse_internals(tree):
    for n in ast.walk(tree):
        name = n.attr if isinstance(n, ast.Attribute) else n.value if isinstance(n, ast.Constant) else None
        if isinstance(name, str) and name in INTERNALS:
            raise Unsupported(f"Code that uses Python's internals ({name}) cannot be run here.")


def lock_down():
    """For good: refuses files, the network and programs, and takes the system calls away."""
    def audit(event, _args, blocked=BLOCKED):
        if event.startswith(blocked):
            raise PermissionError("Files, the network and other programs are not available here.")

    def refused(*_args, **_kwargs):
        raise PermissionError("Files, the network and other programs are not available here.")
    # Allowed modules such as random hold a reference to os, and os.write could fake the reply.
    for module in (os, sys.modules[os.name]):
        for name, value in list(vars(module).items()):
            if isinstance(value, types.BuiltinFunctionType) and name != "fspath":
                setattr(module, name, refused)
    sys.addaudithook(audit)


_write, _exit = os.write, os._exit


class Run:
    def __init__(self, reply_to):
        self.reply_to = reply_to
        self.steps = []
        self.size = 0
        self.full = False  # no more steps are kept, but the solution still runs to its answer
        self.stdout = Stdout()
        self.lock = threading.Lock()
        self.done = False
        self.deadline = 0.0

    def finish(self, outcome, output=None, error=None):
        """Sends the reply and ends the process at once, so nothing the solution does later can change it."""
        with self.lock:
            if self.done:
                return
            self.done = True
            reply = {"outcome": outcome, "output": output, "stdout": clean(self.stdout.text()),
                     "error": clean(error) if error else None, "steps": list(self.steps)}
            data = json.dumps(reply, allow_nan=False, separators=(",", ":")).encode()
            if len(data) > MAX_REPLY_BYTES + 1_000_000:
                reply.update(outcome="EXCEPTION", output=None, error="The output is too large to show.", steps=[])
                data = json.dumps(reply).encode()
            while data:
                data = data[_write(self.reply_to, data):]
        _exit(0)

    def trace(self, frame, event, _arg):
        code = frame.f_code
        if code.co_filename != FILE or code.co_name.startswith("<"):
            return None
        if event != "exception":
            self.record(frame, event)
        return self.trace

    def record(self, frame, event):
        if time.monotonic() > self.deadline:
            self.finish("TIMED_OUT")
        if len(self.steps) >= MAX_STEPS or self.size > MAX_REPLY_BYTES:
            self.full = True
            sys.settrace(None)  # full speed from here; the timer still stops an endless loop
            return
        variables = {}
        for name, value in list(frame.f_locals.items()):
            if name in ("self", "cls") or name.startswith("__") or callable(value) or isinstance(value, types.ModuleType):
                continue
            try:
                variables[name] = to_plain(value)
            except Exception:  # half-built objects, for example inside __init__
                variables[name] = f"({type(value).__name__})"
        step = {"step": len(self.steps) + 1, "line": frame.f_lineno or 1, "event": event,
                "function": frame.f_code.co_name, "variables": variables}
        # ponytail: measuring by encoding each step twice; keep the encoded text if runs get slow
        self.size += len(json.dumps(step, allow_nan=False))
        self.steps.append(step)


class Stdout(io.TextIOBase):
    def __init__(self):
        self.parts, self.length = [], 0

    def writable(self):
        return True

    def write(self, text):
        if self.length < MAX_STDOUT:
            self.parts.append(text[:MAX_STDOUT - self.length])
            self.length += len(text)
        return len(text)

    def text(self):
        return "".join(self.parts)


def describe(e):
    """`ZeroDivisionError: division by zero (line 4)`, with the last line inside the student's code."""
    line, tb = None, e.__traceback__
    while tb:
        if tb.tb_frame.f_code.co_filename == FILE:
            line = tb.tb_lineno
        tb = tb.tb_next
    if isinstance(e, SyntaxError):
        line = e.lineno
        message = e.msg
    else:
        try:
            message = str(e)[:500]
        except Exception:
            message = ""
    if isinstance(e, MemoryError):
        message = "the code used too much memory"
    return type(e).__name__ + (f": {message}" if message else "") + (f" (line {line})" if line else "")


def choose(methods, input_text):
    if len(methods) == 1:
        return methods[0]
    # Several public methods: the named input can still say which one is meant.
    names = {m[1] for p in _split(tidy(input_text)) if (m := re.match(r"([A-Za-z_]\w*)\s*=(?!=)", p))}
    matching = [m for m in methods if names and names == set(m[1])]
    if len(matching) == 1:
        return matching[0]
    raise Unsupported("Class Solution has several methods. Start the names of helper methods with _ .")


def execute(run, code, input_text):
    try:
        tree = ast.parse(code, FILE)
        name, params, required, node = choose(find_methods(tree), input_text)
        args = parse_args(input_text, params, required)
        refuse_internals(tree)
        program = compile(tree, FILE, "exec", dont_inherit=True)
    except Unsupported as e:
        run.finish("UNSUPPORTED", error=str(e))
    except (SyntaxError, ValueError, RecursionError, MemoryError) as e:
        run.finish("EXCEPTION", error=describe(e))

    allowed, modules = guarded_builtins(run.stdout)
    space = {"__builtins__": allowed, "__name__": "solution", "ListNode": ListNode, "TreeNode": TreeNode}
    for m in ("collections", "heapq", "bisect", "math", "functools", "itertools", "string", "random", "re", "operator"):
        space[m] = modules[m]
    # LeetCode makes these names available without an import.
    for m in ("typing", "collections", "heapq", "bisect", "functools", "itertools", "math"):
        space.update({n: getattr(modules[m], n) for n in getattr(modules[m], "__all__", dir(modules[m]))
                      if not n.startswith("_") and n != "pow"})
    hints, returns = type_hints(node)

    sys.stdout = sys.stderr = run.stdout
    sys.setrecursionlimit(1500)
    limit_memory()
    lock_down()

    run.deadline = time.monotonic() + TIMEOUT_S
    # For time spent where no line is recorded, such as sum(range(10**12)).
    watch = threading.Timer(TIMEOUT_S + 0.5, run.finish, ("TIMED_OUT",))
    watch.daemon = True
    watch.start()
    try:
        exec(program, space)
        values = {p: _convert(v, hints.get(p, ""), lambda x: build_list(x, space["ListNode"]),
                              lambda x: build_tree(x, space["TreeNode"])) for p, v in args.items()}
        method = getattr(space["Solution"](), name) if "Solution" in space else space[name]
        first = next(iter(values.values()), None)
        before = to_plain(first, output=True)
        sys.settrace(run.trace)
        try:
            result = method(**values)
        finally:
            sys.settrace(None)
        # Some questions change their first argument in place. Without `-> None` to say so, an unchanged
        # argument means a forgotten return.
        if result is None and values and (returns.startswith("None")
                                          or not returns and to_plain(first, output=True) != before):
            result = first
        if result is None and re.search("ListNode|TreeNode", returns):
            output = []
        else:
            output = to_plain(result, output=True)
    except Unsupported as e:
        run.finish("UNSUPPORTED", error=str(e))
    except BaseException as e:  # SystemExit and KeyboardInterrupt too
        sys.settrace(None)
        run.finish("EXCEPTION", error=describe(e))
    run.finish("TRUNCATED" if run.full else "NORMAL", output=output)


def main():
    request = json.loads(sys.stdin.buffer.read())
    # The reply keeps its own copy of stdout; everything else written there goes nowhere.
    reply_to = os.dup(1)
    nowhere = os.open(os.devnull, os.O_RDWR)
    for fd in (0, 1, 2):
        os.dup2(nowhere, fd)
    if os.name == "nt":
        import msvcrt
        msvcrt.setmode(reply_to, os.O_BINARY)
    execute(Run(reply_to), request["code"], request["inputText"])


if __name__ == "__main__":
    main()

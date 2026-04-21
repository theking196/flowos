"""Python code execution with output capture and security restrictions."""

import sys
import io
import os
import json
import traceback


def run_python(code, workspace_path, timeout=30):
    """Execute Python code in restricted environment.

    Args:
        code: Python source code to execute
        workspace_path: Directory to run in
        timeout: Max execution time (enforced by Kotlin caller)

    Returns:
        JSON string with execution results
    """
    # Change to workspace
    old_cwd = os.getcwd()
    os.chdir(workspace_path)

    # Capture stdout/stderr
    old_stdout = sys.stdout
    old_stderr = sys.stderr
    sys.stdout = captured_output = io.StringIO()
    sys.stderr = captured_error = io.StringIO()

    try:
        # Restricted globals - limit builtins
        allowed_builtins = [
            'abs', 'all', 'any', 'ascii', 'bin', 'bool', 'bytearray',
            'bytes', 'callable', 'chr', 'classmethod', 'complex',
            'delattr', 'dict', 'dir', 'divmod', 'enumerate', 'filter',
            'float', 'format', 'frozenset', 'getattr', 'globals',
            'hasattr', 'hash', 'hex', 'id', 'input', 'int', 'isinstance',
            'issubclass', 'iter', 'len', 'list', 'locals', 'map', 'max',
            'memoryview', 'min', 'next', 'object', 'oct', 'open', 'ord',
            'pow', 'print', 'property', 'range', 'repr', 'reversed',
            'round', 'set', 'setattr', 'slice', 'sorted', 'staticmethod',
            'str', 'sum', 'super', 'tuple', 'type', 'vars', 'zip',
            '__import__', 'True', 'False', 'None', 'Exception',
            'ArithmeticError', 'AssertionError', 'AttributeError',
            'BlockingIOError', 'BrokenPipeError', 'BufferError',
            'BytesWarning', 'ChildProcessError', 'ConnectionAbortedError',
            'ConnectionError', 'ConnectionRefusedError', 'ConnectionResetError',
            'DeprecationWarning', 'EOFError', 'EnvironmentError',
            'FileExistsError', 'FileNotFoundError', 'FloatingPointError',
            'FutureWarning', 'GeneratorExit', 'IOError', 'ImportError',
            'ImportWarning', 'IndentationError', 'IndexError', 'InterruptedError',
            'IsADirectoryError', 'KeyError', 'KeyboardInterrupt', 'LookupError',
            'MemoryError', 'ModuleNotFoundError', 'NameError', 'NotADirectoryError',
            'NotImplementedError', 'OSError', 'OverflowError', 'PendingDeprecationWarning',
            'PermissionError', 'ProcessLookupError', 'RecursionError', 'ReferenceError',
            'ResourceWarning', 'RuntimeError', 'RuntimeWarning', 'StopAsyncIteration',
            'StopIteration', 'SyntaxError', 'SyntaxWarning', 'SystemError',
            'SystemExit', 'TabError', 'TimeoutError', 'TypeError', 'UnboundLocalError',
            'UnicodeDecodeError', 'UnicodeEncodeError', 'UnicodeError',
            'UnicodeTranslationError', 'UnicodeWarning', 'UserWarning',
            'ValueError', 'Warning', 'ZeroDivisionError'
        ]

        restricted_globals = {
            "__builtins__": {name: __builtins__[name] for name in allowed_builtins if name in __builtins__},
            "__name__": "__main__"
        }

        # Execute
        exec(code, restricted_globals)

        output = captured_output.getvalue()
        error = captured_error.getvalue()

        return json.dumps({
            "success": True,
            "output": output,
            "error": error,
            "truncated": len(output) > 10000
        })

    except Exception as e:
        return json.dumps({
            "success": False,
            "output": captured_output.getvalue(),
            "error": f"{type(e).__name__}: {str(e)}\n{traceback.format_exc()}",
            "truncated": False
        })
    finally:
        sys.stdout = old_stdout
        sys.stderr = old_stderr
        os.chdir(old_cwd)

"""Security helpers for Python sandbox."""

import ast


BLOCKED_IMPORTS = {
    'socket', 'subprocess', 'urllib.request', 'http.client',
    'ftplib', 'smtplib', 'telnetlib', 'ssl', 'ctypes', 'mmap',
    'multiprocessing', 'concurrent.futures', 'asyncio'
}


def check_imports(code):
    """Parse AST and check for blocked imports."""
    try:
        tree = ast.parse(code)
    except SyntaxError:
        return True, "Syntax error in code"

    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            for alias in node.names:
                root = alias.name.split('.')[0]
                if root in BLOCKED_IMPORTS:
                    return False, f"Blocked import: {alias.name}"
        elif isinstance(node, ast.ImportFrom):
            if node.module:
                root = node.module.split('.')[0]
                if root in BLOCKED_IMPORTS:
                    return False, f"Blocked import: {node.module}"
    return True, "OK"

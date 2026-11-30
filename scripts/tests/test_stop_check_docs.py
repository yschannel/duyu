"""scripts/hooks/stop_check_docs.py 的行为测试（只用标准库）：python -m unittest discover -s scripts/tests -v"""

import importlib.util
import io
import json
import subprocess
import unittest
from pathlib import Path

_PATH = Path(__file__).resolve().parents[1] / "hooks" / "stop_check_docs.py"
_SPEC = importlib.util.spec_from_file_location("stop_check_docs", _PATH)
assert _SPEC and _SPEC.loader
hook = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(hook)


def _result(code: int, out: str) -> subprocess.CompletedProcess:
    return subprocess.CompletedProcess(args=[], returncode=code, stdout=out, stderr="")


class StopCheckDocsTest(unittest.TestCase):
    def _run(self, payload: str, check_result: subprocess.CompletedProcess | None):
        calls: list[int] = []

        def fake_check() -> subprocess.CompletedProcess:
            calls.append(1)
            assert check_result is not None, "这个用例不应运行 check-docs"
            return check_result

        err = io.StringIO()
        code = hook.run(io.StringIO(payload), err, fake_check)
        return code, err.getvalue(), len(calls)

    def test_table(self) -> None:
        cases = [
            # (说明, stdin, check-docs 结果, 期望退出码, stderr 应含, 是否运行 check-docs)
            ("通过就放行", "{}", _result(0, "OK\n"), 0, "", 1),
            ("失败就拦下并回传错误", "{}", _result(1, "ERROR x 没有登记\n"), 2, "ERROR x 没有登记", 1),
            ("已经被拦过一次就放行，避免死循环", json.dumps({"stop_hook_active": True}), None, 0, "", 0),
            ("stdin 不是 JSON 也照常检查", "not json", _result(1, "ERROR y\n"), 2, "ERROR y", 1),
            ("stdin 为空也照常检查", "", _result(0, "OK\n"), 0, "", 1),
        ]
        for name, payload, result, want_code, want_err, want_calls in cases:
            with self.subTest(name):
                code, err, calls = self._run(payload, result)
                self.assertEqual(code, want_code)
                self.assertEqual(calls, want_calls)
                if want_err:
                    self.assertIn(want_err, err)
                    self.assertIn("check-docs", err)
                else:
                    self.assertEqual(err, "")


if __name__ == "__main__":
    unittest.main()

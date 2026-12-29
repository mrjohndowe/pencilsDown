import sys
import unittest
from unittest.mock import Mock, patch

from gradle_retry import run_attempt, run_with_retry


class GradleRetryTests(unittest.TestCase):
    def test_rate_limit_then_success(self):
        command = ["bash", "gradlew", "assembleRelease", "--console=plain"]
        sleep = Mock()
        with patch("gradle_retry.run_attempt", side_effect=[(1, True), (0, False)]) as build:
            self.assertEqual(0, run_with_retry(command, sleep=sleep))
        self.assertEqual(2, build.call_count)
        self.assertEqual([command, command], [call.args[0] for call in build.call_args_list])
        sleep.assert_called_once_with(30)

    def test_retry_exhaustion_fails_with_gradle_exit_code(self):
        sleep = Mock()
        with patch("gradle_retry.run_attempt", return_value=(7, True)) as build:
            self.assertEqual(7, run_with_retry(["gradle"], sleep=sleep))
        self.assertEqual(4, build.call_count)
        self.assertEqual([30, 60, 120], [call.args[0] for call in sleep.call_args_list])

    def test_real_compile_or_lint_failure_does_not_retry(self):
        sleep = Mock()
        with patch("gradle_retry.run_attempt", return_value=(1, False)) as build:
            self.assertEqual(1, run_with_retry(["gradle"], sleep=sleep))
        build.assert_called_once()
        sleep.assert_not_called()

    def test_success_never_retries_even_if_output_mentions_rate_limit(self):
        sleep = Mock()
        with patch("gradle_retry.run_attempt", return_value=(0, True)) as build:
            self.assertEqual(0, run_with_retry(["gradle"], sleep=sleep))
        build.assert_called_once()
        sleep.assert_not_called()

    def test_actual_http_429_output_is_detected(self):
        result = run_attempt([
            sys.executable,
            "-c",
            "import sys; print('Received status code 429 from server: Too Many Requests', file=sys.stderr); sys.exit(1)",
        ])
        self.assertEqual((1, True), result)

    def test_nontransient_error_output_is_not_retried(self):
        result = run_attempt([
            sys.executable,
            "-c",
            "import sys; print('lintVitalAnalyzeRelease FAILED: unresolved symbol', file=sys.stderr); sys.exit(1)",
        ])
        self.assertEqual((1, False), result)


if __name__ == "__main__":
    unittest.main()

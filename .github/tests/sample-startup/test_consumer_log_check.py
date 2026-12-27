"""Regression coverage for the log check of the starter consumer applications."""
import contextlib
import importlib.util
import io
from pathlib import Path
import sys
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[2] / "scripts/test-starter-consumer.py"
SPEC = importlib.util.spec_from_file_location("starter_consumer", SCRIPT)
CONSUMER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(CONSUMER)


class ConsumerLogCheckTest(unittest.TestCase):
    def probe(self, logged):
        application = f"print({logged!r}); print('PASS boot=4.2.0 mode=memory')"
        with tempfile.TemporaryDirectory() as directory, contextlib.redirect_stdout(io.StringIO()):
            CONSUMER.execute([sys.executable, "-c", application], Path(directory) / "jvm.log", "PASS boot=4.2.0 ")

    def test_accepts_failures_with_other_causes(self):
        for error in ("java.net.ConnectException: Connection refused",
                      "java.lang.UnsatisfiedLinkError: failed to load the required native library"):
            with self.subTest(error=error):
                self.probe(error)

    def test_rejects_missing_or_changed_classes(self):
        for error in ("java.lang.NoClassDefFoundError: org/fluxgate/redis/store/RedisTokenBucketStore",
                      "java.lang.TypeNotPresentException: Type org.fluxgate.redis.store.RedisTokenBucketStore not present",
                      "java.lang.EnumConstantNotPresentException: org.fluxgate.core.config.LimitScope.PER_IP",
                      "java.lang.NoSuchFieldError: PER_IP",
                      "java.lang.IllegalAccessError: class Application tried to access private method",
                      "java.lang.IncompatibleClassChangeError: Expected static method",
                      "java.lang.VerifyError: Bad type on operand stack"):
            with self.subTest(error=error), self.assertRaisesRegex(RuntimeError, "Linkage error"):
                self.probe(error)


if __name__ == "__main__":
    unittest.main()

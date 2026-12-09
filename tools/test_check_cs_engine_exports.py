import subprocess
import tempfile
import unittest
from pathlib import Path

from check_cs_engine_exports import PREFIX, dynamic_exports, expected_symbols


class ExportCheckTest(unittest.TestCase):
    def test_binding_extraction_requires_real_methods(self):
        binding = "\n".join(f"public static native void nativeCall{i}();" for i in range(10))
        symbols = expected_symbols(binding)
        self.assertIn(PREFIX + "nativeCall0", symbols)
        self.assertIn("ANativeActivity_onCreate", symbols)
        with self.assertRaises(ValueError):
            expected_symbols("public static native void nativeOnlyOne();")

    def test_only_defined_visible_dynamic_functions_count(self):
        # This creates a real ELF where the hidden symbol and a mere embedded
        # string would fool the previous grep-based binary inspection.
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp, "probe.c")
            lib = Path(tmp, "probe.so")
            src.write_text('''
                __attribute__((visibility("default"))) void exported(void) {}
                __attribute__((visibility("hidden"))) void hidden(void) {}
                __attribute__((visibility("default"))) const char *text = "fake_symbol";
            ''')
            subprocess.run(["cc", "-shared", "-fPIC", str(src), "-o", str(lib)], check=True)
            table = subprocess.check_output(["readelf", "--dyn-syms", "--wide", str(lib)], text=True)
            exports = dynamic_exports(table)
            self.assertIn("exported", exports)
            self.assertNotIn("hidden", exports)
            self.assertNotIn("fake_symbol", exports)
            self.assertNotIn("text", exports)  # data is not a function

    def test_undefined_import_is_not_an_export(self):
        text = "  9: 0000000000000000 0 FUNC GLOBAL DEFAULT UND imported\n"
        self.assertNotIn("imported", dynamic_exports(text))


if __name__ == "__main__":
    unittest.main()

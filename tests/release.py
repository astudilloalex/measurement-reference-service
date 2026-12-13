"""Exercise release safeguards without network access or a VPS."""
import unittest
from pathlib import Path


class ReleaseImage(unittest.TestCase):
    def test_native_release_builds_one_compatible_image_for_both_versions(self):
        script = Path("scripts/native.sh").read_text()
        self.assertIn("-Dquarkus.native.march=compatibility", script)
        self.assertIn("org.opencontainers.image.revision=", script)
        self.assertIn("for version in 18 19", script)
        self.assertIn('POSTGRES_VERSION=$version ./scripts/rollback.sh native "$image"', script)
        self.assertIn('docker tag "$2" "$name:$mode"', Path("scripts/rollback.sh").read_text())


if __name__ == "__main__":
    unittest.main()

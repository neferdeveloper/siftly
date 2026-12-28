"""Guard against restoring private media metadata via Android Auto Backup.

Run with Python 3: python tools/check_backup_rules.py
No Android device, Gradle or third-party packages are required.
"""

import pathlib
import re
import unittest
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[1]
SRC = ROOT / "app" / "src"
MAIN = SRC / "main"
ANDROID = "{http://schemas.android.com/apk/res/android}"
BACKUP_ATTRS = {
    ANDROID + "allowBackup": "true",
    ANDROID + "fullBackupContent": "@xml/backup_rules",
    ANDROID + "dataExtractionRules": "@xml/data_extraction_rules",
}
ALLOWED = {"domain": "sharedpref", "path": "appearance.xml"}


class PrivacyBackupTest(unittest.TestCase):
    def assert_only_appearance(self, node):
        self.assertIsNotNone(node)
        self.assertEqual(len(node), 1)
        self.assertEqual(node[0].tag, "include")
        self.assertEqual(node[0].attrib, ALLOWED)

    def test_manifest_and_overlays(self):
        manifest = MAIN / "AndroidManifest.xml"
        app = ET.parse(manifest).getroot().find("application")
        self.assertIsNotNone(app)
        for name, value in BACKUP_ATTRS.items():
            self.assertEqual(app.get(name), value)
        for variant in SRC.rglob("AndroidManifest.xml"):
            if variant == manifest:
                continue
            app = ET.parse(variant).getroot().find("application")
            if app is not None:
                for name, value in BACKUP_ATTRS.items():
                    # Overlays may omit the attribute, but must not weaken it.
                    self.assertIn(app.get(name), (None, value), str(variant))

    def test_all_backup_resource_variants(self):
        expected = {
            "backup_rules.xml": "full-backup-content",
            "data_extraction_rules.xml": "data-extraction-rules",
        }
        for filename, tag in expected.items():
            self.assertTrue((MAIN / "res" / "xml" / filename).is_file())
            for path in SRC.rglob(filename):
                root = ET.parse(path).getroot()
                self.assertEqual(root.tag, tag, str(path))
                if tag == "full-backup-content":
                    self.assert_only_appearance(root)
                else:
                    self.assertEqual(
                        [child.tag for child in root],
                        ["cloud-backup", "device-transfer"],
                    )
                    for section in root:
                        self.assert_only_appearance(section)

    def test_appearance_is_cosmetic(self):
        # The only included preference file must not grow media/tag entries.
        # The app currently writes exactly one non-sensitive boolean to it.
        source = MAIN / "java/com/swipedelete/app/SwipeDeleteApplication.kt"
        app = source.read_text(encoding="utf-8")
        self.assertRegex(app, r'getSharedPreferences\("appearance",\s*MODE_PRIVATE\)')
        self.assertEqual(
            re.findall(r'\.put(\w+)\(\s*"([^"]+)"', app),
            [("Boolean", "one_ui")],
        )
        for path in SRC.rglob("*.kt"):
            if path != source:
                self.assertNotRegex(
                    path.read_text(encoding="utf-8-sig"),
                    r'getSharedPreferences\(\s*"appearance"',
                    str(path),
                )


if __name__ == "__main__":
    unittest.main()

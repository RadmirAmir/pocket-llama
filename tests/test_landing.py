"""Check public download links without requiring network access or production artifacts."""

from pathlib import Path
import json
import re
import unittest
from xml.etree import ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
RELEASE = json.loads((ROOT / "distribution/release.json").read_bytes())
PROFILE = json.loads((ROOT / "distribution/play/profile.json").read_bytes())
VERSION = RELEASE["versionName"]
BASE = f"https://github.com/RadmirAmir/pocket-llama/releases/download/v{VERSION}/"
COMMUNITY = BASE + f"PocketLlama-{VERSION}-community-arm64.apk"
PLAY = BASE + f"PocketLlama-{PROFILE['versionName']}-play-arm64.apk"


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


class LandingTests(unittest.TestCase):
    def test_downloads_and_checksums(self):
        pages = ("README.md", "README-RU.md", f"docs/RELEASE-NOTES-{VERSION}.md",
                 "docs/GETTING-STARTED.md", "docs/GETTING-STARTED-RU.md")
        for page in pages:
            with self.subTest(page=page):
                urls = set(re.findall(r'https://github\.com/RadmirAmir/pocket-llama/releases/download/[^"\s)]+',
                                      read(page)))
                self.assertEqual({u for u in urls if u.endswith(".apk")}, {COMMUNITY, PLAY})
                self.assertIn(BASE + "SHA256SUMS.txt", urls)
                if "GETTING-STARTED" not in page:
                    self.assertIn(BASE + f"PocketLlama-{VERSION}-source.zip", urls)
                    self.assertIn(BASE + "TinyASR-source.zip", urls)
                    self.assertIn(BASE + f"PocketLlama-{VERSION}-search-source.zip", urls)

    def test_covers_and_qr_target(self):
        qr = "docs/media/download-4.svg"
        svg = ET.parse(ROOT / qr)
        self.assertEqual(svg.findtext("{*}desc"), COMMUNITY)
        for locale, page in (("en", "README.md"), ("ru", "README-RU.md")):
            with self.subTest(page=page):
                cover = f"docs/media/cover-{locale}.svg"
                title = ET.parse(ROOT / cover).findtext("{*}title")
                self.assertEqual(title, f"Pocket Llama {VERSION}")
                text = read(page)
                self.assertIn(cover, text)
                self.assertRegex(text, rf'<a href="{re.escape(COMMUNITY)}"><img [^>]*src="{re.escape(qr)}"')

    def test_community_upgrade_and_play_identity(self):
        for page in ("docs/GETTING-STARTED.md", "docs/GETTING-STARTED-RU.md"):
            for key in ("githubApplicationId", "applicationId"):
                self.assertIn(RELEASE[key], read(page))
        for page in ("README.md", "README-RU.md"):
            self.assertIn("releases/tag/v0.13.4-rc.1", read(page))


if __name__ == "__main__":
    unittest.main()

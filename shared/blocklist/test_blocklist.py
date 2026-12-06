import gzip
import tempfile
import unittest
from pathlib import Path

from build_blocklist import build, compact_domains, parse_domain_line


class BlocklistTests(unittest.TestCase):
    def test_parse_domain_formats(self):
        self.assertEqual(parse_domain_line("0.0.0.0 Example.COM # comment"), "example.com")
        self.assertEqual(parse_domain_line("127.0.0.1   sub.test.org"), "sub.test.org")
        self.assertEqual(parse_domain_line("*.wild.net"), "wild.net")
        self.assertEqual(parse_domain_line("  dns.google.  "), "dns.google")
        self.assertIsNone(parse_domain_line("# just a comment"))
        self.assertIsNone(parse_domain_line("127.0.0.1 localhost"))
        self.assertIsNone(parse_domain_line("0.0.0.0 0.0.0.0"))
        self.assertIsNone(parse_domain_line("not a valid domain"))

    def test_compact_domains_removes_subdomains(self):
        compacted = compact_domains([
            "cdn1.xvideos.com",
            "img.cdn1.xvideos.com",
            "xvideos.com",
            "unrelated.org",
            "sub.unrelated.org",
        ])
        self.assertEqual(compacted, ["unrelated.org", "xvideos.com"])

    def test_offline_build_produces_valid_gzip(self):
        here = Path(__file__).resolve().parent
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "domains.txt.gz"
            raw_count, compact_count = build(
                output_gz=out,
                local_files=[here / "doh-bypass-domains.txt", here / "extra-blocklist.txt"],
                include_remote=False,
            )
            self.assertGreater(compact_count, 20)
            self.assertGreaterEqual(raw_count, compact_count)
            with gzip.open(out, "rt", encoding="utf-8") as gz:
                lines = [line.strip() for line in gz if line.strip()]
            self.assertIn("dns.google", lines)
            self.assertIn("cloudflare-dns.com", lines)


if __name__ == "__main__":
    unittest.main()

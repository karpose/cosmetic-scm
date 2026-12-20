import runpy
import unittest
from pathlib import Path
from unittest.mock import Mock, patch, call

sync = runpy.run_path(str(Path(__file__).with_name("sync-next-pr.py")))["sync_next"]
MAIN = {"object": {"sha": "latest"}}
PR = dict(base=dict(ref="main", sha="old"), head=dict(ref="feature", sha="abc",
          repo=dict(full_name="karpose/cosmetic-scm")), merged=False,
          state="open", draft=False, mergeable=True)


class QueueTest(unittest.TestCase):
    def simulate(self, *responses, apply=True):
        self.api = Mock(side_effect=responses)
        with patch.dict(sync.__globals__, api=self.api):
            return sync([1, 2, 3], apply)

    def test_skip_merged_and_update_only_next(self):
        self.simulate(dict(PR, merged=True), PR, MAIN, dict(behind_by=2), MAIN, {})
        self.assertEqual(self.api.call_args_list, [
            call("pulls/1"), call("pulls/2"), call("git/ref/heads/main"),
            call("compare/latest...abc?per_page=1"), call("git/ref/heads/main"),
            call("pulls/2/update-branch", "-X", "PUT", "-f", "expected_head_sha=abc")])

    def test_preview(self):
        self.assertIn("落后", self.simulate(PR, MAIN, dict(behind_by=1), apply=False))

    def test_already_current(self):
        self.assertIn("无需同步", self.simulate(PR, MAIN, dict(behind_by=0)))

    def test_main_moved(self):
        with self.assertRaisesRegex(ValueError, "已变化"):
            self.simulate(PR, MAIN, dict(behind_by=1), dict(object=dict(sha="changed")))

    def test_unmergeable(self):
        for status in (False, None):
            with self.assertRaises(ValueError):
                self.simulate(dict(PR, mergeable=status), MAIN, dict(behind_by=1))

    def test_do_not_skip_blocked_pr(self):
        for change in (dict(draft=True), dict(state="closed"), dict(base=dict(ref="dev")),
                       dict(head=dict(repo=None))):
            with self.assertRaises(ValueError):
                self.simulate(dict(PR, **change))

    def test_all_merged(self):
        self.assertIn("全部合并", self.simulate(*[dict(PR, merged=True)] * 3))


if __name__ == "__main__":
    unittest.main()

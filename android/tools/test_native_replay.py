"""Check the replay accounting without a model, native index or Rime installation."""
import unittest

import native_replay as replay


def menu(keys, *words):
    return dict(input=keys, candidates=list(words), consumed=True, ms=1)


class ReplayTest(unittest.TestCase):
    def test_full_span_required(self):
        frame = menu("nihoa", "你", "你好", "你好")
        frame["spans"] = [2, 3, 5]
        self.assertEqual(3, replay.rank(frame, "你好"))
        frame["consumed"] = False
        self.assertEqual(0, replay.rank(frame, "你好"))

    def test_typo_repair_only_replaces_the_changed_suffix(self):
        case = replay.case("typo", "nihoa", "ni 你", "hao 好")
        frames = {"nihoa": menu("nihoa", "你"), "nihao": menu("nihao", "你好")}
        result = replay.evaluate(case, frames)
        self.assertEqual((0, 2, 0, True),
                         tuple(result[k] for k in ("rank", "backspaces", "extra_picks", "resolved")))

    def test_replay_does_not_credit_unresolved_words(self):
        case = replay.case("sentence", "nihao", "ni 你", "hao 好")
        frames = {"nihao": menu("nihao", "拟好"), "ni": menu("ni", "你"), "hao": menu("hao", "号")}
        failed = replay.evaluate(case, frames)
        self.assertFalse(failed["resolved"])
        self.assertIsNone(failed["extra_picks"])
        frames["hao"]["candidates"].append("好")
        fixed = replay.evaluate(case, frames)
        self.assertEqual(2, fixed["extra_picks"])
        self.assertEqual(5, fixed["backspaces"])
        self.assertEqual(0, replay.metrics([failed, fixed])["top16"])
        self.assertEqual(1, replay.metrics([failed, fixed])["unresolved"])

    def test_panel_is_aligned(self):
        self.assertEqual(24, len({case.raw for case in replay.PANEL}))
        for case in replay.PANEL:
            self.assertEqual(case.kind in {"word", "sentence"}, case.raw == case.full)
            self.assertTrue(case.target)
            self.assertTrue(all(key in replay.KEYS for key in (case.raw, case.full)))


if __name__ == "__main__":
    unittest.main()

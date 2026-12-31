"""Unit tests for tools/ci_run.py and tools/ci_config.json."""

import json
from pathlib import Path
import tempfile
import unittest
import zipfile

if __package__:
    from . import ci_run
else:
    import ci_run


def _write_json(path: Path, payload: dict) -> Path:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
    return path


def _valid_payload() -> dict:
    return {
        "schema_version": 1,
        "extra_python_checks": [],
        "gametests": {
            "enabled": True,
            "run_base": True,
            "run_flex": True,
            "summary_patterns": ["All .* required tests passed", "M65B1_"],
        },
        "cloud_client": {
            "recipe": "",
            "detail": "",
            "resolution": "1280x720x24",
            "post_check": [],
            "summary_patterns": ["STORM_", "M65B1_"],
        },
    }


class CiRunTests(unittest.TestCase):
    def test_repo_default_config_is_valid(self) -> None:
        cfg = ci_run.load_config(ci_run.DEFAULT_CONFIG, root=ci_run.ROOT)
        self.assertEqual(cfg["schema_version"], 1)
        self.assertTrue(cfg["gametests"]["enabled"])
        self.assertTrue(cfg["gametests"]["run_base"])
        self.assertTrue(cfg["gametests"]["run_flex"])
        self.assertIsInstance(cfg["cloud_client"]["recipe"], str)
        cfg_default = ci_run.load_config(
            ci_run.DEFAULT_CONFIG,
            root=ci_run.ROOT,
            override_game_tests="config",
            override_detail="config",
        )
        self.assertTrue(cfg_default["gametests"]["enabled"])
        self.assertEqual(cfg_default["cloud_client"]["detail"], "")

    def test_valid_overrides_and_github_outputs(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "tools" / "recipes").mkdir(parents=True)
            (root / "tools" / "recipes" / "demo.txt").write_text("quit\n", encoding="utf-8")
            (root / "tools" / "check_demo.py").write_text("print('ok')\n", encoding="utf-8")

            payload = _valid_payload()
            payload["extra_python_checks"] = [["tools/check_demo.py", "--strict"]]
            payload["cloud_client"]["post_check"] = [
                "tools/check_demo.py",
                "{log}",
                "{shots}",
            ]
            cfg_path = _write_json(root / "tools" / "ci_config.json", payload)

            cfg = ci_run.load_config(
                cfg_path,
                root=root,
                override_game_tests="false",
                override_recipe="tools/recipes/demo.txt",
                override_detail="EXACT",
            )
            self.assertFalse(cfg["gametests"]["enabled"])
            self.assertEqual(cfg["cloud_client"]["recipe"], "tools/recipes/demo.txt")
            self.assertEqual(cfg["cloud_client"]["detail"], "EXACT")

            out_file = root / "gh_out.txt"
            ci_run.write_github_outputs(cfg, out_file)
            rendered = out_file.read_text(encoding="utf-8")
            self.assertIn("gametests_enabled=false\n", rendered)
            self.assertIn("client_enabled=true\n", rendered)
            self.assertIn("client_recipe=tools/recipes/demo.txt\n", rendered)
            self.assertIn("client_detail=EXACT\n", rendered)

    def test_rejects_unknown_keys_and_path_traversal(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "tools" / "recipes").mkdir(parents=True)
            (root / "tools" / "recipes" / "ok.txt").write_text("quit\n", encoding="utf-8")

            bad_top = _valid_payload()
            bad_top["rogue"] = 1
            p1 = _write_json(root / "bad_top.json", bad_top)
            with self.assertRaises(ci_run.ConfigError):
                ci_run.load_config(p1, root=root)

            bad_traversal = _valid_payload()
            bad_traversal["cloud_client"]["recipe"] = "tools/recipes/../ci_config.json"
            p2 = _write_json(root / "bad_trav.json", bad_traversal)
            with self.assertRaises(ci_run.ConfigError):
                ci_run.load_config(p2, root=root)

            bad_extra = _valid_payload()
            bad_extra["extra_python_checks"] = [["/usr/bin/env", "sh"]]
            p3 = _write_json(root / "bad_extra.json", bad_extra)
            with self.assertRaises(ci_run.ConfigError):
                ci_run.load_config(p3, root=root)

    def test_rejects_bad_detail_resolution_regex_and_missing_recipe(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)

            bad_detail = _valid_payload()
            bad_detail["cloud_client"]["detail"] = "ULTRA"
            p1 = _write_json(root / "bad_detail.json", bad_detail)
            with self.assertRaises(ci_run.ConfigError):
                ci_run.load_config(p1, root=root)

            bad_res = _valid_payload()
            bad_res["cloud_client"]["resolution"] = "1280x720x24; id"
            p2 = _write_json(root / "bad_res.json", bad_res)
            with self.assertRaises(ci_run.ConfigError):
                ci_run.load_config(p2, root=root)

            bad_regex = _valid_payload()
            bad_regex["gametests"]["summary_patterns"] = ["[unclosed"]
            p3 = _write_json(root / "bad_regex.json", bad_regex)
            with self.assertRaises(ci_run.ConfigError):
                ci_run.load_config(p3, root=root)

            missing_recipe = _valid_payload()
            missing_recipe["cloud_client"]["recipe"] = "tools/recipes/does-not-exist.txt"
            p4 = _write_json(root / "missing_recipe.json", missing_recipe)
            with self.assertRaises(ci_run.ConfigError):
                ci_run.load_config(p4, root=root)

    def test_jar_leak_detection_positive_and_negative(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            clean_jar = root / "clean.jar"
            with zipfile.ZipFile(clean_jar, "w") as zf:
                zf.writestr("io/github/resetsai/witherstorm/flex/StormFloor.class", b"ok")
            self.assertEqual(ci_run.check_jar_leaks(clean_jar), [])

            dirty_jar = root / "dirty.jar"
            with zipfile.ZipFile(dirty_jar, "w") as zf:
                zf.writestr("io/github/resetsai/witherstorm/mixin/NoGrabMixin.class", b"bad")
                zf.writestr("io/github/resetsai/witherstorm/showcase/Director.class", b"bad")
            leaks = ci_run.check_jar_leaks(dirty_jar)
            self.assertEqual(len(leaks), 2)

    def test_summary_formatting_for_client_and_failure_tail(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            log = Path(tmp) / "client.log"
            log.write_text(
                "info boot\nM65B1_ARMROOT_LEASE owner=0\nERROR boom line\n",
                encoding="utf-8",
            )
            md = ci_run.build_summary(
                kind="client",
                status="failure",
                run_url="https://example.invalid/run/1",
                sha="abcdef1234567",
                run_number="99",
                patterns=["M65B1_"],
                log_paths=[log],
                recipe="tools/recipes/demo.txt",
                detail="EXACT",
            )
            self.assertIn("Xvfb + Mesa llvmpipe", md)
            self.assertIn("不替代 RTX 4070", md)
            self.assertIn("M65B1_ARMROOT_LEASE owner=0", md)
            self.assertIn("--- FAILURE TAIL ---", md)
            self.assertIn("ERROR boom line", md)

            gt_log = Path(tmp) / "flex-gt.log"
            gt_log.write_text(
                "boot\n[Server thread/ERROR] [minecraft/LogTestReporter]: foo failed at 1, 2, 3! boom\n"
                + "\n".join(f"pad {i}" for i in range(60)) + "\n",
                encoding="utf-8",
            )
            gt_md = ci_run.build_summary(
                kind="gametest",
                status="failure",
                run_url="https://example.invalid/run/2",
                sha="1234567890",
                run_number="100",
                patterns=["All .* required tests passed"],
                log_paths=[gt_log],
            )
            self.assertIn("foo failed at 1, 2, 3! boom", gt_md)


    def test_sticky_comment_marker_and_lookup(self) -> None:
        self.assertEqual(
            ci_run.sticky_marker("gametest"),
            "<!-- witherstorm-ci-summary:gametest -->",
        )
        with tempfile.TemporaryDirectory() as tmp:
            md = ci_run.build_summary(
                kind="build",
                status="success",
                run_url="https://example.invalid/run/3",
                sha="abcdef1234567",
                run_number="101",
                patterns=["SVOL_BIND_OK"],
                log_paths=[Path(tmp) / "missing.log"],
            )
            self.assertTrue(md.startswith("<!-- witherstorm-ci-summary:build -->\n"))

        comments = [
            {"id": 10, "user": {"login": "resetsai"}, "body": "<!-- witherstorm-ci-summary:gametest --> spoof"},
            {"id": 11, "user": {"login": "github-actions[bot]"}, "body": "<!-- witherstorm-ci-summary:build --> old"},
            {"id": 12, "user": {"login": "github-actions[bot]"}, "body": "<!-- witherstorm-ci-summary:gametest --> first"},
            {"id": 15, "user": {"login": "github-actions[bot]"}, "body": "<!-- witherstorm-ci-summary:gametest --> latest"},
        ]
        self.assertEqual(ci_run.find_sticky_comment_id(comments, "gametest"), 15)
        self.assertEqual(ci_run.find_sticky_comment_id(comments, "build"), 11)
        self.assertIsNone(ci_run.find_sticky_comment_id(comments, "client"))


    def test_mid_log_stack_trace_and_comment_length_cap(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            log = Path(tmp) / "mid-crash.log"
            lines = [
                "boot line",
                "java.lang.IllegalStateException: arm lease broken",
                "\tat io.github.resetsai.witherstorm.flex.StormLease.tick(StormLease.java:42)",
                "Caused by: java.lang.NullPointerException: missing rig",
                "\tat io.github.resetsai.witherstorm.flex.StormRig.pose(StormRig.java:99)",
                "/repo/src/flex/java/Foo.java:18: error: cannot find symbol",
                "  symbol:   variable missingVar",
                "  location: class Foo",
            ] + [f"trailing shutdown line {i}" for i in range(180)]
            log.write_text("\n".join(lines) + "\n", encoding="utf-8")

            md = ci_run.build_summary(
                kind="gametest",
                status="failure",
                run_url="https://example.invalid/run/4",
                sha="deadbeef1234",
                run_number="102",
                patterns=["All .* required tests passed"],
                log_paths=[log],
            )
            self.assertIn("--- FAILURE DIAGNOSTICS ---", md)
            self.assertIn("IllegalStateException: arm lease broken", md)
            self.assertIn("StormLease.java:42", md)
            self.assertIn("Caused by: java.lang.NullPointerException: missing rig", md)
            self.assertIn("cannot find symbol", md)
            self.assertIn("trailing shutdown line 179", md)

            capped = ci_run.build_summary(
                kind="build",
                status="failure",
                run_url="https://example.invalid/run/5",
                sha="deadbeef1234",
                run_number="103",
                patterns=["trailing"],
                log_paths=[log],
                max_chars=600,
            )
            self.assertLessEqual(len(capped), 600)
            self.assertTrue(capped.endswith("```\n"))


if __name__ == "__main__":
    unittest.main()

"""Declarative cloud CI runner and validator driven by tools/ci_config.json.

Keeps .github/workflows/build.yml as a thin, stable launcher shell so future
sessions without GitHub `workflow` scope can adjust offline checks, GameTest
switches, headless Xvfb+Mesa client recipes, and PR summary telemetry purely
via normal repository files.
"""

from __future__ import annotations

import argparse
import glob
import json
from pathlib import Path
import re
import subprocess
import sys
import zipfile


ROOT = Path(__file__).resolve().parent.parent
DEFAULT_CONFIG = ROOT / "tools" / "ci_config.json"

ALLOWED_TOP_KEYS = {
    "schema_version",
    "extra_python_checks",
    "gametests",
    "cloud_client",
}
ALLOWED_GAMETEST_KEYS = {"enabled", "run_base", "run_flex", "summary_patterns"}
ALLOWED_CLIENT_KEYS = {
    "recipe",
    "detail",
    "resolution",
    "post_check",
    "summary_patterns",
}
ALLOWED_DETAILS = {"", "OVERVIEW", "STANDARD", "FINE", "EXACT"}
RESOLUTION_RE = re.compile(r"^\d{3,4}x\d{3,4}x(16|24)$")
LEAK_RE = re.compile(r"NoGrabMixin|WindowNoFocusMixin|showcase")

BASE_OFFLINE_COMMANDS: list[list[str]] = [
    ["tools/bind_storm.py"],
    ["tools/check_flex_grid.py"],
    ["tools/check_flexible_room.py"],
    ["-m", "unittest", "discover", "-s", "tools", "-p", "test_*.py"],
    ["tools/verify_flex.py", "--pair"],
    [
        "tools/check_m65b1_walkthrough.py",
        "--negatives",
        "docs/archive/logs/flex-m65b1-walkthrough-results.txt",
    ],
    [
        "tools/check_storm_escape.py",
        "--negatives",
        "docs/archive/logs/flex-draft-escape-results.txt",
        "docs/archive/logs/flex-draft-escape-controls-results.txt",
    ],
    [
        "tools/check_storm_pull.py",
        "--negatives",
        "docs/archive/logs/flex-patrol-pull-results.txt",
        "docs/archive/logs/flex-patrol-pull-controls-results.txt",
    ],
    [
        "tools/check_storm_engage.py",
        "--negatives",
        "docs/archive/logs/flex-patrol-engage-results.txt",
        "docs/archive/logs/flex-patrol-engage-early-results.txt",
        "--sides",
        "docs/archive/logs/flex-patrol-sides-results.txt",
        "--escaped",
        "docs/archive/logs/flex-patrol-escape-results.txt",
        "--order",
        "docs/archive/logs/flex-patrol-order-before-results.txt",
        "docs/archive/logs/flex-patrol-order-results.txt",
    ],
    [
        "tools/check_storm_lead.py",
        "--negatives",
        "docs/archive/logs/flex-patrol-lead-before-results.txt",
        "docs/archive/logs/flex-patrol-lead-results.txt",
    ],
    ["tools/check_height_probe.py", "docs/archive/logs/flex-height-results.txt"],
    ["tools/check_flex_column.py", "docs/archive/logs/flex-column-results.txt"],
    ["tools/check_flex_column.py", "--stream", "docs/archive/logs/flex-column-stream-results.txt"],
    ["tools/check_flex_column_watch.py", "docs/archive/logs/flex-column-watch-results.txt"],
    [
        "tools/check_flex_column.py",
        "--stream",
        "docs/archive/logs/flex-column-stream-watch-results.txt",
    ],
    ["tools/check_flex_shaft.py", "docs/archive/logs/flex-shafts-results.txt"],
    ["tools/check_flex_gate.py", "docs/archive/logs/flex-gate-client-results.txt"],
    ["tools/check_flex_stall.py", "docs/archive/logs/flex-stall-results.txt"],
    [
        "tools/check_flex_perf.py",
        "docs/archive/logs/flex-tail-arm-results.txt",
        "--players",
        "1",
        "--require-controls",
        "5",
        "--table",
    ],
    [
        "tools/check_flex_perf.py",
        "docs/archive/logs/flex-tail-room-results.txt",
        "--players",
        "2",
        "--require-controls",
        "3",
        "--table",
    ],
    [
        "tools/check_flex_perf.py",
        "docs/archive/logs/flex-perf-room-results.txt",
        "--require-controls",
        "0",
        "3",
        "--table",
    ],
    [
        "tools/check_flex_perf.py",
        "docs/archive/logs/flex-perf-arm-results.txt",
        "--require-controls",
        "3",
        "5",
        "9",
        "--wave",
        "--table",
    ],
]

POST_BUILD_COMMANDS: list[list[str]] = [
    ["tools/check_storm_light.py"],
    ["tools/check_storm_aim.py"],
    [
        "tools/check_shot_uv.py",
        "docs/archive/logs/flex-shot-uv-makeup-results.txt",
        "--negatives",
        "--makeup",
    ],
    ["tools/check_shot_uv.py", "docs/archive/logs/flex-shot-uv-stock-results.txt", "--negatives"],
    [
        "tools/check_shot_uv.py",
        "docs/archive/logs/flex-shot-pair-results.txt",
        "--paired",
        "--negatives",
    ],
    [
        "tools/check_shot_uv.py",
        "docs/archive/logs/flex-shot-iris-results.txt",
        "--cover",
        "--makeup",
        "--negatives",
    ],
]


class ConfigError(ValueError):
    """Raised when tools/ci_config.json or override arguments fail validation."""


def _require_bool(value: object, field: str) -> bool:
    if not isinstance(value, bool):
        raise ConfigError(f"配置项 {field} 必须是布尔值，收到 {type(value).__name__}")
    return value


def _require_rel_path(
    raw: object,
    field: str,
    prefix: str,
    suffix: str,
    root: Path,
    *,
    allow_empty: bool = False,
) -> str:
    if not isinstance(raw, str):
        raise ConfigError(f"配置项 {field} 必须是字符串")
    if raw == "":
        if allow_empty:
            return ""
        raise ConfigError(f"配置项 {field} 不能为空")
    if "\\" in raw or raw.startswith("/") or ".." in Path(raw).parts:
        raise ConfigError(f"配置项 {field} 禁止绝对路径或目录穿越：{raw}")
    if not raw.startswith(prefix) or not raw.endswith(suffix):
        raise ConfigError(f"配置项 {field} 必须位于 {prefix} 且以 {suffix} 结尾：{raw}")
    target = (root / raw).resolve()
    try:
        target.relative_to(root.resolve())
    except ValueError as exc:
        raise ConfigError(f"配置项 {field} 超出仓库目录边界：{raw}") from exc
    if not target.is_file():
        raise ConfigError(f"配置项 {field} 指向的文件不存在：{raw}")
    return raw


def _require_patterns(raw: object, field: str) -> list[str]:
    if not isinstance(raw, list) or not all(isinstance(x, str) and x for x in raw):
        raise ConfigError(f"配置项 {field} 必须是非空字符串数组")
    for pattern in raw:
        try:
            re.compile(pattern)
        except re.error as exc:
            raise ConfigError(f"配置项 {field} 包含非法正则 {pattern!r}：{exc}") from exc
    return list(raw)


def _require_python_command(raw: object, field: str, root: Path) -> list[str]:
    if not isinstance(raw, list) or not raw or not all(isinstance(x, str) for x in raw):
        raise ConfigError(f"配置项 {field} 必须是非空字符串数组 [script, ...args]")
    script = _require_rel_path(raw[0], f"{field}[0]", "tools/", ".py", root)
    return [script, *raw[1:]]


def load_config(
    config_path: Path = DEFAULT_CONFIG,
    *,
    root: Path = ROOT,
    override_game_tests: str | None = None,
    override_recipe: str | None = None,
    override_detail: str | None = None,
) -> dict:
    if not config_path.is_file():
        raise ConfigError(f"缺少云构建配置文件：{config_path}")
    try:
        data = json.loads(config_path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        raise ConfigError(f"配置文件 JSON 语法错误：{exc}") from exc
    if not isinstance(data, dict):
        raise ConfigError("配置根节点必须是 JSON 对象")

    extra_keys = set(data) - ALLOWED_TOP_KEYS
    if extra_keys:
        raise ConfigError(f"配置包含未声明顶层字段：{sorted(extra_keys)}")
    if data.get("schema_version") != 1:
        raise ConfigError(f"不支持的 schema_version：{data.get('schema_version')!r}")

    extra_checks_raw = data.get("extra_python_checks", [])
    if not isinstance(extra_checks_raw, list):
        raise ConfigError("配置项 extra_python_checks 必须是数组")
    extra_checks = [
        _require_python_command(item, f"extra_python_checks[{idx}]", root)
        for idx, item in enumerate(extra_checks_raw)
    ]

    gt_raw = data.get("gametests")
    if not isinstance(gt_raw, dict):
        raise ConfigError("配置项 gametests 必须是对象")
    gt_extra = set(gt_raw) - ALLOWED_GAMETEST_KEYS
    if gt_extra:
        raise ConfigError(f"配置项 gametests 包含未知字段：{sorted(gt_extra)}")
    gt_enabled = _require_bool(gt_raw.get("enabled"), "gametests.enabled")
    gt_base = _require_bool(gt_raw.get("run_base"), "gametests.run_base")
    gt_flex = _require_bool(gt_raw.get("run_flex"), "gametests.run_flex")
    gt_patterns = _require_patterns(
        gt_raw.get("summary_patterns"), "gametests.summary_patterns"
    )

    if override_game_tests is not None and override_game_tests.strip() not in {"", "config"}:
        lowered = override_game_tests.strip().lower()
        if lowered not in {"true", "false"}:
            raise ConfigError(f"override_game_tests 必须是 true/false：{override_game_tests}")
        gt_enabled = lowered == "true"

    cc_raw = data.get("cloud_client")
    if not isinstance(cc_raw, dict):
        raise ConfigError("配置项 cloud_client 必须是对象")
    cc_extra = set(cc_raw) - ALLOWED_CLIENT_KEYS
    if cc_extra:
        raise ConfigError(f"配置项 cloud_client 包含未知字段：{sorted(cc_extra)}")

    recipe_input = cc_raw.get("recipe", "")
    if override_recipe is not None and override_recipe != "":
        recipe_input = override_recipe.strip()
    recipe = _require_rel_path(
        recipe_input,
        "cloud_client.recipe",
        "tools/recipes/",
        ".txt",
        root,
        allow_empty=True,
    )

    detail_input = cc_raw.get("detail", "")
    if override_detail is not None and override_detail.strip() not in {"", "config"}:
        detail_input = override_detail.strip()
    if not isinstance(detail_input, str) or detail_input not in ALLOWED_DETAILS:
        raise ConfigError(
            f"配置项 cloud_client.detail 仅允许 {sorted(ALLOWED_DETAILS)}，收到 {detail_input!r}"
        )

    resolution = cc_raw.get("resolution", "1280x720x24")
    if not isinstance(resolution, str) or not RESOLUTION_RE.match(resolution):
        raise ConfigError(
            f"配置项 cloud_client.resolution 格式非法（应如 1280x720x24）：{resolution!r}"
        )

    post_check_raw = cc_raw.get("post_check", [])
    if post_check_raw == []:
        post_check: list[str] = []
    else:
        post_check = _require_python_command(
            post_check_raw, "cloud_client.post_check", root
        )

    cc_patterns = _require_patterns(
        cc_raw.get("summary_patterns"), "cloud_client.summary_patterns"
    )

    return {
        "schema_version": 1,
        "extra_python_checks": extra_checks,
        "gametests": {
            "enabled": gt_enabled,
            "run_base": gt_base,
            "run_flex": gt_flex,
            "summary_patterns": gt_patterns,
        },
        "cloud_client": {
            "recipe": recipe,
            "detail": detail_input,
            "resolution": resolution,
            "post_check": post_check,
            "summary_patterns": cc_patterns,
        },
    }


def write_github_outputs(cfg: dict, output_path: Path) -> None:
    gt = cfg["gametests"]
    cc = cfg["cloud_client"]
    lines = [
        f"gametests_enabled={'true' if gt['enabled'] else 'false'}",
        f"run_base={'true' if gt['run_base'] else 'false'}",
        f"run_flex={'true' if gt['run_flex'] else 'false'}",
        f"client_enabled={'true' if bool(cc['recipe']) else 'false'}",
        f"client_recipe={cc['recipe']}",
        f"client_detail={cc['detail']}",
        f"client_resolution={cc['resolution']}",
    ]
    with output_path.open("a", encoding="utf-8") as fh:
        for line in lines:
            fh.write(line + "\n")


def check_jar_leaks(jar_path: Path) -> list[str]:
    if not jar_path.is_file():
        raise ConfigError(f"未找到待检发布 JAR：{jar_path}")
    with zipfile.ZipFile(jar_path, "r") as zf:
        leaks = [name for name in zf.namelist() if LEAK_RE.search(name)]
    return leaks


def _run_python(args: list[str], cwd: Path = ROOT) -> None:
    cmd = [sys.executable, "-B", *args]
    print("+", " ".join(cmd), flush=True)
    subprocess.run(cmd, cwd=cwd, check=True)


def run_offline(cfg: dict, root: Path = ROOT) -> None:
    for args in BASE_OFFLINE_COMMANDS:
        _run_python(args, cwd=root)
    for args in cfg["extra_python_checks"]:
        _run_python(args, cwd=root)


def run_post_build(jar_glob: str = "build/flex/libs/witherstorm-*.jar", root: Path = ROOT) -> None:
    matches = sorted(Path(p) for p in glob.glob(str(root / jar_glob)))
    if not matches:
        raise ConfigError(f"未找到 Flex 发布包：{jar_glob}")
    for jar_path in matches:
        _run_python(["tools/verify_flex.py", "--jar", str(jar_path)], cwd=root)
        leaks = check_jar_leaks(jar_path)
        print(f"LEAK_COUNT={len(leaks)} ({jar_path.name})", flush=True)
        if leaks:
            raise ConfigError(
                f"发布包 {jar_path.name} 泄漏开发/展示类（{len(leaks)} 项）：{leaks[:5]}"
            )
    for args in POST_BUILD_COMMANDS:
        _run_python(args, cwd=root)


def run_post_client(cfg: dict, log_path: Path, shots_dir: Path, root: Path = ROOT) -> None:
    post_check = cfg["cloud_client"]["post_check"]
    if not post_check:
        return
    substituted = [
        arg.replace("{log}", str(log_path)).replace("{shots}", str(shots_dir))
        for arg in post_check
    ]
    _run_python(substituted, cwd=root)


def sticky_marker(kind: str) -> str:
    return f"<!-- witherstorm-ci-summary:{kind} -->"


def find_sticky_comment_id(comments: list[dict], kind: str) -> int | None:
    marker = sticky_marker(kind)
    matched_id: int | None = None
    for item in comments:
        if not isinstance(item, dict):
            continue
        user = item.get("user") or {}
        login = user.get("login", "") if isinstance(user, dict) else ""
        body = item.get("body") or ""
        if not isinstance(body, str) or marker not in body:
            continue
        if login and login not in ("github-actions[bot]", "github-actions"):
            continue
        cid = item.get("id")
        if isinstance(cid, int):
            matched_id = cid
    return matched_id


def publish_pr_comment(repo: str, pr_number: str, kind: str, body_file: Path) -> str:
    if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repo):
        raise ConfigError(f"非法仓库名：{repo}")
    if not re.fullmatch(r"\d+", pr_number):
        raise ConfigError(f"非法 PR 编号：{pr_number}")
    if not body_file.is_file():
        raise ConfigError(f"评论正文文件不存在：{body_file}")

    proc = subprocess.run(
        ["gh", "api", f"repos/{repo}/issues/{pr_number}/comments?per_page=100"],
        check=True,
        capture_output=True,
        text=True,
    )
    comments = json.loads(proc.stdout or "[]")
    comment_id = find_sticky_comment_id(comments, kind) if isinstance(comments, list) else None
    if comment_id is not None:
        subprocess.run(
            [
                "gh",
                "api",
                "--method",
                "PATCH",
                f"repos/{repo}/issues/comments/{comment_id}",
                "-F",
                f"body=@{body_file}",
            ],
            check=True,
            stdout=subprocess.DEVNULL,
        )
        return f"updated:{comment_id}"
    subprocess.run(
        [
            "gh",
            "api",
            "--method",
            "POST",
            f"repos/{repo}/issues/{pr_number}/comments",
            "-F",
            f"body=@{body_file}",
        ],
        check=True,
        stdout=subprocess.DEVNULL,
    )
    return "created"


FAILURE_TRIGGER_RE = re.compile(
    r"(?:LogTestReporter|required tests failed|failed at |CI_CONFIG_ERROR|"
    r"\.java:\d+: error:|Caused by:|\b[A-Za-z0-9_$]+(?:Exception|Error)\b:)"
)
STACK_CONT_RE = re.compile(r"^(?:\s+at |\s+\.\.\. \d+ more|Caused by:|\s+\^|\s*symbol:|\s*location:)")


def extract_failure_blocks(
    lines: list[str],
    *,
    max_lines: int = 120,
    context_after: int = 8,
) -> list[str]:
    selected: list[str] = []
    seen_idx: set[int] = set()
    i = 0
    n = len(lines)
    while i < n and len(selected) < max_lines:
        if FAILURE_TRIGGER_RE.search(lines[i]):
            start = max(0, i - 1)
            end = min(n, i + 1 + context_after)
            j = i + 1
            while j < n and (j < end or STACK_CONT_RE.match(lines[j])):
                if STACK_CONT_RE.match(lines[j]):
                    end = max(end, j + 2)
                j += 1
                if j - start >= 35:
                    break
            for k in range(start, min(n, j)):
                if k not in seen_idx:
                    seen_idx.add(k)
                    selected.append(lines[k])
                    if len(selected) >= max_lines:
                        break
            i = max(i + 1, j)
        else:
            i += 1
    return selected


def build_summary(
    *,
    kind: str,
    status: str,
    run_url: str,
    sha: str,
    run_number: str,
    patterns: list[str],
    log_paths: list[Path],
    recipe: str = "",
    detail: str = "",
    max_matches: int = 60,
    failure_tail: int = 50,
    max_chars: int = 60000,
) -> str:
    eff_patterns = list(patterns)
    if status != "success":
        eff_patterns.extend(["LogTestReporter", "required tests failed", "failed at ", "AssertionError", "CI_CONFIG_ERROR"])
    combined_re = re.compile("|".join(f"(?:{p})" for p in eff_patterns)) if eff_patterns else None
    matched: list[str] = []
    failure_blocks: list[str] = []
    tail_lines: list[str] = []

    for path in log_paths:
        if not path.is_file():
            continue
        lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
        if lines:
            tail_lines = lines[-failure_tail:]
        if combined_re is not None:
            for line in lines:
                if combined_re.search(line):
                    matched.append(line)
        if status != "success" and lines:
            failure_blocks.extend(extract_failure_blocks(lines, max_lines=120))

    if len(matched) > max_matches:
        matched = matched[-max_matches:]
    if len(failure_blocks) > 120:
        failure_blocks = failure_blocks[:120]

    short_sha = sha[:7] if sha else "unknown"
    if kind == "client":
        title = f"### Cloud Client 摘要（Xvfb + Mesa llvmpipe / Run #{run_number} / `{short_sha}`）"
    elif kind == "build":
        title = f"### Cloud Build 摘要（Run #{run_number} / `{short_sha}`）"
    else:
        title = f"### Cloud GameTest 摘要（Run #{run_number} / `{short_sha}`）"

    out = [sticky_marker(kind), title, "", f"- 状态：`{status}`", f"- 运行链接：{run_url}"]
    if kind == "client":
        out.append(f"- 剧本：`{recipe}`（细节级别：`{detail or 'DEFAULT'}`）")
        out.append(
            "- 边界声明：本结果运行于 GitHub Actions `Xvfb` + Mesa `llvmpipe` 软件光栅，仅验证功能、交互与日志契约，不替代 RTX 4070 硬件渲染性能验收。"
        )
    out.append("")
    out.append("```text")
    if matched:
        out.extend(matched)
    elif status == "success":
        out.append("(未匹配到摘要关键字)")
    if status != "success" and failure_blocks:
        out.append("--- FAILURE DIAGNOSTICS ---")
        out.extend(failure_blocks)
    if status != "success" and tail_lines:
        if matched or failure_blocks:
            out.append("--- FAILURE TAIL ---")
        out.extend(tail_lines)
    out.append("```")
    rendered = "\n".join(out) + "\n"
    if len(rendered) > max_chars:
        suffix = "\n... (日志摘要已按 GitHub 评论长度上限截断)\n```\n"
        rendered = rendered[: max(0, max_chars - len(suffix))].rstrip("\n") + suffix
    return rendered


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Wither Storm cloud CI runner")
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_val = sub.add_parser("validate")
    p_val.add_argument("--config", type=Path, default=DEFAULT_CONFIG)
    p_val.add_argument("--override-game-tests", default=None)
    p_val.add_argument("--override-recipe", default=None)
    p_val.add_argument("--override-detail", default=None)
    p_val.add_argument("--github-output", type=Path, default=None)

    p_off = sub.add_parser("offline")
    p_off.add_argument("--config", type=Path, default=DEFAULT_CONFIG)

    p_post = sub.add_parser("post-build")
    p_post.add_argument("--jar-glob", default="build/flex/libs/witherstorm-*.jar")

    p_pc = sub.add_parser("post-client")
    p_pc.add_argument("--config", type=Path, default=DEFAULT_CONFIG)
    p_pc.add_argument("--log", type=Path, required=True)
    p_pc.add_argument("--shots", type=Path, required=True)

    p_sum = sub.add_parser("summarize")
    p_sum.add_argument("--config", type=Path, default=DEFAULT_CONFIG)
    p_sum.add_argument("--kind", choices=["build", "gametest", "client"], required=True)
    p_sum.add_argument("--status", required=True)
    p_sum.add_argument("--run-url", required=True)
    p_sum.add_argument("--sha", required=True)
    p_sum.add_argument("--run-number", required=True)
    p_sum.add_argument("--recipe", default="")
    p_sum.add_argument("--detail", default="")
    p_sum.add_argument("--out", type=Path, required=True)
    p_sum.add_argument("--logs", nargs="*", type=Path, default=[])

    p_pub = sub.add_parser("publish-pr-comment")
    p_pub.add_argument("--repo", required=True)
    p_pub.add_argument("--pr", required=True)
    p_pub.add_argument("--kind", choices=["build", "gametest", "client"], required=True)
    p_pub.add_argument("--body-file", type=Path, required=True)

    args = parser.parse_args(argv)
    try:
        if args.cmd == "validate":
            cfg = load_config(
                args.config,
                override_game_tests=args.override_game_tests,
                override_recipe=args.override_recipe,
                override_detail=args.override_detail,
            )
            if args.github_output is not None:
                write_github_outputs(cfg, args.github_output)
            print(
                f"CI_CONFIG_OK gametests={cfg['gametests']['enabled']} "
                f"base={cfg['gametests']['run_base']} flex={cfg['gametests']['run_flex']} "
                f"client={cfg['cloud_client']['recipe'] or '<none>'} "
                f"extra={len(cfg['extra_python_checks'])}"
            )
            return 0
        if args.cmd == "offline":
            cfg = load_config(args.config)
            run_offline(cfg)
            return 0
        if args.cmd == "post-build":
            run_post_build(args.jar_glob)
            return 0
        if args.cmd == "post-client":
            cfg = load_config(args.config)
            run_post_client(cfg, args.log, args.shots)
            return 0
        if args.cmd == "summarize":
            if args.kind == "build":
                patterns = ["SVOL_BIND_OK", "LEAK_COUNT=", "PASS ", "FAILED", "ERROR", "CI_CONFIG_ERROR"]
                recipe = ""
                detail = ""
            else:
                cfg = load_config(args.config)
                patterns = (
                    cfg["cloud_client"]["summary_patterns"]
                    if args.kind == "client"
                    else cfg["gametests"]["summary_patterns"]
                )
                recipe = args.recipe or cfg["cloud_client"]["recipe"]
                detail = args.detail or cfg["cloud_client"]["detail"]
            text = build_summary(
                kind=args.kind,
                status=args.status,
                run_url=args.run_url,
                sha=args.sha,
                run_number=args.run_number,
                patterns=patterns,
                log_paths=args.logs,
                recipe=recipe,
                detail=detail,
            )
            args.out.write_text(text, encoding="utf-8")
            return 0
        if args.cmd == "publish-pr-comment":
            action = publish_pr_comment(args.repo, args.pr, args.kind, args.body_file)
            print(f"PR_COMMENT_{action.upper()}", flush=True)
            return 0
    except ConfigError as exc:
        print(f"CI_CONFIG_ERROR: {exc}", file=sys.stderr)
        return 2
    return 1


if __name__ == "__main__":
    raise SystemExit(main())

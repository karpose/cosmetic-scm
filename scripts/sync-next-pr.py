#!/usr/bin/env python3
"""按给定顺序只同步第一个未合并 PR。默认只读，永不执行合并。"""
import argparse
import json
import subprocess
import sys

REPO = "karpose/cosmetic-scm"


def api(path, *args):
    result = subprocess.run(
        ["gh", "api", f"repos/{REPO}/{path}", *args],
        check=True, stdout=subprocess.PIPE, text=True,
    )
    return json.loads(result.stdout)


def sync_next(numbers, apply=False):
    for number in numbers:
        path = f"pulls/{number}"
        pr = api(path)
        if pr["base"]["ref"] != "main":
            raise ValueError(f"#{number} 目标分支不是 main")
        if pr["merged"]:
            continue
        if pr["state"] != "open" or pr["draft"]:
            raise ValueError(f"#{number} 已关闭或为草稿，请核对队列")
        head = pr["head"]
        if (head["repo"] or {}).get("full_name") != REPO or head["ref"] == "main":
            raise ValueError(f"#{number} 来源分支不适合自动同步")
        # PR 的 base.sha 可能仍是上次同步时的提交。
        base = api("git/ref/heads/main")["object"]["sha"]
        sha = head["sha"]
        delta = api(f"compare/{base}...{sha}?per_page=1")
        if delta["behind_by"] == 0:
            return f"#{number} 已包含 main@{base[:7]}，无需同步。请核对四项必过检查，合并后再推进。"
        if pr["mergeable"] is not True:
            raise ValueError(f"#{number} 存在冲突或 GitHub 尚未算出合并状态，暂停")
        if not apply:
            return f"仅预览：#{number} 落后 main {delta['behind_by']} 个提交，只需更新此 PR。"
        # GitHub 对 head 做原子校验。再次检查 base，避免按过期的队列状态提交请求。
        if api("git/ref/heads/main")["object"]["sha"] != base:
            raise ValueError("main 已变化，请重新预览")
        api(f"{path}/update-branch", "-X", "PUT", "-f", f"expected_head_sha={sha}")
        return f"已请求 GitHub 更新 #{number}，请等待新提交的四项检查。"
    return "队列已全部合并。"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("numbers", type=int, nargs="+", help="按合并顺序列出完整 PR 编号")
    parser.add_argument("--apply", action="store_true", help="允许更新队首分支并触发 CI")
    args = parser.parse_args()
    if min(args.numbers) < 1 or len(set(args.numbers)) != len(args.numbers):
        parser.error("请输入不重复的正整数编号")
    try:
        print(sync_next(args.numbers, args.apply))
    except (ValueError, subprocess.CalledProcessError, OSError) as exc:
        sys.exit(f"队列暂停：{exc}")

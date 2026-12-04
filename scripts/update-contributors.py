#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Fetch GitHub contributor stats, filter hidden/bot accounts, and sort by lines of code."""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

RETRY_DELAYS_S = (5, 10, 15, 20, 25, 30)


def is_hidden(login: str, author_type: str | None, hidden: set[str]) -> bool:
    trimmed = login.strip()
    if not trimmed:
        return True
    if author_type and author_type.lower() == "bot":
        return True
    lower = trimmed.lower()
    return lower in hidden or lower.endswith("[bot]")


def fetch_stats(repo: str, token: str | None) -> list[dict]:
    url = f"https://api.github.com/repos/{repo}/stats/contributors"
    headers = {
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "valen-contributors-bot",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"

    for attempt in range(len(RETRY_DELAYS_S) + 1):
        req = urllib.request.Request(url, headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=20) as resp:
                status = resp.status
                body = resp.read().decode("utf-8")
        except urllib.error.HTTPError as exc:
            raise RuntimeError(f"GitHub API returned HTTP {exc.code}: {exc.reason}") from exc

        if status == 202:
            if attempt < len(RETRY_DELAYS_S):
                time.sleep(RETRY_DELAYS_S[attempt])
                continue
            raise RuntimeError("GitHub contributor stats remained 202 after retries")

        if status != 200:
            raise RuntimeError(f"Unexpected HTTP status {status}")

        parsed = json.loads(body)
        if isinstance(parsed, list):
            return parsed
        if attempt < len(RETRY_DELAYS_S):
            time.sleep(RETRY_DELAYS_S[attempt])
            continue
        raise RuntimeError("GitHub contributor stats did not return a JSON list")

    raise RuntimeError("Failed to fetch contributor stats")


def build_contributors(stats: list[dict], hidden: set[str]) -> list[dict]:
    items: list[dict] = []
    for entry in stats:
        if not isinstance(entry, dict):
            continue
        author = entry.get("author") or {}
        if not isinstance(author, dict):
            continue
        login = str(author.get("login") or "").strip()
        author_type = author.get("type")
        if is_hidden(login, author_type, hidden):
            continue

        weeks = entry.get("weeks") or []
        additions = sum(int(w.get("a") or 0) for w in weeks if isinstance(w, dict))
        deletions = sum(int(w.get("d") or 0) for w in weeks if isinstance(w, dict))
        week_commits = sum(int(w.get("c") or 0) for w in weeks if isinstance(w, dict))
        commits = int(entry.get("total") if entry.get("total") is not None else week_commits)

        if additions <= 0 and deletions <= 0 and commits <= 0:
            continue

        avatar_url = str(author.get("avatar_url") or "").strip() or f"https://github.com/{login}.png?size=160"
        profile_url = str(author.get("html_url") or "").strip() or f"https://github.com/{login}"
        items.append(
            {
                "login": login,
                "avatarUrl": avatar_url,
                "profileUrl": profile_url,
                "additions": additions,
                "deletions": deletions,
                "commits": commits,
            }
        )

    items.sort(
        key=lambda c: (
            -c["additions"],
            -(c["additions"] + c["deletions"]),
            -c["commits"],
            c["login"].lower(),
        )
    )
    return items


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Update Valen bundled contributors.json")
    parser.add_argument("--repo", default="dodo986/valen")
    parser.add_argument("--out", default="core/src/commonMain/resources/valen/contributors.json")
    parser.add_argument("--hide", default="dodo986,github-actions[bot]")
    parser.add_argument("--stats-file", default=None, help="Local GitHub stats JSON fixture for testing")
    args = parser.parse_args(argv)

    hidden = {item.strip().lower() for item in args.hide.split(",") if item.strip()}
    if args.stats_file:
        stats = json.loads(Path(args.stats_file).read_text(encoding="utf-8"))
        if not isinstance(stats, list):
            raise RuntimeError("Stats file must contain a JSON array")
    else:
        stats = fetch_stats(args.repo, os.environ.get("GITHUB_TOKEN"))

    contributors = build_contributors(stats, hidden)
    out_path = Path(args.out)

    if out_path.exists():
        try:
            existing = json.loads(out_path.read_text(encoding="utf-8"))
            if isinstance(existing, dict) and existing.get("contributors") == contributors:
                return 0
        except (OSError, json.JSONDecodeError):
            pass

    out_path.parent.mkdir(parents=True, exist_ok=True)
    payload = {
        "updatedAt": dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "contributors": contributors,
    }
    out_path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
